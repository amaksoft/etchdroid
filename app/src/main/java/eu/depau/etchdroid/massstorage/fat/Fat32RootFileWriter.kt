package eu.depau.etchdroid.massstorage.fat

import eu.depau.etchdroid.massstorage.partition.ByteRangeAccess
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Minimal FAT32 root writer used to prove post-flash customization access. */
class Fat32RootFileWriter(
    private val access: ByteRangeAccess,
    private val volume: FatVolume,
) {
    init {
        require(volume.type == FatType.FAT32) { "Only FAT32 writes are supported" }
        require(volume.clusterSize <= Int.MAX_VALUE) { "FAT cluster is too large" }
    }

    fun putFile(name: String, content: ByteArray) {
        val shortName = shortNameFor(name)
        val encodedName = encodeShortName(shortName)
        val longNameEntries = if (name.uppercase() == shortName) emptyList()
            else encodeLongNameEntries(name, encodedName)
        val existingEntry = findLongNameEntry(name) ?: runCatching {
            findRootDirectoryEntry(encodedName, allowFree = false)
        }.getOrNull()
        val directoryEntry: DirectoryEntry
        val longNameOffsets: List<Long>
        if (existingEntry != null) {
            directoryEntry = existingEntry
            longNameOffsets = emptyList()
        } else if (longNameEntries.isNotEmpty()) {
            val offsets = findFreeDirectoryRun(longNameEntries.size + 1)
            directoryEntry = DirectoryEntry(offsets.last(), null, 0, false, null)
            longNameOffsets = offsets.dropLast(1)
        } else {
            directoryEntry = findRootDirectoryEntry(encodedName)
            longNameOffsets = emptyList()
        }
        val requiredClusters = maxOf(1, ((content.size.toLong() + volume.clusterSize - 1) / volume.clusterSize).toInt())
        val clusters = findFreeClusters(requiredClusters)

        clusters.forEachIndexed { index, cluster ->
            val start = index * volume.clusterSize.toInt()
            val end = minOf(content.size, start + volume.clusterSize.toInt())
            val clusterBytes = ByteArray(volume.clusterSize.toInt())
            if (start < end) content.copyInto(clusterBytes, 0, start, end)
            access.write(volume.clusterByteOffset(cluster), clusterBytes)
        }

        clusters.forEachIndexed { index, cluster ->
            val next = clusters.getOrNull(index + 1) ?: FAT32_END_OF_CHAIN
            writeFatEntry(cluster, next)
        }

        longNameEntries.zip(longNameOffsets).forEach { (entryBytes, offset) ->
            access.write(offset, entryBytes)
        }
        val entry = ByteBuffer.allocate(DIRECTORY_ENTRY_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        entry.put(directoryEntry.encodedShortName ?: encodedName)
        entry.put(ATTR_ARCHIVE)
        entry.position(20)
        entry.putShort((clusters.first() ushr 16).toShort())
        entry.position(26)
        entry.putShort((clusters.first() and 0xffff).toShort())
        entry.putInt(content.size)
        access.write(directoryEntry.offset, entry.array())

        // Publish the new chain first. A crash before this cleanup can leak space, but cannot
        // leave the directory pointing at a partially overwritten old chain.
        directoryEntry.existingFirstCluster?.let(::freeClusterChain)
    }

    @Deprecated("Use putFile", ReplaceWith("putFile(shortName, content)"))
    fun createFile(shortName: String, content: ByteArray) = putFile(shortName, content)

    fun readFile(name: String): ByteArray {
        val entry = findLongNameEntry(name)
            ?: findRootDirectoryEntry(encodeShortName(shortNameFor(name)), allowFree = false)
        require(entry.exists) { "File does not exist" }
        if (entry.size == 0L) return ByteArray(0)
        require(entry.size <= Int.MAX_VALUE) { "File is too large to read" }
        var cluster = requireNotNull(entry.existingFirstCluster) { "File has no data cluster" }
        val output = java.io.ByteArrayOutputStream(entry.size.toInt())
        val visited = mutableSetOf<Long>()
        while (visited.add(cluster) && output.size().toLong() < entry.size) {
            require(cluster >= 2 && cluster < volume.dataClusterCount + 2) { "Invalid FAT32 file chain" }
            val remaining = entry.size - output.size()
            val bytes = access.read(volume.clusterByteOffset(cluster), volume.clusterSize.toInt())
            output.write(bytes, 0, minOf(bytes.size.toLong(), remaining).toInt())
            val next = readFatEntry(cluster)
            if (output.size().toLong() == entry.size) break
            require(!isEndOfChain(next)) { "FAT32 file chain is shorter than its size" }
            cluster = next
        }
        require(output.size().toLong() == entry.size) { "Cyclic FAT32 file chain" }
        return output.toByteArray()
    }

    private data class DirectoryEntry(
        val offset: Long,
        val existingFirstCluster: Long?,
        val size: Long,
        val exists: Boolean,
        val encodedShortName: ByteArray?,
    )

    private fun findRootDirectoryEntry(
        encodedName: ByteArray,
        allowFree: Boolean = true,
    ): DirectoryEntry {
        var cluster = requireNotNull(volume.rootDirectoryCluster)
        val visited = mutableSetOf<Long>()
        var firstFreeOffset: Long? = null
        while (visited.add(cluster)) {
            val clusterOffset = volume.clusterByteOffset(cluster)
            val bytes = access.read(clusterOffset, volume.clusterSize.toInt())
            for (offset in bytes.indices step DIRECTORY_ENTRY_SIZE) {
                val marker = bytes[offset].toInt() and 0xff
                if (marker == 0x00 || marker == 0xe5) {
                    if (firstFreeOffset == null) firstFreeOffset = clusterOffset + offset
                    if (marker == 0x00) break
                    continue
                }
                val attributes = bytes[offset + 11].toInt() and 0xff
                if (attributes == ATTR_LONG_NAME) continue
                if (bytes.copyOfRange(offset, offset + 11).contentEquals(encodedName)) {
                    val high = u16(bytes, offset + 20).toLong()
                    val low = u16(bytes, offset + 26).toLong()
                    val firstCluster = (high shl 16) or low
                    val size = u32(bytes, offset + 28)
                    return DirectoryEntry(
                        clusterOffset + offset,
                        firstCluster.takeIf { it >= 2 },
                        size,
                        true,
                        bytes.copyOfRange(offset, offset + 11),
                    )
                }
            }
            val next = readFatEntry(cluster)
            if (isEndOfChain(next)) {
                return firstFreeOffset?.takeIf { allowFree }?.let { DirectoryEntry(it, null, 0, false, null) }
                    ?: throw IllegalStateException("FAT32 root directory has no free entry")
            }
            require(next >= 2 && next < volume.dataClusterCount + 2) { "Invalid FAT32 root chain" }
            cluster = next
        }
        return firstFreeOffset?.takeIf { allowFree }?.let { DirectoryEntry(it, null, 0, false, null) }
            ?: throw IllegalStateException("FAT32 root directory has no free entry")
    }

    private fun findLongNameEntry(name: String): DirectoryEntry? {
        var cluster = requireNotNull(volume.rootDirectoryCluster)
        val visited = mutableSetOf<Long>()
        val longEntries = mutableListOf<ByteArray>()
        while (visited.add(cluster)) {
            val clusterOffset = volume.clusterByteOffset(cluster)
            val bytes = access.read(clusterOffset, volume.clusterSize.toInt())
            for (offset in bytes.indices step DIRECTORY_ENTRY_SIZE) {
                val marker = bytes[offset].toInt() and 0xff
                if (marker == 0x00) return null
                if (marker == 0xe5) {
                    longEntries.clear()
                    continue
                }
                val attributes = bytes[offset + 11].toInt() and 0xff
                if (attributes == ATTR_LONG_NAME) {
                    longEntries += bytes.copyOfRange(offset, offset + DIRECTORY_ENTRY_SIZE)
                    continue
                }
                val encodedShortName = bytes.copyOfRange(offset, offset + 11)
                val validLongEntries = longEntries.isNotEmpty() &&
                    longEntries.all { (it[13].toInt() and 0xff) == shortNameChecksum(encodedShortName) } &&
                    longEntries.map { it[0].toInt() and 0x1f }.sorted() ==
                    (1..longEntries.size).toList()
                if (validLongEntries && decodeLongName(longEntries).equals(name, ignoreCase = true)) {
                    val high = u16(bytes, offset + 20).toLong()
                    val low = u16(bytes, offset + 26).toLong()
                    return DirectoryEntry(
                        clusterOffset + offset,
                        ((high shl 16) or low).takeIf { it >= 2 },
                        u32(bytes, offset + 28),
                        true,
                        encodedShortName,
                    )
                }
                longEntries.clear()
            }
            val next = readFatEntry(cluster)
            if (isEndOfChain(next)) return null
            require(next >= 2 && next < volume.dataClusterCount + 2) { "Invalid FAT32 root chain" }
            cluster = next
        }
        return null
    }

    private fun decodeLongName(entries: List<ByteArray>): String {
        val positions = intArrayOf(1, 3, 5, 7, 9, 14, 16, 18, 20, 22, 24, 28, 30)
        val characters = mutableListOf<Char>()
        entries.sortedBy { it[0].toInt() and 0x1f }.forEach { entry ->
            positions.forEach { position ->
                val value = (entry[position].toInt() and 0xff) or
                    ((entry[position + 1].toInt() and 0xff) shl 8)
                if (value == 0) return characters.joinToString("")
                if (value != 0xffff) characters += value.toChar()
            }
        }
        return characters.joinToString("")
    }

    private fun findFreeClusters(count: Int): List<Long> {
        val result = ArrayList<Long>(count)
        for (cluster in 2 until volume.dataClusterCount + 2) {
            if (readFatEntry(cluster) == 0L) {
                result += cluster
                if (result.size == count) return result
            }
        }
        throw IllegalStateException("FAT32 volume has insufficient free space")
    }

    private fun findFreeDirectoryRun(count: Int): List<Long> {
        var cluster = requireNotNull(volume.rootDirectoryCluster)
        val visited = mutableSetOf<Long>()
        while (visited.add(cluster)) {
            val clusterOffset = volume.clusterByteOffset(cluster)
            val bytes = access.read(clusterOffset, volume.clusterSize.toInt())
            val run = mutableListOf<Long>()
            for (offset in bytes.indices step DIRECTORY_ENTRY_SIZE) {
                val marker = bytes[offset].toInt() and 0xff
                if (marker == 0x00 || marker == 0xe5) {
                    run += clusterOffset + offset
                    if (run.size == count) return run
                } else {
                    run.clear()
                }
            }
            val next = readFatEntry(cluster)
            if (isEndOfChain(next)) break
            require(next >= 2 && next < volume.dataClusterCount + 2) { "Invalid FAT32 root chain" }
            cluster = next
        }
        throw IllegalStateException("FAT32 root directory has no contiguous free entries")
    }

    private fun readFatEntry(cluster: Long): Long {
        val offset = volume.firstFatSector * volume.bytesPerSector + cluster * 4
        val raw = ByteBuffer.wrap(access.read(offset, 4)).order(ByteOrder.LITTLE_ENDIAN).int
        return raw.toLong() and FAT32_ENTRY_MASK
    }

    private fun writeFatEntry(cluster: Long, value: Long) {
        val bytes = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
            .putInt((value and FAT32_ENTRY_MASK).toInt()).array()
        repeat(volume.fatCount) { fatIndex ->
            val fatSector = volume.firstFatSector + fatIndex * volume.sectorsPerFat
            access.write(fatSector * volume.bytesPerSector + cluster * 4, bytes)
        }
    }

    private fun freeClusterChain(firstCluster: Long) {
        var cluster = firstCluster
        val visited = mutableSetOf<Long>()
        while (visited.add(cluster)) {
            require(cluster >= 2 && cluster < volume.dataClusterCount + 2) { "Invalid FAT32 file chain" }
            val next = readFatEntry(cluster)
            writeFatEntry(cluster, 0)
            if (isEndOfChain(next)) return
            cluster = next
        }
        throw IllegalArgumentException("Cyclic FAT32 file chain")
    }

    private fun u16(bytes: ByteArray, offset: Int): Int =
        ByteBuffer.wrap(bytes, offset, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xffff

    private fun u32(bytes: ByteArray, offset: Int): Long =
        ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffff_ffffL

    private fun encodeShortName(name: String): ByteArray {
        val parts = name.uppercase().split('.')
        require(parts.size in 1..2 && parts[0].isNotEmpty()) { "Invalid FAT short name" }
        require(parts[0].length <= 8 && parts.getOrElse(1) { "" }.length <= 3) {
            "Filename does not fit FAT 8.3 format"
        }
        val allowed = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789!#$%&'()-@^_`{}~"
        require(parts.all { part -> part.all { it in allowed } }) { "Unsupported FAT short-name character" }
        return ByteArray(11) { 0x20 }.also { result ->
            parts[0].toByteArray(Charsets.US_ASCII).copyInto(result)
            parts.getOrNull(1)?.toByteArray(Charsets.US_ASCII)?.copyInto(result, 8)
        }
    }

    private fun shortNameFor(name: String): String {
        val upper = name.uppercase()
        if (runCatching { encodeShortName(upper) }.isSuccess) return upper
        require(name.isNotBlank() && name.length <= 255 && '/' !in name && '\\' !in name && '\u0000' !in name) {
            "Invalid FAT filename"
        }
        val dot = name.lastIndexOf('.')
        val stem = (if (dot > 0) name.substring(0, dot) else name)
            .uppercase().filter { it.isLetterOrDigit() }
        val extension = (if (dot > 0) name.substring(dot + 1) else "")
            .uppercase().filter { it.isLetterOrDigit() }.take(3)
        require(stem.isNotEmpty()) { "Invalid FAT filename" }
        val hash = (name.hashCode() and 0xff).toString(16).uppercase().padStart(2, '0')
        val alias = stem.take(5).padEnd(minOf(5, stem.length), '_') + "~" + hash
        return if (extension.isEmpty()) alias else "$alias.$extension"
    }

    private fun encodeLongNameEntries(name: String, encodedShortName: ByteArray): List<ByteArray> {
        val characters = name.toCharArray().map(Char::code).toMutableList().apply { add(0) }
        val chunks = characters.chunked(LONG_NAME_CHARS_PER_ENTRY)
        val checksum = shortNameChecksum(encodedShortName)
        return chunks.indices.reversed().map { chunkIndex ->
            val values = chunks[chunkIndex].toMutableList()
            while (values.size < LONG_NAME_CHARS_PER_ENTRY) values += 0xffff
            ByteArray(DIRECTORY_ENTRY_SIZE) { 0xff.toByte() }.also { entry ->
                entry[0] = ((chunkIndex + 1) or if (chunkIndex == chunks.lastIndex) 0x40 else 0).toByte()
                entry[11] = ATTR_LONG_NAME.toByte()
                entry[12] = 0
                entry[13] = checksum.toByte()
                entry[26] = 0
                entry[27] = 0
                val positions = intArrayOf(1, 3, 5, 7, 9, 14, 16, 18, 20, 22, 24, 28, 30)
                values.forEachIndexed { index, value ->
                    entry[positions[index]] = (value and 0xff).toByte()
                    entry[positions[index] + 1] = (value ushr 8).toByte()
                }
            }
        }
    }

    private fun shortNameChecksum(name: ByteArray): Int = name.fold(0) { sum, byte ->
        (((sum and 1) shl 7) + (sum ushr 1) + (byte.toInt() and 0xff)) and 0xff
    }

    private fun isEndOfChain(value: Long) = value >= 0x0fff_fff8L

    private companion object {
        const val DIRECTORY_ENTRY_SIZE = 32
        const val ATTR_ARCHIVE: Byte = 0x20
        const val ATTR_LONG_NAME = 0x0f
        const val FAT32_ENTRY_MASK = 0x0fff_ffffL
        const val FAT32_END_OF_CHAIN = 0x0fff_ffffL
        const val LONG_NAME_CHARS_PER_ENTRY = 13
    }
}

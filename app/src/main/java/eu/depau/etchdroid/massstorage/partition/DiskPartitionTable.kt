package eu.depau.etchdroid.massstorage.partition

import me.jahnen.libaums.core.driver.BlockDeviceDriver
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class PartitionTableType { MBR, GPT }

data class DiskPartition(
    val tableType: PartitionTableType,
    val index: Int,
    val firstLba: Long,
    val lastLba: Long,
    val type: String,
    val name: String? = null,
) {
    init {
        require(firstLba >= 0)
        require(lastLba >= firstLba)
    }

    fun byteOffset(logicalBlockSize: Int): Long = Math.multiplyExact(firstLba, logicalBlockSize.toLong())
    fun byteSize(logicalBlockSize: Int): Long =
        Math.multiplyExact(Math.addExact(lastLba - firstLba, 1), logicalBlockSize.toLong())
}

fun interface ByteRangeReader {
    fun read(offset: Long, length: Int): ByteArray
}

fun interface ByteRangeWriter {
    fun write(offset: Long, bytes: ByteArray)
}

interface ByteRangeAccess : ByteRangeReader, ByteRangeWriter

class BlockDeviceByteRangeReader(private val device: BlockDeviceDriver) : ByteRangeAccess {
    override fun read(offset: Long, length: Int): ByteArray {
        require(offset >= 0 && length >= 0)
        if (length == 0) return ByteArray(0)

        val blockSize = device.blockSize
        require(blockSize > 0 && device.blocks > 0) { "Invalid block device geometry" }
        val firstBlock = offset / blockSize
        val offsetInFirstBlock = (offset % blockSize).toInt()
        val blocksNeeded = ((offsetInFirstBlock.toLong() + length + blockSize - 1) / blockSize)
        val deviceBytes = Math.multiplyExact(device.blocks, blockSize.toLong())
        val requestedEnd = Math.addExact(offset, length.toLong())
        if (requestedEnd > deviceBytes) throw IOException("Read exceeds block device")
        if (blocksNeeded > Int.MAX_VALUE / blockSize) throw IOException("Read is too large")

        val aligned = ByteBuffer.allocate((blocksNeeded * blockSize).toInt())
        device.read(firstBlock, aligned)
        return aligned.array().copyOfRange(offsetInFirstBlock, offsetInFirstBlock + length)
    }

    override fun write(offset: Long, bytes: ByteArray) {
        require(offset >= 0)
        if (bytes.isEmpty()) return

        val blockSize = device.blockSize
        require(blockSize > 0 && device.blocks > 0) { "Invalid block device geometry" }
        val firstBlock = offset / blockSize
        val offsetInFirstBlock = (offset % blockSize).toInt()
        val blocksNeeded = (offsetInFirstBlock.toLong() + bytes.size + blockSize - 1) / blockSize
        val byteCount = Math.multiplyExact(blocksNeeded, blockSize.toLong())
        require(byteCount <= Int.MAX_VALUE) { "Write is too large" }
        require(Math.addExact(firstBlock, blocksNeeded) <= device.blocks) { "Write exceeds block device" }

        val aligned = ByteBuffer.allocate(byteCount.toInt())
        if (offsetInFirstBlock != 0 || bytes.size.toLong() != byteCount) {
            device.read(firstBlock, aligned)
            aligned.clear()
        }
        aligned.position(offsetInFirstBlock)
        aligned.put(bytes)
        aligned.position(0)
        aligned.limit(byteCount.toInt())
        device.write(firstBlock, aligned)
    }
}

/** Exposes one aligned partition while preventing reads or writes outside its bounds. */
class PartitionBlockDeviceDriver(
    private val device: BlockDeviceDriver,
    partition: DiskPartition,
) : BlockDeviceDriver {
    private val firstBlock: Long

    override val blockSize: Int = device.blockSize
    override val blocks: Long

    init {
        val offset = partition.byteOffset(SECTOR_SIZE_BYTES)
        val size = partition.byteSize(SECTOR_SIZE_BYTES)
        require(offset % blockSize == 0L && size % blockSize == 0L) {
            "Partition is not aligned to the device block size"
        }
        firstBlock = offset / blockSize
        blocks = size / blockSize
        require(
            firstBlock >= 0 && blocks > 0 && Math.addExact(firstBlock, blocks) <= device.blocks
        ) {
            "Partition exceeds block device"
        }
    }

    override fun init() = Unit

    override fun read(deviceOffset: Long, buffer: ByteBuffer) {
        validateRequest(deviceOffset, buffer.remaining())
        device.read(firstBlock + deviceOffset, buffer)
    }

    override fun write(deviceOffset: Long, buffer: ByteBuffer) {
        validateRequest(deviceOffset, buffer.remaining())
        device.write(firstBlock + deviceOffset, buffer)
    }

    private fun validateRequest(blockOffset: Long, byteCount: Int) {
        require(blockOffset >= 0 && byteCount >= 0)
        val requestedBlocks = (byteCount.toLong() + blockSize - 1) / blockSize
        require(blockOffset <= blocks && requestedBlocks <= blocks - blockOffset) {
            "Access exceeds partition"
        }
    }
}

object DiskPartitionTableParser {
    private const val SECTOR_SIZE = SECTOR_SIZE_BYTES
    private const val GPT_MIN_ENTRY_SIZE = 128
    private val GPT_SIGNATURE = "EFI PART".toByteArray(Charsets.US_ASCII)

    fun parse(reader: ByteRangeReader, deviceSize: Long): List<DiskPartition> {
        require(deviceSize >= SECTOR_SIZE) { "Device is too small to contain a partition table" }
        val mbr = reader.read(0, SECTOR_SIZE)
        require(u8(mbr, 510) == 0x55 && u8(mbr, 511) == 0xaa) { "Invalid MBR signature" }

        val mbrEntries = (0 until 4).mapNotNull { parseMbrEntry(mbr, it, deviceSize) }
        return if (mbrEntries.any { it.type == "ee" }) {
            parseGpt(reader, deviceSize)
        } else {
            mbrEntries
        }
    }

    private fun parseMbrEntry(bytes: ByteArray, index: Int, deviceSize: Long): DiskPartition? {
        val offset = 446 + index * 16
        val type = u8(bytes, offset + 4)
        val firstLba = u32(bytes, offset + 8)
        val sectors = u32(bytes, offset + 12)
        if (type == 0 || sectors == 0L) return null
        val lastLba = Math.addExact(firstLba, sectors - 1)
        validateRange(firstLba, lastLba, deviceSize)
        return DiskPartition(PartitionTableType.MBR, index + 1, firstLba, lastLba, "%02x".format(type))
    }

    private fun parseGpt(reader: ByteRangeReader, deviceSize: Long): List<DiskPartition> {
        val header = reader.read(SECTOR_SIZE.toLong(), SECTOR_SIZE)
        require(header.copyOfRange(0, 8).contentEquals(GPT_SIGNATURE)) { "Invalid GPT signature" }
        val headerSize = u32(header, 12)
        require(headerSize in 92..SECTOR_SIZE.toLong()) { "Invalid GPT header size" }

        val entriesLba = u64(header, 72)
        val entryCount = u32(header, 80)
        val entrySize = u32(header, 84)
        require(entrySize in GPT_MIN_ENTRY_SIZE.toLong()..4096L && entrySize % 8L == 0L) {
            "Invalid GPT entry size"
        }
        require(entryCount <= 16_384) { "Unreasonable GPT entry count" }
        val entriesBytes = Math.multiplyExact(entryCount, entrySize)
        require(entriesBytes <= Int.MAX_VALUE) { "GPT entry array is too large" }
        val entriesOffset = Math.multiplyExact(entriesLba, SECTOR_SIZE.toLong())
        require(Math.addExact(entriesOffset, entriesBytes) <= deviceSize) { "GPT entries exceed device size" }

        val bytes = reader.read(entriesOffset, entriesBytes.toInt())
        return (0 until entryCount.toInt()).mapNotNull { index ->
            val offset = Math.multiplyExact(index, entrySize.toInt())
            val typeGuid = bytes.copyOfRange(offset, offset + 16)
            if (typeGuid.all { it == 0.toByte() }) return@mapNotNull null
            val firstLba = u64(bytes, offset + 32)
            val lastLba = u64(bytes, offset + 40)
            validateRange(firstLba, lastLba, deviceSize)
            val nameEnd = (offset + 56 until offset + entrySize.toInt()).step(2)
                .firstOrNull { bytes[it] == 0.toByte() && bytes[it + 1] == 0.toByte() }
                ?: offset + entrySize.toInt()
            val name = bytes.copyOfRange(offset + 56, nameEnd)
                .toString(Charsets.UTF_16LE).ifBlank { null }
            DiskPartition(
                PartitionTableType.GPT,
                index + 1,
                firstLba,
                lastLba,
                typeGuid.toGuidString(),
                name,
            )
        }
    }

    private fun validateRange(firstLba: Long, lastLba: Long, deviceSize: Long) {
        require(firstLba > 0 && lastLba >= firstLba) { "Invalid partition range" }
        require(Math.multiplyExact(Math.addExact(lastLba, 1), SECTOR_SIZE.toLong()) <= deviceSize) {
            "Partition exceeds device size"
        }
    }

    private fun u8(bytes: ByteArray, offset: Int) = bytes[offset].toInt() and 0xff
    private fun u32(bytes: ByteArray, offset: Int): Long =
        ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffff_ffffL

    private fun u64(bytes: ByteArray, offset: Int): Long {
        val value = ByteBuffer.wrap(bytes, offset, 8).order(ByteOrder.LITTLE_ENDIAN).long
        require(value >= 0) { "Unsigned 64-bit value is too large" }
        return value
    }

    private fun ByteArray.toGuidString(): String {
        val b = this
        return "%02x%02x%02x%02x-%02x%02x-%02x%02x-%02x%02x-%02x%02x%02x%02x%02x%02x".format(
            u8(b, 3), u8(b, 2), u8(b, 1), u8(b, 0), u8(b, 5), u8(b, 4),
            u8(b, 7), u8(b, 6), u8(b, 8), u8(b, 9), u8(b, 10), u8(b, 11),
            u8(b, 12), u8(b, 13), u8(b, 14), u8(b, 15),
        )
    }
}

private const val SECTOR_SIZE_BYTES = 512

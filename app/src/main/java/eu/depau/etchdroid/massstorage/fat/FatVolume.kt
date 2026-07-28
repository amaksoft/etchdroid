package eu.depau.etchdroid.massstorage.fat

import eu.depau.etchdroid.massstorage.partition.ByteRangeReader
import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class FatType { FAT16, FAT32 }

data class FatVolume(
    val type: FatType,
    val bytesPerSector: Int,
    val sectorsPerCluster: Int,
    val reservedSectors: Int,
    val fatCount: Int,
    val sectorsPerFat: Long,
    val totalSectors: Long,
    val rootDirectoryEntries: Int,
    val rootDirectoryCluster: Long?,
) {
    val firstFatSector: Long get() = reservedSectors.toLong()
    val rootDirectorySectors: Long
        get() = ((rootDirectoryEntries.toLong() * 32) + bytesPerSector - 1) / bytesPerSector
    val firstDataSector: Long
        get() = reservedSectors + fatCount * sectorsPerFat + rootDirectorySectors
    val clusterSize: Long get() = bytesPerSector.toLong() * sectorsPerCluster
    val dataClusterCount: Long get() = (totalSectors - firstDataSector) / sectorsPerCluster

    fun clusterByteOffset(cluster: Long): Long {
        require(cluster >= 2) { "FAT data clusters start at 2" }
        val sector = Math.addExact(
            firstDataSector,
            Math.multiplyExact(cluster - 2, sectorsPerCluster.toLong()),
        )
        require(sector < totalSectors) { "Cluster exceeds FAT volume" }
        return Math.multiplyExact(sector, bytesPerSector.toLong())
    }
}

object FatVolumeParser {
    fun parse(reader: ByteRangeReader, partitionSize: Long): FatVolume {
        require(partitionSize >= 512) { "Partition is too small for a FAT volume" }
        val boot = reader.read(0, 512)
        require(u8(boot, 510) == 0x55 && u8(boot, 511) == 0xaa) {
            "Invalid FAT boot-sector signature"
        }

        val bytesPerSector = u16(boot, 11)
        require(bytesPerSector in setOf(512, 1024, 2048, 4096)) { "Invalid FAT sector size" }
        val sectorsPerCluster = u8(boot, 13)
        require(sectorsPerCluster in 1..128 && sectorsPerCluster.countOneBits() == 1) {
            "Invalid FAT cluster size"
        }
        val reservedSectors = u16(boot, 14)
        val fatCount = u8(boot, 16)
        val rootEntries = u16(boot, 17)
        val totalSectors = u16(boot, 19).toLong().takeIf { it != 0L } ?: u32(boot, 32)
        val sectorsPerFat16 = u16(boot, 22).toLong()
        val sectorsPerFat = sectorsPerFat16.takeIf { it != 0L } ?: u32(boot, 36)
        require(reservedSectors > 0 && fatCount in 1..2 && totalSectors > 0 && sectorsPerFat > 0) {
            "Invalid FAT geometry"
        }
        require(Math.multiplyExact(totalSectors, bytesPerSector.toLong()) <= partitionSize) {
            "FAT volume exceeds partition"
        }

        val rootSectors = ((rootEntries.toLong() * 32) + bytesPerSector - 1) / bytesPerSector
        val overhead = Math.addExact(
            reservedSectors.toLong() + rootSectors,
            Math.multiplyExact(fatCount.toLong(), sectorsPerFat),
        )
        require(overhead < totalSectors) { "FAT volume has no data area" }
        val clusters = (totalSectors - overhead) / sectorsPerCluster
        val type = when {
            clusters < 4085 -> throw IllegalArgumentException("FAT12 is not supported")
            clusters < 65_525 -> FatType.FAT16
            else -> FatType.FAT32
        }
        val fatEntrySize = if (type == FatType.FAT16) 2 else 4
        val fatCapacity = Math.multiplyExact(sectorsPerFat, bytesPerSector.toLong()) / fatEntrySize
        require(fatCapacity >= clusters + 2) { "FAT is too small for the data area" }
        if (type == FatType.FAT32) {
            require(rootEntries == 0 && sectorsPerFat16 == 0L) { "Invalid FAT32 root geometry" }
        }

        val rootCluster = if (type == FatType.FAT32) u32(boot, 44).also {
            require(it >= 2) { "Invalid FAT32 root cluster" }
        } else null
        return FatVolume(
            type,
            bytesPerSector,
            sectorsPerCluster,
            reservedSectors,
            fatCount,
            sectorsPerFat,
            totalSectors,
            rootEntries,
            rootCluster,
        )
    }

    private fun u8(bytes: ByteArray, offset: Int) = bytes[offset].toInt() and 0xff
    private fun u16(bytes: ByteArray, offset: Int) =
        ByteBuffer.wrap(bytes, offset, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xffff
    private fun u32(bytes: ByteArray, offset: Int) =
        ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffff_ffffL
}

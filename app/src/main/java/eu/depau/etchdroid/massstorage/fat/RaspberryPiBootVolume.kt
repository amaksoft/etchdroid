package eu.depau.etchdroid.massstorage.fat

import eu.depau.etchdroid.massstorage.partition.BlockDeviceByteRangeReader
import eu.depau.etchdroid.massstorage.partition.DiskPartition
import eu.depau.etchdroid.massstorage.partition.DiskPartitionTableParser
import eu.depau.etchdroid.massstorage.partition.PartitionBlockDeviceDriver
import eu.depau.etchdroid.massstorage.partition.PartitionTableType
import me.jahnen.libaums.core.driver.BlockDeviceDriver

class RaspberryPiBootVolume private constructor(
    val partition: DiskPartition,
    val volume: FatVolume,
    private val access: BlockDeviceByteRangeReader,
) {
    /** Writes a disposable file for hardware feasibility testing. */
    fun writeProbeFile(content: ByteArray = "EtchDroid FAT32 write probe\r\n".toByteArray()) {
        Fat32RootFileWriter(access, volume).putFile(PROBE_FILENAME, content)
    }

    fun rootFiles(): Fat32RootFileWriter = Fat32RootFileWriter(access, volume)

    companion object {
        const val PROBE_FILENAME = "ETCHTEST.TXT"
        private const val EFI_SYSTEM_PARTITION_GUID = "c12a7328-f81f-11d2-ba4b-00a0c93ec93b"
        private val FAT_MBR_TYPES = setOf("0b", "0c", "0e")

        fun find(device: BlockDeviceDriver): RaspberryPiBootVolume {
            val deviceSize = Math.multiplyExact(device.blocks, device.blockSize.toLong())
            val partitions = DiskPartitionTableParser.parse(
                BlockDeviceByteRangeReader(device),
                deviceSize,
            )
            val candidates = partitions.filter(::isFatCandidate) + partitions.filterNot(::isFatCandidate)
            for (partition in candidates) {
                try {
                    val partitionDevice = PartitionBlockDeviceDriver(device, partition)
                    val access = BlockDeviceByteRangeReader(partitionDevice)
                    val volume = FatVolumeParser.parse(
                        access,
                        Math.multiplyExact(partitionDevice.blocks, partitionDevice.blockSize.toLong()),
                    )
                    if (volume.type == FatType.FAT32) {
                        return RaspberryPiBootVolume(partition, volume, access)
                    }
                } catch (_: IllegalArgumentException) {
                    // Not a supported FAT boot partition; inspect the next partition.
                }
            }
            throw IllegalArgumentException("No writable FAT32 boot partition found")
        }

        private fun isFatCandidate(partition: DiskPartition): Boolean = when (partition.tableType) {
            PartitionTableType.MBR -> partition.type in FAT_MBR_TYPES
            PartitionTableType.GPT -> partition.type == EFI_SYSTEM_PARTITION_GUID
        }
    }
}

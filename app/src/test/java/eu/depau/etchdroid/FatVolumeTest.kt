package eu.depau.etchdroid

import eu.depau.etchdroid.massstorage.fat.FatType
import eu.depau.etchdroid.massstorage.fat.FatVolumeParser
import eu.depau.etchdroid.massstorage.partition.ByteRangeReader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.nio.ByteBuffer
import java.nio.ByteOrder

class FatVolumeTest {
    @Test
    fun parsesFat32Geometry() {
        val boot = fat32BootSector(totalSectors = 1_048_576, sectorsPerFat = 1024)
        val volume = FatVolumeParser.parse(boot.reader(), 1_048_576L * 512)

        assertEquals(FatType.FAT32, volume.type)
        assertEquals(512, volume.bytesPerSector)
        assertEquals(8, volume.sectorsPerCluster)
        assertEquals(2, volume.rootDirectoryCluster)
        assertEquals(volume.firstDataSector * 512, volume.clusterByteOffset(2))
    }

    @Test
    fun rejectsVolumeLargerThanPartition() {
        val boot = fat32BootSector(totalSectors = 1_048_576, sectorsPerFat = 1024)
        assertThrows<IllegalArgumentException> {
            FatVolumeParser.parse(boot.reader(), 16L * 1024 * 1024)
        }
    }

    @Test
    fun rejectsFat12() {
        val boot = ByteArray(512)
        val b = ByteBuffer.wrap(boot).order(ByteOrder.LITTLE_ENDIAN)
        b.position(11); b.putShort(512.toShort()); b.put(1.toByte()); b.putShort(1); b.put(2.toByte())
        b.putShort(224.toShort()); b.putShort(2880.toShort()); b.put(0xf0.toByte()); b.putShort(9)
        boot[510] = 0x55; boot[511] = 0xaa.toByte()
        assertThrows<IllegalArgumentException> { FatVolumeParser.parse(boot.reader(), 2880L * 512) }
    }

    private fun fat32BootSector(totalSectors: Int, sectorsPerFat: Int): ByteArray {
        val boot = ByteArray(512)
        val b = ByteBuffer.wrap(boot).order(ByteOrder.LITTLE_ENDIAN)
        b.position(11); b.putShort(512.toShort()); b.put(8.toByte()); b.putShort(32); b.put(2.toByte())
        b.putShort(0); b.putShort(0); b.put(0xf8.toByte()); b.putShort(0)
        b.position(32); b.putInt(totalSectors); b.putInt(sectorsPerFat)
        b.position(44); b.putInt(2)
        boot[510] = 0x55; boot[511] = 0xaa.toByte()
        return boot
    }

    private fun ByteArray.reader() = ByteRangeReader { offset, length ->
        copyOfRange(offset.toInt(), offset.toInt() + length)
    }
}

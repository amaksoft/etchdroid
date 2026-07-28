package eu.depau.etchdroid

import eu.depau.etchdroid.massstorage.fat.RaspberryPiBootVolume
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class RaspberryPiBootVolumeTest {
    @Test
    fun findsMbrFat32PartitionAndWritesProbe() {
        val driver = MemoryBufferBlockDeviceDriver(40L * 1024 * 1024, 512)
        val disk = driver.backingBuffer
        val partitionStart = 2048
        val partitionSectors = (disk.size / 512) - partitionStart
        val mbr = ByteBuffer.wrap(disk).order(ByteOrder.LITTLE_ENDIAN)
        mbr.position(446 + 4); mbr.put(0x0c.toByte())
        mbr.position(446 + 8); mbr.putInt(partitionStart); mbr.putInt(partitionSectors)
        disk[510] = 0x55; disk[511] = 0xaa.toByte()

        val bootOffset = partitionStart * 512
        val boot = ByteBuffer.wrap(disk, bootOffset, 512).slice().order(ByteOrder.LITTLE_ENDIAN)
        boot.position(11); boot.putShort(512.toShort()); boot.put(1.toByte()); boot.putShort(32); boot.put(2.toByte())
        boot.putShort(0); boot.putShort(0); boot.put(0xf8.toByte()); boot.putShort(0)
        boot.position(32); boot.putInt(partitionSectors); boot.putInt(640)
        boot.position(44); boot.putInt(2)
        disk[bootOffset + 510] = 0x55; disk[bootOffset + 511] = 0xaa.toByte()

        val firstFat = bootOffset + 32 * 512
        val secondFat = firstFat + 640 * 512
        putInt(disk, firstFat + 2 * 4, 0x0fff_ffff)
        putInt(disk, secondFat + 2 * 4, 0x0fff_ffff)

        val bootVolume = RaspberryPiBootVolume.find(driver)
        bootVolume.writeProbeFile("probe\n".toByteArray())

        assertEquals(1, bootVolume.partition.index)
        val rootOffset = bootOffset + bootVolume.volume.clusterByteOffset(2).toInt()
        assertEquals("ETCHTESTTXT", disk.copyOfRange(rootOffset, rootOffset + 11).toString(Charsets.US_ASCII))
    }

    private fun putInt(bytes: ByteArray, offset: Int, value: Int) {
        ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(value)
    }
}

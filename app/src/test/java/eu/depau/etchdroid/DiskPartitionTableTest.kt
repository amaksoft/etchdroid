package eu.depau.etchdroid

import eu.depau.etchdroid.massstorage.partition.BlockDeviceByteRangeReader
import eu.depau.etchdroid.massstorage.partition.ByteRangeReader
import eu.depau.etchdroid.massstorage.partition.DiskPartitionTableParser
import eu.depau.etchdroid.massstorage.partition.PartitionTableType
import eu.depau.etchdroid.massstorage.partition.PartitionBlockDeviceDriver
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.nio.ByteBuffer
import java.nio.ByteOrder

class DiskPartitionTableTest {
    @Test
    fun parsesMbrPartitions() {
        val disk = ByteArray(16 * 1024 * 1024)
        mbrEntry(disk, 0, 0x0c, 2048, 8192)
        disk[510] = 0x55
        disk[511] = 0xaa.toByte()

        val partitions = DiskPartitionTableParser.parse(disk.reader(), disk.size.toLong())

        assertEquals(1, partitions.size)
        assertEquals(PartitionTableType.MBR, partitions.single().tableType)
        assertEquals("0c", partitions.single().type)
        assertEquals(2048, partitions.single().firstLba)
        assertEquals(8192L * 512, partitions.single().byteSize(512))
    }

    @Test
    fun parsesProtectiveMbrAndGpt() {
        val disk = ByteArray(16 * 1024 * 1024)
        val sectors = disk.size / 512
        mbrEntry(disk, 0, 0xee, 1, sectors - 1)
        disk[510] = 0x55
        disk[511] = 0xaa.toByte()

        val header = ByteBuffer.wrap(disk, 512, 512).slice().order(ByteOrder.LITTLE_ENDIAN)
        header.put("EFI PART".toByteArray())
        header.position(12); header.putInt(92)
        header.position(72); header.putLong(2)
        header.position(80); header.putInt(8); header.putInt(128)

        val entry = ByteBuffer.wrap(disk, 1024, 128).slice().order(ByteOrder.LITTLE_ENDIAN)
        entry.put(byteArrayOf(0x28, 0x73, 0x2a, 0xc1.toByte(), 0x1f, 0xf8.toByte(), 0xd2.toByte(), 0x11, 0xba.toByte(), 0x4b, 0x00, 0xa0.toByte(), 0xc9.toByte(), 0x3e, 0xc9.toByte(), 0x3b))
        entry.position(32); entry.putLong(2048); entry.putLong(4095)
        entry.position(56); entry.put("boot".toByteArray(Charsets.UTF_16LE))

        val partitions = DiskPartitionTableParser.parse(disk.reader(), disk.size.toLong())

        assertEquals(1, partitions.size)
        assertEquals(PartitionTableType.GPT, partitions.single().tableType)
        assertEquals("c12a7328-f81f-11d2-ba4b-00a0c93ec93b", partitions.single().type)
        assertEquals("boot", partitions.single().name)
    }

    @Test
    fun rejectsPartitionOutsideDevice() {
        val disk = ByteArray(1024 * 1024)
        mbrEntry(disk, 0, 0x0c, 2048, 1)
        disk[510] = 0x55
        disk[511] = 0xaa.toByte()

        assertThrows<IllegalArgumentException> {
            DiskPartitionTableParser.parse(disk.reader(), disk.size.toLong())
        }
    }

    @Test
    fun blockDeviceReaderSupportsUnalignedRanges() {
        val driver = MemoryBufferBlockDeviceDriver(4096, 512).apply { fillWithGrowingSequence() }
        val bytes = BlockDeviceByteRangeReader(driver).read(510, 8)
        assertEquals((510 % 0xff).toByte(), bytes.first())
        assertEquals((517 % 0xff).toByte(), bytes.last())
    }

    @Test
    fun partitionDeviceTranslatesAndBoundsAccess() {
        val driver = MemoryBufferBlockDeviceDriver(4096, 512).apply { fillWithGrowingSequence() }
        val partition = eu.depau.etchdroid.massstorage.partition.DiskPartition(
            PartitionTableType.MBR, 1, 2, 5, "0c",
        )
        val view = PartitionBlockDeviceDriver(driver, partition)
        val bytes = ByteBuffer.allocate(512)

        view.read(0, bytes)

        assertEquals(4, view.blocks)
        assertEquals((1024 % 0xff).toByte(), bytes.array().first())
        assertThrows<IllegalArgumentException> { view.read(4, ByteBuffer.allocate(512)) }
    }

    private fun ByteArray.reader() = ByteRangeReader { offset, length ->
        copyOfRange(offset.toInt(), offset.toInt() + length)
    }

    private fun mbrEntry(disk: ByteArray, index: Int, type: Int, firstLba: Int, sectors: Int) {
        val entry = ByteBuffer.wrap(disk, 446 + index * 16, 16).slice().order(ByteOrder.LITTLE_ENDIAN)
        entry.position(4); entry.put(type.toByte())
        entry.position(8); entry.putInt(firstLba); entry.putInt(sectors)
    }
}

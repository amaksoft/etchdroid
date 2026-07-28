package eu.depau.etchdroid

import eu.depau.etchdroid.massstorage.fat.Fat32RootFileWriter
import eu.depau.etchdroid.massstorage.fat.FatType
import eu.depau.etchdroid.massstorage.fat.FatVolume
import eu.depau.etchdroid.massstorage.partition.ByteRangeAccess
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class Fat32RootFileWriterTest {
    @Test
    fun createsProbeFileAndUpdatesBothFats() {
        val volume = FatVolume(FatType.FAT32, 512, 1, 1, 2, 2, 100, 0, 2)
        val disk = ByteArray(100 * 512)
        val access = disk.access()
        putFatEntry(disk, volume, 0, 2, 0x0fff_ffff)
        putFatEntry(disk, volume, 1, 2, 0x0fff_ffff)
        val content = "EtchDroid FAT probe\n".toByteArray()

        Fat32RootFileWriter(access, volume).putFile("ETCHTEST.TXT", content)

        val rootOffset = volume.clusterByteOffset(2).toInt()
        assertEquals("ETCHTESTTXT", disk.copyOfRange(rootOffset, rootOffset + 11).toString(Charsets.US_ASCII))
        val firstCluster = littleEndianU16(disk, rootOffset + 26)
        assertEquals(3, firstCluster)
        assertEquals(content.size, littleEndianInt(disk, rootOffset + 28))
        assertArrayEquals(content, disk.copyOfRange(volume.clusterByteOffset(3).toInt(), volume.clusterByteOffset(3).toInt() + content.size))
        assertEquals(0x0fff_ffff, fatEntry(disk, volume, 0, 3))
        assertEquals(0x0fff_ffff, fatEntry(disk, volume, 1, 3))
    }

    @Test
    fun allocatesAClusterChainForLargerContent() {
        val volume = FatVolume(FatType.FAT32, 512, 1, 1, 2, 2, 100, 0, 2)
        val disk = ByteArray(100 * 512)
        putFatEntry(disk, volume, 0, 2, 0x0fff_ffff)
        putFatEntry(disk, volume, 1, 2, 0x0fff_ffff)

        Fat32RootFileWriter(disk.access(), volume).putFile("PROBE.BIN", ByteArray(700) { it.toByte() })

        assertEquals(4, fatEntry(disk, volume, 0, 3))
        assertEquals(0x0fff_ffff, fatEntry(disk, volume, 0, 4))
    }

    @Test
    fun replacesExistingFileThenFreesOldChain() {
        val volume = FatVolume(FatType.FAT32, 512, 1, 1, 2, 2, 100, 0, 2)
        val disk = ByteArray(100 * 512)
        putFatEntry(disk, volume, 0, 2, 0x0fff_ffff)
        putFatEntry(disk, volume, 1, 2, 0x0fff_ffff)
        val writer = Fat32RootFileWriter(disk.access(), volume)
        writer.putFile("CMDLINE.TXT", "old".toByteArray())
        val rootOffset = volume.clusterByteOffset(2).toInt()
        val oldCluster = littleEndianU16(disk, rootOffset + 26)

        writer.putFile("CMDLINE.TXT", "new content".toByteArray())

        val newCluster = littleEndianU16(disk, rootOffset + 26)
        assertEquals(0, fatEntry(disk, volume, 0, oldCluster))
        assertEquals(0x0fff_ffff, fatEntry(disk, volume, 0, newCluster))
        assertArrayEquals(
            "new content".toByteArray(),
            disk.copyOfRange(volume.clusterByteOffset(newCluster.toLong()).toInt(), volume.clusterByteOffset(newCluster.toLong()).toInt() + 11),
        )
    }

    @Test
    fun createsAndReplacesLongFilename() {
        val volume = FatVolume(FatType.FAT32, 512, 1, 1, 2, 2, 100, 0, 2)
        val disk = ByteArray(100 * 512)
        putFatEntry(disk, volume, 0, 2, 0x0fff_ffff)
        putFatEntry(disk, volume, 1, 2, 0x0fff_ffff)
        val writer = Fat32RootFileWriter(disk.access(), volume)

        writer.putFile("network-config", "version: 2\n".toByteArray())
        writer.putFile("network-config", "version: 3\n".toByteArray())

        assertEquals("version: 3\n", writer.readFile("network-config").toString(Charsets.UTF_8))
        val root = volume.clusterByteOffset(2).toInt()
        assertTrue((0 until 512 step 32).any { (disk[root + it + 11].toInt() and 0xff) == 0x0f })
    }

    private fun ByteArray.access() = object : ByteRangeAccess {
        override fun read(offset: Long, length: Int) = copyOfRange(offset.toInt(), offset.toInt() + length)
        override fun write(offset: Long, bytes: ByteArray) {
            bytes.copyInto(this@access, offset.toInt())
        }
    }

    private fun putFatEntry(disk: ByteArray, volume: FatVolume, fat: Int, cluster: Int, value: Int) {
        val offset = ((volume.firstFatSector + fat * volume.sectorsPerFat) * 512 + cluster * 4).toInt()
        ByteBuffer.wrap(disk, offset, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(value)
    }

    private fun fatEntry(disk: ByteArray, volume: FatVolume, fat: Int, cluster: Int): Int {
        val offset = ((volume.firstFatSector + fat * volume.sectorsPerFat) * 512 + cluster * 4).toInt()
        return ByteBuffer.wrap(disk, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int
    }

    private fun littleEndianU16(bytes: ByteArray, offset: Int) =
        ByteBuffer.wrap(bytes, offset, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xffff
    private fun littleEndianInt(bytes: ByteArray, offset: Int) =
        ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int
}

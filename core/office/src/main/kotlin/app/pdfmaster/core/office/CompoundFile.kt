package app.pdfmaster.core.office

/**
 * The container a Word 97-2003 .doc lives in: OLE2, a.k.a. the Compound File
 * Binary Format — a whole little FAT filesystem inside one file, with a sector
 * table, a directory tree, and a second smaller allocation scheme for short
 * streams.
 *
 * A .doc keeps its text in one stream ("WordDocument") and the tables that
 * describe the text in another ("0Table" or "1Table"), so nothing can be read
 * until the container is. Implemented here rather than pulled in, because the
 * only library that does this well on the JVM brings a large dependency tree for
 * what is, in the end, a few hundred lines of pointer chasing.
 *
 * Bounds are checked on every hop. The format is a graph of file offsets, and a
 * corrupt one — or a deliberately malformed one — otherwise walks straight off
 * the end of the array or loops forever.
 */
internal class CompoundFile private constructor(
    private val data: ByteArray,
    private val sectorSize: Int,
    private val miniSectorSize: Int,
    private val fat: IntArray,
    private val miniFat: IntArray,
    private val directory: List<DirectoryEntry>,
    private val miniStream: ByteArray,
) {

    /** A stream by name, case-insensitively; .doc names sometimes vary in case. */
    fun stream(name: String): ByteArray? {
        val entry = directory.firstOrNull {
            it.type == TYPE_STREAM && it.name.equals(name, ignoreCase = true)
        } ?: return null
        return if (entry.size < MINI_CUTOFF) {
            readChain(miniStream, miniFat, entry.startSector, entry.size.toInt(), miniSectorSize, 0)
        } else {
            readChain(data, fat, entry.startSector, entry.size.toInt(), sectorSize, sectorSize)
        }
    }

    /**
     * Walks one allocation chain and concatenates its sectors.
     *
     * [headerOffset] is the sector-numbering origin: the main file numbers
     * sector 0 as starting just past the 512-byte header, while the mini stream
     * numbers from its own byte zero.
     */
    private fun readChain(
        source: ByteArray,
        table: IntArray,
        start: Int,
        size: Int,
        unit: Int,
        headerOffset: Int,
    ): ByteArray {
        val out = ByteArray(size)
        var written = 0
        var sector = start
        var hops = 0
        val maxHops = table.size + 1

        while (sector in 0 until table.size && written < size && hops++ < maxHops) {
            val offset = headerOffset + sector.toLong() * unit
            if (offset < 0 || offset + unit > source.size) break
            val take = minOf(unit, size - written)
            System.arraycopy(source, offset.toInt(), out, written, take)
            written += take
            sector = table[sector]
        }
        return if (written == size) out else out.copyOf(written)
    }

    private data class DirectoryEntry(
        val name: String,
        val type: Int,
        val startSector: Int,
        val size: Long,
    )

    companion object {
        private const val TYPE_STREAM = 2
        private const val TYPE_ROOT = 5
        private const val MINI_CUTOFF = 4096L
        private const val END_OF_CHAIN = -2 // 0xFFFFFFFE
        private const val DIRECTORY_ENTRY_BYTES = 128

        fun parse(data: ByteArray): CompoundFile {
            if (data.size < 512) throw OfficeFormatException("This .doc file is truncated.")
            val signature = longAt(data, 0)
            if (signature != -0x1EE1_0E5E_5E10_0E30L && u32(data, 0) != 0xE011CFD0L) {
                throw OfficeFormatException("This is not a Word 97-2003 document.")
            }

            val sectorSize = 1 shl u16(data, 0x1E)
            val miniSectorSize = 1 shl u16(data, 0x20)
            if (sectorSize !in 128..65536 || miniSectorSize !in 8..sectorSize) {
                throw OfficeFormatException("This .doc file has an unreadable layout.")
            }

            val fatSectorCount = u32(data, 0x2C).toInt()
            val firstDirectorySector = u32(data, 0x30).toInt()
            val firstMiniFatSector = u32(data, 0x3C).toInt()
            val miniFatSectorCount = u32(data, 0x40).toInt()
            var difatSector = u32(data, 0x44).toInt()
            val difatSectorCount = u32(data, 0x48).toInt()

            // The first 109 FAT sector numbers live in the header; any more are
            // chained through DIFAT sectors.
            val fatSectors = ArrayList<Int>(fatSectorCount.coerceIn(0, 1 shl 20))
            for (i in 0 until minOf(109, fatSectorCount)) {
                fatSectors += u32(data, 0x4C + i * 4).toInt()
            }
            var difatHops = 0
            while (difatSector >= 0 && fatSectors.size < fatSectorCount &&
                difatHops++ <= difatSectorCount + 1
            ) {
                val start = sectorOffset(difatSector, sectorSize)
                if (start + sectorSize > data.size) break
                val base = start.toInt()
                val perSector = sectorSize / 4 - 1
                for (i in 0 until perSector) {
                    if (fatSectors.size >= fatSectorCount) break
                    fatSectors += u32(data, base + i * 4).toInt()
                }
                difatSector = u32(data, base + perSector * 4).toInt()
            }

            val fat = readTable(data, fatSectors, sectorSize)
            val miniFat = readTable(data, chain(fat, firstMiniFatSector, miniFatSectorCount), sectorSize)

            // Directory first, because the root entry is what points at the mini stream.
            val directoryBytes = concatChain(data, fat, firstDirectorySector, sectorSize)
            val directory = ArrayList<DirectoryEntry>()
            var offset = 0
            while (offset + DIRECTORY_ENTRY_BYTES <= directoryBytes.size) {
                val nameLength = u16(directoryBytes, offset + 0x40)
                val characters = ((nameLength / 2) - 1).coerceIn(0, 31)
                val name = buildString {
                    for (i in 0 until characters) {
                        val code = u16(directoryBytes, offset + i * 2)
                        if (code != 0) append(code.toChar())
                    }
                }
                directory += DirectoryEntry(
                    name = name,
                    type = directoryBytes[offset + 0x42].toInt() and 0xFF,
                    startSector = u32(directoryBytes, offset + 0x74).toInt(),
                    size = u32(directoryBytes, offset + 0x78),
                )
                offset += DIRECTORY_ENTRY_BYTES
            }

            val root = directory.firstOrNull { it.type == TYPE_ROOT }
            val miniStream = if (root == null) ByteArray(0) else {
                concatChain(data, fat, root.startSector, sectorSize).copyOf(
                    root.size.coerceAtMost(Int.MAX_VALUE.toLong()).toInt().coerceAtLeast(0),
                )
            }

            return CompoundFile(data, sectorSize, miniSectorSize, fat, miniFat, directory, miniStream)
        }

        private fun sectorOffset(sector: Int, sectorSize: Int) = sectorSize + sector.toLong() * sectorSize

        /** Reads a set of sectors and flattens them into one array of sector numbers. */
        private fun readTable(data: ByteArray, sectors: List<Int>, sectorSize: Int): IntArray {
            val entries = IntArray(sectors.size * (sectorSize / 4))
            var index = 0
            for (sector in sectors) {
                val base = sectorOffset(sector, sectorSize)
                for (i in 0 until sectorSize / 4) {
                    val at = base + i * 4
                    entries[index++] = if (at + 4 <= data.size) u32(data, at.toInt()).toInt() else END_OF_CHAIN
                }
            }
            return entries
        }

        private fun chain(fat: IntArray, start: Int, limit: Int): List<Int> {
            val out = ArrayList<Int>()
            var sector = start
            while (sector in fat.indices && out.size < limit + 1) {
                out += sector
                sector = fat[sector]
            }
            return out
        }

        private fun concatChain(data: ByteArray, fat: IntArray, start: Int, sectorSize: Int): ByteArray {
            val sectors = ArrayList<Int>()
            var sector = start
            var hops = 0
            while (sector in fat.indices && hops++ <= fat.size) {
                sectors += sector
                sector = fat[sector]
            }
            val out = ByteArray(sectors.size * sectorSize)
            var written = 0
            for (each in sectors) {
                val base = sectorOffset(each, sectorSize)
                if (base + sectorSize > data.size) break
                System.arraycopy(data, base.toInt(), out, written, sectorSize)
                written += sectorSize
            }
            return if (written == out.size) out else out.copyOf(written)
        }

        private fun longAt(data: ByteArray, at: Int): Long {
            var value = 0L
            for (i in 7 downTo 0) value = (value shl 8) or (data[at + i].toLong() and 0xFF)
            return value
        }
    }
}

internal fun u16(data: ByteArray, at: Int): Int {
    if (at < 0 || at + 2 > data.size) return 0
    return (data[at].toInt() and 0xFF) or ((data[at + 1].toInt() and 0xFF) shl 8)
}

internal fun u32(data: ByteArray, at: Int): Long {
    if (at < 0 || at + 4 > data.size) return 0
    return (data[at].toLong() and 0xFF) or
        ((data[at + 1].toLong() and 0xFF) shl 8) or
        ((data[at + 2].toLong() and 0xFF) shl 16) or
        ((data[at + 3].toLong() and 0xFF) shl 24)
}

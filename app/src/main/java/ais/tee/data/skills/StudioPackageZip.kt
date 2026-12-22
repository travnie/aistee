package ais.tee.data.skills

import java.io.OutputStream
import java.io.InputStream
import java.io.ByteArrayOutputStream
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import java.util.zip.ZipException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Writes a user-reviewed Studio draft; never installs, executes or enables its contents. */
internal object StudioPackageZip {
    fun write(output: OutputStream, draft: StudioPackageFiles) {
        require(draft.paths.size in 2..128 && draft.paths.size == draft.files.size + draft.attachments.size) { "Invalid Studio package file count." }
        val paths = draft.paths
        require(paths.all { path ->
            path.isNotBlank() && path.length <= STUDIO_PACKAGE_MAX_PATH_CHARS && !path.startsWith('/') &&
                !path.contains('\\') && !path.contains(':') &&
                path.split('/').all { it.isNotBlank() && it != "." && it != ".." }
        }) { "Invalid Studio package path." }
        val folded = paths.map { it.lowercase() }.toSet()
        require(paths.size == folded.size && folded.none { path ->
            path.split('/').dropLast(1).runningReduce { a, b -> "$a/$b" }.any { it in folded }
        }) {
            "Duplicate Studio package paths."
        }
        require(draft.files.values.sumOf { it.encodeToByteArray().size.toLong() } +
            draft.attachments.values.sumOf { it.size.toLong() } <= 8_388_608L) {
            "Studio package is too large."
        }
        ZipOutputStream(output).use { zip ->
            paths.sorted().forEach { name ->
                zip.putNextEntry(ZipEntry(name).apply { time = 0L })
                zip.write(draft.attachments[name] ?: draft.files.getValue(name).encodeToByteArray())
                zip.closeEntry()
            }
        }
    }
    /**
     * Read a ZIP as bounded inert bytes. Never extract paths onto disk.
     * Accept a direct package or a single enclosing folder, as repository ZIPs use.
     */
    fun read(input: InputStream): StudioImportedPackage {
        try {
            // Bound compressed bytes too: tiny output can still require excessive input.
            val archive = input.use { readLimited(it, 10 * 1024 * 1024) }
            val files = linkedMapOf<String, ByteArray>()
            val names = linkedMapOf<String, Boolean>()
            val records = linkedMapOf<String, ZipEntry>()
            var total = 0
            ZipInputStream(ByteArrayInputStream(archive)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val path = if (entry.isDirectory) entry.name.removeSuffix("/") else entry.name
                    importRequire(isSafeArchivePath(path) && path.none { it.isISOControl() },
                        "Archive contains an unsafe path.")
                    // Allow an enclosing filesystem-sized folder in addition to the package path.
                    importRequire(path.length <= STUDIO_PACKAGE_MAX_PATH_CHARS + 256,
                        "Archive path exceeds the enclosing-folder size limit.")
                    val folded = path.lowercase(java.util.Locale.ROOT)
                    importRequire(names.size < 256 && folded !in names,
                        "Archive has duplicate paths or too many entries.")
                    names[folded] = entry.isDirectory
                    val data = readLimited(zip, if (entry.isDirectory) 0 else 8_388_608 - total)
                    if (!entry.isDirectory) {
                        importRequire(files.size < 128, "Archive contains too many files.")
                        files[path] = data
                        total += data.size
                    }
                    zip.closeEntry()
                    records[entry.name] = entry
                }
            }
            verifyDirectory(archive, records)
            importRequire(names.keys.none { path ->
                path.split('/').dropLast(1).runningReduce { a, b -> "$a/$b" }
                    .any { names[it] == false }
            }, "Archive contains conflicting file and directory paths.")
            val relative = packageRoot(files)
            return StudioPackageImport.parse(relative)
        } catch (_: ZipException) {
            throw StudioPackageImportException("The selected file is not a valid plugin ZIP.")
        }
    }

    // ZipInputStream alone treats a short local header as EOF. Check the end record,
    // central directory and local record spans against the entries actually read.
    private fun verifyDirectory(archive: ByteArray, records: Map<String, ZipEntry>) {
        fun valid(condition: Boolean) = importRequire(condition, "Plugin ZIP is incomplete or has inconsistent directory records.")
        fun u16(i: Int): Int = (archive[i].toInt() and 255) or ((archive[i + 1].toInt() and 255) shl 8)
        fun u32(i: Int): Long = u16(i).toLong() or (u16(i + 2).toLong() shl 16)

        val end = (archive.size - 22 downTo maxOf(0, archive.size - 22 - 65535)).firstOrNull {
            u32(it) == 0x06054b50L && it + 22 + u16(it + 20) == archive.size
        } ?: throw StudioPackageImportException("Plugin ZIP is incomplete or has inconsistent directory records.")
        val count = u16(end + 10)
        val start = u32(end + 16)
        valid(u16(end + 4) == 0 && u16(end + 6) == 0 && u16(end + 8) == count &&
            count == records.size && start <= end && u32(end + 12) == end - start)
        val centralStart = start.toInt()
        var pos = centralStart
        val seen = hashSetOf<String>()
        val spans = sortedMapOf<Int, Int>()
        repeat(count) {
            valid(pos <= end - 46 && u32(pos) == 0x02014b50L)
            val nameLength = u16(pos + 28)
            val next = pos + 46 + nameLength + u16(pos + 30) + u16(pos + 32)
            valid(next <= end && u16(pos + 34) == 0)
            val nameBytes = archive.copyOfRange(pos + 46, pos + 46 + nameLength)
            val name = nameBytes.decodeToString()
            val entry = records[name]
            valid(entry != null && seen.add(name) && nameBytes.contentEquals(name.encodeToByteArray()))
            val record = requireNotNull(entry)
            val crc = u32(pos + 16)
            val compressed = u32(pos + 20)
            val size = u32(pos + 24)
            val flags = u16(pos + 8)
            val method = u16(pos + 10)
            valid(record.crc == crc && record.compressedSize == compressed && record.size == size &&
                record.method == method)
            val offset = u32(pos + 42)
            valid(offset <= centralStart - 30L)
            val local = offset.toInt()
            valid(u32(local) == 0x04034b50L && u16(local + 6) == flags &&
                u16(local + 8) == method && u16(local + 26) == nameLength)
            val data = local + 30 + nameLength + u16(local + 28)
            val dataEnd = data.toLong() + compressed
            valid(dataEnd <= centralStart && nameBytes.contentEquals(archive.copyOfRange(local + 30, local + 30 + nameLength)))
            var localEnd = dataEnd.toInt()
            if (flags and 8 != 0) {
                valid(localEnd <= centralStart - 12)
                if (u32(localEnd) == 0x08074b50L) localEnd += 4
                valid(localEnd <= centralStart - 12 && u32(localEnd) == crc &&
                    u32(localEnd + 4) == compressed && u32(localEnd + 8) == size)
                localEnd += 12
            } else {
                valid(u32(local + 14) == crc && u32(local + 18) == compressed && u32(local + 22) == size)
            }
            valid(spans.put(local, localEnd) == null)
            pos = next
        }
        valid(pos == end)
        var expectedOffset = 0
        spans.forEach { (offset, localEnd) ->
            valid(offset == expectedOffset)
            expectedOffset = localEnd
        }
        valid(expectedOffset == centralStart)
    }

    private fun packageRoot(files: Map<String, ByteArray>): Map<String, ByteArray> {
        val known = StudioPackageHost.entries.map(StudioPackageAdapters::manifestPath).toSet()
        if (files.keys.any { it in known }) return files
        val root = files.keys.map { it.substringBefore('/', missingDelimiterValue = "") }.toSet().singleOrNull()
        importRequire(!root.isNullOrEmpty(), "Expected a plugin manifest at the ZIP root or one enclosing folder.")
        val relative = files.mapKeys { (path, _) -> path.removePrefix("$root/") }
        importRequire(relative.keys.any { it in known }, "No supported plugin manifest found.")
        return relative
    }

    private fun readLimited(input: InputStream, limit: Int): ByteArray {
        val result = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            importRequire(result.size() + count <= limit, "Plugin archive exceeds the size limit.")
            result.write(buffer, 0, count)
        }
        return result.toByteArray()
    }

    private fun importRequire(condition: Boolean, message: String) {
        if (!condition) throw StudioPackageImportException(message)
    }

}

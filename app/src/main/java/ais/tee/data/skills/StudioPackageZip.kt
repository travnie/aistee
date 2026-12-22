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
            var total = 0
            ZipInputStream(ByteArrayInputStream(archive)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val path = if (entry.isDirectory) entry.name.removeSuffix("/") else entry.name
                    importRequire(isSafeArchivePath(path) && path.length <= 340 &&
                        path.none { it.isISOControl() }, "Archive contains an unsafe path.")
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
                }
            }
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

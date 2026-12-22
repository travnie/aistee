package ais.tee.data.skills

import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Writes a user-reviewed Studio draft; never installs, executes or enables its contents. */
internal object StudioPackageZip {
    fun write(output: OutputStream, draft: StudioPackageFiles) {
        require(draft.paths.size in 2..128 && draft.paths.size == draft.files.size + draft.attachments.size) { "Invalid Studio package file count." }
        val paths = draft.paths
        require(paths.all { path ->
            path.isNotBlank() && path.length <= 240 && !path.startsWith('/') &&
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
}

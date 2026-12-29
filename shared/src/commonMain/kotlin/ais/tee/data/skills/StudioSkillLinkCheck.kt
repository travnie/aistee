package ais.tee.data.skills

/** One relative SKILL.md link or image target that is not part of the exported package. */
data class StudioSkillLinkWarning(val skillPath: String, val target: String)

/**
 * Finds relative Markdown links and images in package SKILL.md files that point at
 * files or folders the package does not contain. Warning only; never blocks the export.
 */
object StudioSkillLinkCheck {
    private val schemePattern = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")
    private val backtickRunPattern = Regex("`+")
    private val percentRunPattern = Regex("(?:%[0-9A-Fa-f]{2})+")
    private val fencePattern = Regex("""^\s*(`{3,}|~{3,})""")
    private val linkPattern = Regex(
        """!?\[[^\[\]\n]*\]\(\s*(<[^<>\n]*>|[^\s()]+)(?:\s+(?:"[^"]*"|'[^']*'|\([^()]*\)))?\s*\)"""
    )

    fun warnings(pack: StudioPackageFiles): List<StudioSkillLinkWarning> {
        val paths = pack.paths
        val warnings = mutableListOf<StudioSkillLinkWarning>()
        pack.files.forEach file@{ entry ->
            val path = entry.key
            if (path != "SKILL.md" && !path.endsWith("/SKILL.md")) return@file
            val base = path.substringBeforeLast('/', "")
            markdownLinkTargets(entry.value).forEach target@{ raw ->
                val target = normalizeTarget(raw) ?: return@target
                val resolved = resolveAgainst(base, target)
                val present = when {
                    resolved == null -> false
                    resolved.isEmpty() -> paths.isNotEmpty()
                    else -> resolved in paths || paths.any { it.startsWith("$resolved/") }
                }
                if (!present) warnings += StudioSkillLinkWarning(path, raw)
            }
        }
        return warnings
    }

    /** Inline `[text](target)` / `![alt](target)` targets outside fenced and inline code. */
    private fun markdownLinkTargets(content: String): List<String> {
        val targets = mutableListOf<String>()
        var fenceChar: Char? = null
        var fenceLength = 0
        content.lineSequence().forEach line@{ line ->
            val fence = fencePattern.find(line)
            if (fence != null) {
                val marker = fence.groupValues[1]
                if (fenceChar == null) {
                    fenceChar = marker[0]
                    fenceLength = marker.length
                } else if (marker[0] == fenceChar && marker.length >= fenceLength &&
                    line.substring(fence.range.last + 1).isBlank()
                ) {
                    fenceChar = null
                }
                return@line
            }
            if (fenceChar != null) return@line
            val cleaned = withoutInlineCode(line)
            linkPattern.findAll(cleaned).forEach { match -> targets += match.groupValues[1] }
        }
        return targets
    }

    /** Blanks inline code: a run of backticks closes at the next run of the same length. */
    private fun withoutInlineCode(line: String): String {
        val runs = backtickRunPattern.findAll(line).map { it.range }.toList()
        if (runs.isEmpty()) return line
        val lengths = runs.map { it.last - it.first }
        val result = StringBuilder()
        var copied = 0
        var open = 0
        while (open < runs.size) {
            var close = open + 1
            while (close < runs.size && lengths[close] != lengths[open]) close++
            if (close < runs.size) {
                result.appendRange(line, copied, runs[open].first).append(' ')
                copied = runs[close].last + 1
                open = close + 1
            } else {
                open++
            }
        }
        return result.append(line.substring(copied)).toString()
    }

    /** Strips <>, fragment, query and percent-escapes; null when the target is not a relative path. */
    private fun normalizeTarget(raw: String): String? {
        var target = raw
        if (target.length >= 2 && target.startsWith('<') && target.endsWith('>')) {
            target = target.substring(1, target.length - 1)
        }
        val cut = target.indexOfFirst { it == '#' || it == '?' }
        if (cut >= 0) target = target.substring(0, cut)
        target = percentRunPattern.replace(target) { run ->
            run.value.chunked(3).map { it.substring(1).toInt(16).toByte() }.toByteArray().decodeToString()
        }
        if (target.isEmpty() || target.startsWith('/') || schemePattern.containsMatchIn(target)) {
            return null
        }
        return target
    }

    /** Resolves ./ and ../ against the skill folder; null when the target climbs above the root. */
    private fun resolveAgainst(base: String, target: String): String? {
        val parts = mutableListOf<String>()
        if (base.isNotEmpty()) parts += base.split('/')
        target.split('/').forEach { part ->
            when (part) {
                "", "." -> Unit
                ".." -> {
                    if (parts.isEmpty()) return null
                    parts.removeAt(parts.lastIndex)
                }
                else -> parts += part
            }
        }
        return parts.joinToString("/")
    }
}

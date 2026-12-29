package ais.tee.data.skills

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StudioSkillLinkCheckTest {
    private fun pack(
        skillPath: String,
        content: String,
        extraFiles: Map<String, String> = emptyMap(),
        attachments: Map<String, ByteArray> = emptyMap(),
    ): StudioPackageFiles = StudioPackageFiles(
        "demo",
        LinkedHashMap<String, String>().apply {
            put(skillPath, content)
            putAll(extraFiles)
        },
        attachments
    )

    @Test
    fun percentEscapedNamesMatchUnicodeFiles() {
        val pack = pack(
            "SKILL.md", "[a](references/caf%C3%A9.md) [b](my%20notes.md)",
            attachments = mapOf("references/café.md" to byteArrayOf(1), "my notes.md" to byteArrayOf(2))
        )
        assertTrue(StudioSkillLinkCheck.warnings(pack).isEmpty())
    }

    @Test
    fun unmatchedBackticksDoNotHideALink() {
        val warnings = StudioSkillLinkCheck.warnings(pack("SKILL.md", "``code` [x](gone.md)"))
        assertEquals(listOf("gone.md"), warnings.map { it.target })
    }

    @Test
    fun aLongLineOfBracketsIsScannedQuickly() {
        assertTrue(StudioSkillLinkCheck.warnings(pack("SKILL.md", "[".repeat(120_000))).isEmpty())
    }

    @Test
    fun aFenceWithAnInfoStringDoesNotCloseABlock() {
        val content = listOf("```", "```python", "[x](missing.md)", "```").joinToString("\n")
        assertTrue(StudioSkillLinkCheck.warnings(pack("SKILL.md", content)).isEmpty())
    }

    @Test
    fun existingFilesFoldersAndParentPathsPass() {
        val content = """
            # Skill
            See [guide](references/guide.md) and [script](./scripts/run.sh).
            Sibling: [other](../other/SKILL.md). Folder: [refs](references).
            Root doc: [readme](../../README.md).
        """.trimIndent()
        val pack = pack(
            "skills/first/SKILL.md", content,
            extraFiles = mapOf("skills/other/SKILL.md" to "other", "README.md" to "readme"),
            attachments = mapOf(
                "skills/first/references/guide.md" to byteArrayOf(1),
                "skills/first/scripts/run.sh" to byteArrayOf(2)
            )
        )
        assertTrue(StudioSkillLinkCheck.warnings(pack).isEmpty())
    }

    @Test
    fun warnsAboutMissingTargetsImagesAndRootEscape() {
        val content = """
            [a](references/missing.md)
            [b](../other/nope.md)
            [c](../../../outside.md)
            ![img](assets/pic.png)
        """.trimIndent()
        val pack = pack(
            "skills/first/SKILL.md", content,
            extraFiles = mapOf("skills/other/SKILL.md" to "other"),
            attachments = mapOf("skills/first/references/guide.md" to byteArrayOf(1))
        )
        assertEquals(
            listOf(
                StudioSkillLinkWarning("skills/first/SKILL.md", "references/missing.md"),
                StudioSkillLinkWarning("skills/first/SKILL.md", "../other/nope.md"),
                StudioSkillLinkWarning("skills/first/SKILL.md", "../../../outside.md"),
                StudioSkillLinkWarning("skills/first/SKILL.md", "assets/pic.png")
            ),
            StudioSkillLinkCheck.warnings(pack)
        )
    }

    @Test
    fun ignoresSchemesProtocolRelativeFragmentsAndCode() {
        val content = """
            [web](https://example.org/x.md) [mail](mailto:a@b.c) [cdn](//cdn.example.org/x.png)
            [frag](#section) [query](?q=1) [abs](/rooted.md)
            `[inline](missing.md)` and ``[double](missing.md)``
            ```kotlin
            [fenced](missing.md)
            ```
            ~~~
            [alsoFenced](missing.md)
            ~~~
            [real](present.md)
        """.trimIndent()
        val pack = pack(
            "skills/first/SKILL.md", content,
            attachments = mapOf("skills/first/present.md" to byteArrayOf(1))
        )
        assertTrue(StudioSkillLinkCheck.warnings(pack).isEmpty())
    }

    @Test
    fun stripsTitlesAnglesQueryFragmentAndDecodesSpaces() {
        val content = """
            [a](<references/my guide.md> "Title")
            [b](references/other.md?x=1#frag)
            [c](references/sp%20ace.md)
            [d](references/gone.md 'Nope')
        """.trimIndent()
        val pack = pack(
            "skills/first/SKILL.md", content,
            attachments = mapOf(
                "skills/first/references/my guide.md" to byteArrayOf(1),
                "skills/first/references/other.md" to byteArrayOf(2),
                "skills/first/references/sp ace.md" to byteArrayOf(3)
            )
        )
        assertEquals(
            listOf(StudioSkillLinkWarning("skills/first/SKILL.md", "references/gone.md")),
            StudioSkillLinkCheck.warnings(pack)
        )
    }

    @Test
    fun scansOnlySkillFilesAndHandlesRootSkill() {
        val pack = pack(
            "SKILL.md", "[ok](docs/x.md) [bad](docs/y.md)",
            extraFiles = mapOf("README.md" to "[ignored](missing.md)"),
            attachments = mapOf("docs/x.md" to byteArrayOf(1))
        )
        assertEquals(
            listOf(StudioSkillLinkWarning("SKILL.md", "docs/y.md")),
            StudioSkillLinkCheck.warnings(pack)
        )
    }

    @Test
    fun emptyFolderTargetAndSelfFolderPass() {
        val content = "[self](./) [dir](references/)"
        val pack = pack(
            "skills/first/SKILL.md", content,
            attachments = mapOf("skills/first/references/guide.md" to byteArrayOf(1))
        )
        assertTrue(StudioSkillLinkCheck.warnings(pack).isEmpty())
        val emptyPack = pack("skills/first/SKILL.md", "[dir](references/)")
        assertEquals(
            listOf(StudioSkillLinkWarning("skills/first/SKILL.md", "references/")),
            StudioSkillLinkCheck.warnings(emptyPack)
        )
    }
}

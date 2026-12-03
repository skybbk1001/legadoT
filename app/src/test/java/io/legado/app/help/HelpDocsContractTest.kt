package io.legado.app.help

import io.legado.app.ProjectSources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HelpDocsContractTest {

    @Test
    fun allShowHelpCallsResolveToExistingMarkdownFiles() {
        val javaRoot = ProjectSources.appFile("src/main/java")
        val showHelpRegex = Regex("""showHelp\("([^"]+)"\)""")
        val referenced = sortedSetOf<String>()

        javaRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                val text = file.readText()
                showHelpRegex.findAll(text).forEach { match ->
                    referenced.add(match.groupValues[1])
                }
            }

        assertTrue("Expected at least 10 showHelp references", referenced.size >= 10)
        for (name in referenced) {
            assertTrue(
                "Missing help markdown file for showHelp(\"$name\")",
                ProjectSources.existsApp("src/main/assets/web/help/md/$name.md")
            )
        }
    }

    @Test
    fun mcpHelpDescriptionsStayInSyncWithHelpAssets() {
        val helpDir = ProjectSources.appFile("src/main/assets/web/help/md")
        val assetNames = helpDir.listFiles()
            ?.filter { it.isFile && it.extension == "md" }
            ?.map { it.nameWithoutExtension }
            ?.toSet()
            ?: emptySet()
        assertTrue("Expected help markdown assets", assetNames.isNotEmpty())

        val serverKt = ProjectSources.app("src/main/java/io/legado/app/web/mcp/McpToolServer.kt")
        val mapBlock = serverKt
            .substringAfter("private val helpDescriptions = mapOf(")
            .substringBefore("    )")
        val registeredNames = Regex(""""([^"]+)"\s+to\s+"""")
            .findAll(mapBlock)
            .map { it.groupValues[1] }
            .toSet()

        assertEquals(
            "McpToolServer.helpDescriptions keys should exactly match help/*.md assets",
            assetNames,
            registeredNames
        )
    }

    @Test
    fun helpDocsContainNoObsoleteUpstreamLinksOrEmails() {
        val helpDir = ProjectSources.appFile("src/main/assets/web/help/md")
        val forbidden = listOf(
            "github.com/gedoor/legado/blob/master/",
            "cdn.jsdelivr.net/gh/gedoor/",
            "i@qnmlgb.trade",
        )
        helpDir.listFiles()
            ?.filter { it.isFile && it.extension == "md" }
            ?.forEach { file ->
                val text = file.readText()
                for (token in forbidden) {
                    assertFalse(
                        "${file.name} should not contain obsolete reference '$token'",
                        text.contains(token)
                    )
                }
            }
    }

    @Test
    fun structuredHelpDocsProvideTocSections() {
        val structuredDocs = listOf(
            "appHelp",
            "readMenuHelp",
            "SourceMBookHelp",
            "SourceMRssHelp",
            "replaceRuleHelp",
            "dictRuleHelp",
            "debugHelp",
            "httpTTSHelp",
            "webDavHelp",
            "webDavBookHelp",
            "jsSourceHelp",
            "mcpHelp",
            "autoTaskHelp",
            "ruleHelp",
            "jsHelp",
        )
        for (name in structuredDocs) {
            val md = ProjectSources.app("src/main/assets/web/help/md/$name.md")
            val sections = HelpSections.parse(md)
            assertTrue(
                "$name.md should parse into at least 2 HelpSections for TOC navigation",
                sections.size >= 2
            )
        }
    }
}

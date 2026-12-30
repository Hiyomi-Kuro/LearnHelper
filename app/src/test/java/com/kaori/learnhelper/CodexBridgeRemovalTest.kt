package com.kaori.learnhelper

import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class CodexBridgeRemovalTest {
    @Test
    fun bridgeClassDoesNotExist() {
        try {
            Class.forName("com.kaori.learnhelper.bridge.CodexBridgeReceiver")
            fail("CodexBridgeReceiver should be removed")
        } catch (_: ClassNotFoundException) {
            // expected
        }
    }

    @Test
    fun manifestAndSourceContainNoAllFilesAccessibleBridge() {
        val manifest = findFile("src/main/AndroidManifest.xml")
        val text = manifest.readText()
        assertFalse(text.contains("CodexBridgeReceiver"))
        assertFalse(text.contains("CODEX_BRIDGE"))
        val sourceRoot = findFile("src/main/java")
        val forbidden = listOf("CODEX_BRIDGE", "CodexBridgeReceiver", "bridge_status.json")
        sourceRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
            val source = file.readText()
            forbidden.forEach { token ->
                assertFalse("$token still present in ${file.name}", source.contains(token))
            }
        }
    }

    private fun findFile(relative: String): File {
        val candidates = listOf(File(relative), File("app/$relative"))
        return candidates.firstOrNull { it.exists() } ?: error("File not found: $relative (cwd=${File(".").absolutePath})")
    }
}

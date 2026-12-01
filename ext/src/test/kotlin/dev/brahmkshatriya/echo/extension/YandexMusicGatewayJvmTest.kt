package dev.brahmkshatriya.echo.extension

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test

class YandexMusicGatewayJvmTest {
    @Test
    fun returnsTitleFromStubbedClient() = runAdapterTest("test_returns_track_title")

    @Test
    fun fetchesRealTrackTitleById() {
        assumeTrue(
            "Set YANDEX_MUSIC_TOKEN and YANDEX_MUSIC_TRACK_ID for the live request",
            !System.getenv("YANDEX_MUSIC_TOKEN").isNullOrBlank() &&
                !System.getenv("YANDEX_MUSIC_TRACK_ID").isNullOrBlank(),
        )
        runAdapterTest("test_fetches_real_track_title", showTitle = true)
    }

    private fun runAdapterTest(name: String, showTitle: Boolean = false) {
        val root = findRepoRoot()
        val localPython = listOf(".venv/Scripts/python.exe", ".venv/bin/python")
            .map { root.resolve(it) }.firstOrNull { it.isFile }
        val python = System.getenv("YANDEX_MUSIC_TEST_PYTHON")?.takeIf { it.isNotBlank() }
            ?: localPython?.absolutePath
        assumeTrue("Create .venv or set YANDEX_MUSIC_TEST_PYTHON", python != null)

        val outputFile = Files.createTempFile("yandex-adapter-test-", ".log").toFile()
        try {
            val process = ProcessBuilder(
                requireNotNull(python), "-X", "utf8", "-B", "-m", "unittest", "discover", "-s", "tests/python", "-k", name,
            ).directory(root)
                .redirectErrorStream(true)
                .redirectOutput(outputFile)
                .start()
            try {
                if (!process.waitFor(60, TimeUnit.SECONDS)) fail("Python adapter test timed out")
                val token = System.getenv("YANDEX_MUSIC_TOKEN")?.trim().orEmpty()
                val output = outputFile.readText().let {
                    if (token.isEmpty()) it else it.replace(token, "[redacted]")
                }
                if (process.exitValue() != 0) {
                    fail("Python adapter test failed: $name (exit ${process.exitValue()})\n${output.takeLast(4000)}")
                }
                if (showTitle) output.lineSequence().filter { it.startsWith("Track title: ") }.forEach(::println)
            } finally {
                if (process.isAlive) process.destroyForcibly()
            }
        } finally {
            outputFile.delete()
        }
    }

    private fun findRepoRoot(): File {
        val start = File(System.getProperty("yandex.repoRoot") ?: System.getProperty("user.dir"))
        return generateSequence(start.absoluteFile) { it.parentFile }
            .firstOrNull { it.resolve("tests/python/test_yandex_bridge.py").isFile }
            ?: error("Cannot find the project root from $start. Set the IDE working directory to the project root.")
    }
}

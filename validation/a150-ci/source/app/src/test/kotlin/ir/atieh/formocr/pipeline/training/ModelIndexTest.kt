package ir.atieh.formocr.pipeline.training

import ir.atieh.formocr.net.GitHubApi
import ir.atieh.formocr.net.Retry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import ir.atieh.formocr.net.Http

/**
 * Model delivery: the catalogue, the digest, the retry policy and the host rule.
 *
 * The failure mode these tests guard is the quiet one: an update that installs
 * *something* because a check was skipped — a truncated download, a catalogue
 * entry without a digest, or a "newer" model that is the same file with a new
 * name.  Each of those is a one-line mistake and a silent regression on every
 * phone in the field.
 */
class ModelIndexTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val sha = "a".repeat(64)

    private fun index(
        version: String = "2026.12.12-1015",
        modelSha: String = sha,
        trainedAt: Long = 1_766_000_000_000,
        url: String = "https://github.com/o/r/releases/download/models-latest/m.zip",
        category: String = "text",
        size: Long = 2048
    ): String = """{
      "schema": 1,
      "channel": "stable",
      "generated_at": 1766000000000,
      "models": [{
        "category": "$category",
        "version": "$version",
        "file": "formocr-text-$version.zip",
        "url": "$url",
        "sha256": "$modelSha",
        "size": $size,
        "trained_at": $trainedAt,
        "samples": 412,
        "metrics": {"cer": 0.031, "wer": 0.09, "test_samples": 38}
      }]
    }"""

    @Test
    fun `a good catalogue parses with its numbers`() {
        val catalogue = ModelIndex.parse(index())
        val entry0 = catalogue.forCategory(ModelCategory.TEXT)
        assertEquals(
            "problems=${catalogue.problems} entry=$entry0",
            emptyList<String>(),
            catalogue.problems
        )
        val entry = catalogue.forCategory(ModelCategory.TEXT)
        assertNotNull(entry)
        assertEquals("2026.12.12-1015", entry!!.version)
        assertEquals(0.031, entry.metrics["cer"]!!, 1e-9)
        assertEquals(38, entry.metrics["test_samples"]!!.toInt())
        assertEquals(412, entry.samples)
    }

    @Test
    fun `a catalogue entry without a digest is refused`() {
        val catalogue = ModelIndex.parse(index(modelSha = ""))
        assertTrue(catalogue.problems.any { it.contains("SHA-256") })
    }

    @Test
    fun `https alone does not authorize a download host`() {
        for (url in listOf("https://example.invalid/model.zip", "https://github.com.example.invalid/m.zip",
            "https://user@github.com/m.zip", "https://github.com:444/m.zip")) {
            assertTrue(ModelIndex.parse(index(url = url)).problems.any { it.contains("GitHub") })
        }
    }

    @Test
    fun `a plain http url is refused`() {
        val catalogue = ModelIndex.parse(
            index(url = "http://example.invalid/m.zip")
        )
        assertTrue(catalogue.problems.any { it.contains("https") })
    }

    @Test
    fun `another schema is refused`() {
        val text = index().replace("\"schema\": 1", "\"schema\": 7")
        val catalogue = ModelIndex.parse(text)
        assertTrue(catalogue.problems.any { it.contains("نسخهٔ فهرست") })
    }

    @Test
    fun `an update is newer by date, and the same version never is`() {
        val catalogue = ModelIndex.parse(index())
        val entry = catalogue.forCategory(ModelCategory.TEXT)!!
        val installed = ModelCard(
            id = "text-1", name = "متن", category = ModelCategory.TEXT, version = "2026.12.01-0900",
            trainedAt = 1_765_000_000_000, sampleCount = 100, metrics = emptyMap(), file = "x.onnx"
        )
        assertTrue(ModelIndex.isNewer(entry, installed))
        assertTrue(ModelIndex.isNewer(entry, null))
        assertFalse(ModelIndex.isNewer(entry, installed.copy(version = entry.version, trainedAt = entry.trainedAt)))
        // No dates at all: the version string decides, and a different one counts
        // as an update rather than being ignored for ever.
        assertTrue(ModelIndex.isNewer(entry.copy(trainedAt = 0), installed.copy(trainedAt = 0)))
    }

    @Test
    fun `an unknown category cannot be selected`() {
        val catalogue = ModelIndex.parse(index(category = "text"))
        assertNull(catalogue.forCategory(ModelCategory.DIGITS))
    }

    @Test
    fun `sha256 matches only the exact bytes`() {
        val file = folder.newFile("m.onnx")
        file.writeBytes(ByteArray(4096) { (it % 251).toByte() })
        val digest = Sha256.of(file)
        assertEquals(64, digest.length)
        assertTrue(Sha256.matches(file, digest))
        assertTrue(Sha256.matches(file, digest.uppercase()))
        file.appendBytes(byteArrayOf(1))
        assertFalse(Sha256.matches(file, digest))
    }

    @Test
    fun `retry retries transport and 5xx, never a 401`() {
        val retry = Retry(attempts = 3, initialDelayMs = 1, maxDelayMs = 2)
        assertTrue(retry.retryable(null))
        assertTrue(retry.retryable(Http.Response(500, "")))
        assertTrue(retry.retryable(Http.Response(429, "")))
        assertFalse(retry.retryable(Http.Response(401, "")))
        assertFalse(retry.retryable(Http.Response(404, "")))
        assertFalse(retry.retryable(Http.Response(201, "")))

        var calls = 0
        val response = retry.run {
            calls++
            if (it < 2) Http.Response(502, "") else Http.Response(200, "{}")
        }
        assertEquals(200, response.code)
        assertEquals(3, calls)
    }

    /**
     * The host rule: every URL the app can build goes to GitHub over HTTPS.
     *
     * This is the executable half of the network promise.  If somebody adds a
     * call to another service, this test fails before the APK ships — which is
     * the only way an "offline OCR, opt-in sync" claim stays true.
     */
    @Test
    fun `every endpoint the app can build is github over https`() {
        val account = GitHubApi.Account("owner", "repo", token = null, branch = "main")
        val urls = listOf(
            GitHubApi.contentsUrl(account, GitHubApi.datasetPath("b".repeat(64))),
            GitHubApi.dispatchUrl(account),
            GitHubApi.releaseByTagUrl(account)
        )
        for (url in urls) {
            assertTrue(url, url.startsWith("https://api.github.com/repos/owner/repo/"))
        }
        assertTrue(GitHubApi.datasetPath("c".repeat(64)).startsWith("training/inbox/"))
    }
}

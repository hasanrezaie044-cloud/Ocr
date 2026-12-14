package ir.atieh.formocr.backup

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackupPolicyTest {
    @get:Rule val temp = TemporaryFolder()
    @Test fun excludesCredentialsCachesAndRecursiveBackupContent() {
        for(path in listOf("secrets/account.json", "api_key.txt", "cache/a.jpg", "backups/full.zip", "credentials.json", "tokens/foo")) assertFalse(path, BackupPolicy.include(path))
        for(key in listOf("token_gcm", "api_key", "password", "oauth_token", "tree_uri")) assertFalse(BackupPolicy.safeKey(key))
        for(path in listOf("pages/page_1.jpg", "models/digits_crnn.onnx", "tessdata/fas_best.traineddata", "training/data.zip")) assertTrue(path, BackupPolicy.include(path))
        assertTrue(BackupPolicy.safeKey("enhance_mode"))
    }
    @Test fun rejectsZipSlipAbsolutePathsAndWindowsSeparators() {
        for(path in listOf("../secret", "/tmp/secret", "a/../../secret", "a\\b", "a//b")) {
            try { BackupPolicy.target(temp.root, path); fail(path) } catch (_: IllegalArgumentException) { }
        }
        assertEquals(File(temp.root, "files/pages/a.jpg").canonicalFile, BackupPolicy.target(temp.root, "files/pages/a.jpg"))
    }
    @Test fun hashesContentsAndRedactsKnownNetworkTokenForms() {
        val file = temp.newFile().apply { writeText("abc") }
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", BackupPolicy.hash(file))
        val text = "Authorization: Bearer example-token ghp_example123 github_pat_example123"
        val safe = BackupPolicy.redact(text)
        assertFalse(safe.contains("example"))
        assertTrue(safe.contains("REDACTED"))
    }
}

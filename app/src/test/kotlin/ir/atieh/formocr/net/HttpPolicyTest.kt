package ir.atieh.formocr.net

import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HttpPolicyTest {
    @get:Rule val folder = TemporaryFolder()
    @Test fun validatedDestinationsRedirectsAndCredentialIsolation() {
        assertTrue(GitHubTransportContract.run(folder.newFolder()) > 0)
    }
}

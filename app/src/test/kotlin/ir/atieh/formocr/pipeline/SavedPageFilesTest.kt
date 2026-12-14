package ir.atieh.formocr.pipeline

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SavedPageFilesTest {
    @get:Rule val folder = TemporaryFolder()
    @Test fun resolvesPermanentPageNamesAndLegacyPathsWithoutCacheOrRetry() {
        val root = folder.newFolder("files")
        val pages = File(root, "pages").apply { mkdirs() }
        val page = File(pages, "page_test.jpg").apply { writeText("image") }
        assertEquals(page.canonicalFile, SavedPageFiles.resolve(root, page.name))
        assertEquals(page.canonicalFile, SavedPageFiles.resolve(root, "pages/" + page.name))
        assertEquals(page.canonicalFile, SavedPageFiles.resolve(root, page.absolutePath))
        val legacy = File(root, "old.jpg").apply { writeText("image") }
        assertEquals(legacy.canonicalFile, SavedPageFiles.resolve(root, legacy.name))
        assertNull(SavedPageFiles.resolve(root, "missing.jpg"))
        val outside = folder.newFile("outside.jpg").apply { writeText("private") }
        assertNull(SavedPageFiles.resolve(root, outside.absolutePath))
    }
}

package ir.atieh.formocr.pipeline.training

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class PrivateDigitsExperimentTest {
    private fun card(id: String = PrivateDigitsExperiment.ID, status: ModelStatus = ModelStatus.TRIAL,
                     category: ModelCategory = ModelCategory.DIGITS) = ModelCard(
        id, "test", category, "1", 1L, 65,
        mapOf("cer" to 0.142857, "test_samples" to 10.0), "model.onnx", "charset.txt", status)

    @Test fun normalGateStillBlocksSmallTest() {
        assertFalse(PromotionGate.decide(card(), null).promote)
        assertFalse(PrivateDigitsExperiment.matches(card("other")))
        assertFalse(PrivateDigitsExperiment.matches(card(category = ModelCategory.TEXT)))
    }

    @Test fun forgedIdOrMissingFilesCannotActivate() {
        val root = Files.createTempDirectory("digits-trial").toFile()
        try {
            val state = RegistryState(listOf(card()))
            assertNull(PrivateDigitsExperiment.activate(state, card().id, root, false))
            assertNull(PrivateDigitsExperiment.activate(state, card().id, root, true))
            java.io.File(root, "model.onnx").writeText("fake")
            java.io.File(root, "charset.txt").writeText("fake")
            assertFalse(PrivateDigitsExperiment.verified(card(), root))
            assertNull(PrivateDigitsExperiment.activate(state, card().id, root, true))
        } finally { root.deleteRecursively() }
    }

    @Test fun stopRestoresBundledFallbackWithoutArchive() {
        val text = card("text", ModelStatus.PRODUCTION, ModelCategory.TEXT)
        val state = RegistryState(listOf(card(status = ModelStatus.PRODUCTION), text))
        val next = PrivateDigitsExperiment.stop(state)!!
        assertNull(next.production(ModelCategory.DIGITS))
        assertEquals(text, next.production(ModelCategory.TEXT))
        assertEquals(ModelStatus.TRIAL, next.models.first { it.id == PrivateDigitsExperiment.ID }.status)
    }

    @Test fun stopRestoresPreviousRegistryModel() {
        val previous = card("previous", ModelStatus.ARCHIVED)
        val state = RegistryState(listOf(card(status = ModelStatus.PRODUCTION), previous))
        assertEquals("previous", PrivateDigitsExperiment.stop(state)!!.production(ModelCategory.DIGITS)!!.id)
        assertNull(PrivateDigitsExperiment.stop(RegistryState(listOf(card("other", ModelStatus.PRODUCTION)))))
    }
}

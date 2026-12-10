package ir.atieh.formocr.pipeline.training

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Model cards, the registry file and the promotion rule.
 *
 * The product requirement behind these tests: a newly trained model must never
 * become the one the app uses unless it is measurably better on held-out data
 * and does not break another category — and there must always be a way back.
 */
class ModelRegistryTest {

    private fun card(
        id: String,
        cer: Double,
        testSamples: Int = 100,
        category: ModelCategory = ModelCategory.TEXT,
        metrics: Map<String, Double> = emptyMap(),
        status: ModelStatus = ModelStatus.TRIAL,
        trainedAt: Long = 1_000L,
        notes: String? = null
    ) = ModelCard(
        id = id,
        name = "مدل $id",
        category = category,
        version = "1.0.$id",
        trainedAt = trainedAt,
        sampleCount = 400,
        metrics = mapOf("cer" to cer, "test_samples" to testSamples.toDouble()) + metrics,
        file = "$id.onnx",
        charsetFile = "$id.charset.txt",
        status = status,
        notes = notes
    )

    @Test
    fun `a card survives a JSON round trip`() {
        val original = card(
            "m1", 0.12, metrics = mapOf("wer" to 0.2, "dates_exact" to 0.9),
            notes = "پروندهٔ ۱۴۰۵/۰۷"
        )
        val restored = ModelCard.fromJson(original.toJson())
        assertEquals(original, restored)
    }

    @Test
    fun `the registry file round trips and keeps every model`() {
        val state = RegistryState(listOf(card("a", 0.1), card("b", 0.2, category = ModelCategory.DIGITS)))
        val text = Json.write(state.toJson())
        val back = RegistryState.fromJson(text)
        assertEquals(2, back.models.size)
        assertEquals("a", back.models.first { it.category == ModelCategory.TEXT }.id)
    }

    @Test
    fun `a corrupt registry file yields an empty registry instead of a crash`() {
        assertEquals(0, RegistryState.fromJson("{not json").models.size)
        assertEquals(0, RegistryState.fromJson("").models.size)
    }

    @Test
    fun `a model with too little test data cannot be promoted`() {
        val decision = PromotionGate.decide(card("c", 0.05, testSamples = 5), null)
        assertFalse(decision.promote)
        assertTrue(decision.reasonsFa.any { it.contains("آزمون") })
    }

    @Test
    fun `the first model of a category may be promoted and says why`() {
        val outcome = RegistryOps.promote(RegistryState(listOf(card("first", 0.30))), "first")
        assertTrue(outcome is PromotionOutcome.Promoted)
        val state = (outcome as PromotionOutcome.Promoted).state
        assertEquals(ModelStatus.PRODUCTION, state.production(ModelCategory.TEXT)?.status)
    }

    @Test
    fun `a candidate that is not better is blocked with a reason`() {
        val base = card("base", 0.20, status = ModelStatus.PRODUCTION)
        val candidate = card("cand", 0.19, trainedAt = 2_000L)   // 5 % relative: below 2 %? no, 5% > 2%
        val worse = card("worse", 0.21, trainedAt = 3_000L)
        val state = RegistryState(listOf(base, candidate, worse))

        // 0.20 -> 0.19 is a 5 % relative gain: accepted.
        assertTrue(RegistryOps.promote(state, "cand") is PromotionOutcome.Promoted)

        val blocked = RegistryOps.promote(state, "worse")
        assertTrue(blocked is PromotionOutcome.Blocked)
        assertTrue((blocked as PromotionOutcome.Blocked).decision.reasonsFa.any { it.contains("CER") })
    }

    @Test
    fun `a text model that breaks date accuracy is blocked`() {
        val base = card("base", 0.20, status = ModelStatus.PRODUCTION, metrics = mapOf("dates_exact" to 0.90))
        val candidate = card("cand", 0.10, trainedAt = 2_000L, metrics = mapOf("dates_exact" to 0.70))
        val blocked = RegistryOps.promote(RegistryState(listOf(base, candidate)), "cand")
        assertTrue(blocked is PromotionOutcome.Blocked)
        assertTrue((blocked as PromotionOutcome.Blocked).decision.reasonsFa.any { it.contains("تاریخ") })
    }

    @Test
    fun `promotion retires the old model and rollback brings it back`() {
        val state = RegistryState(listOf(card("base", 0.20, status = ModelStatus.PRODUCTION, trainedAt = 1_000L)))
        val installed = RegistryOps.install(state, card("cand", 0.10, trainedAt = 2_000L))
        val promoted = (RegistryOps.promote(installed, "cand") as PromotionOutcome.Promoted).state
        assertEquals("cand", promoted.production(ModelCategory.TEXT)?.id)
        assertEquals(ModelStatus.ARCHIVED, promoted.history(ModelCategory.TEXT).first { it.id == "base" }.status)

        val back = RegistryOps.rollback(promoted, ModelCategory.TEXT)
        assertTrue(back is RollbackOutcome.RolledBack)
        assertEquals("base", (back as RollbackOutcome.RolledBack).state.production(ModelCategory.TEXT)?.id)
    }

    @Test
    fun `rollback with nothing archived says so instead of failing silently`() {
        val state = RegistryState(listOf(card("only", 0.2, status = ModelStatus.PRODUCTION)))
        val back = RegistryOps.rollback(state, ModelCategory.TEXT)
        assertTrue(back is RollbackOutcome.Nothing)
        assertTrue((back as RollbackOutcome.Nothing).messageFa.contains("قبلی"))
    }

    @Test
    fun `a production model cannot be discarded`() {
        val state = RegistryState(listOf(card("live", 0.2, status = ModelStatus.PRODUCTION)))
        assertNull(RegistryOps.discard(state, "live"))
        // A trial model can go; the one left behind proves only it was removed.
        val two = RegistryState(listOf(card("trial", 0.2), card("other", 0.3)))
        val afterDiscard = RegistryOps.discard(two, "trial")
        assertNull(RegistryOps.discard(two, "missing"))
        assertEquals(listOf("other"), afterDiscard!!.models.map { it.id })
    }

    @Test
    fun `the registry is written and read from a directory`() {
        val dir = java.nio.file.Files.createTempDirectory("registry").toFile()
        try {
            val state = RegistryState(listOf(card("a", 0.1, status = ModelStatus.PRODUCTION)))
            ModelStore.save(dir, state)
            val back = ModelStore.load(dir)
            assertEquals("a", back.production(ModelCategory.TEXT)?.id)
            // A missing index is an empty registry, not an exception: the app
            // ships with no user models at all.
            assertEquals(0, ModelStore.load(java.io.File(dir, "nope")).models.size)
        } finally {
            dir.deleteRecursively()
        }
    }

    // ------------------------------------------------- structural promotion

    private fun layoutCard(
        rows: Double,
        cols: Double,
        cells: Double = 0.3,
        tables: Double = 0.4,
        baseRows: Double = 0.58,
        baseCols: Double = 0.84,
        docs: Int = 20
    ) = card(
        id = "layout-${rows}-${cols}", cer = 1.0, testSamples = docs,
        category = ModelCategory.LAYOUT,
        metrics = mapOf(
            "layout_rows_f1" to rows,
            "layout_cols_f1" to cols,
            "layout_cells" to cells,
            "layout_tables" to tables,
            "baseline_layout_rows_f1" to baseRows,
            "baseline_layout_cols_f1" to baseCols,
            "baseline_layout_cells" to 0.29,
            "baseline_layout_tables" to 0.40,
            "test_documents" to docs.toDouble()
        )
    )

    @Test
    fun aLayoutModelIsJudgedOnBoundariesNotOnCer() {
        // A structural card carries no CER at all; the text gate would refuse it
        // for the wrong reason, so the layout gate must never look for one.
        val decision = PromotionGate.decide(layoutCard(0.60, 0.87), null)
        assertTrue(decision.reasonsFa.joinToString(" "), decision.promote)
        assertTrue(decision.notesFa.isNotEmpty())
    }

    @Test
    fun aLayoutModelThatDoesNotBeatTheGeometryIsRefused() {
        val decision = PromotionGate.decide(layoutCard(0.58, 0.84), null)
        assertFalse(decision.promote)
        assertTrue(decision.reasonsFa.joinToString(" ").contains("بهبود"))
    }

    @Test
    fun aLayoutModelThatLosesAColumnOrACellIsRefusedEvenIfRowsImprove() {
        val weakerCells = PromotionGate.decide(layoutCard(0.62, 0.88, cells = 0.20), null)
        assertFalse(weakerCells.promote)
        val weakerCols = PromotionGate.decide(layoutCard(0.70, 0.70), null)
        assertFalse(weakerCols.promote)
    }

    @Test
    fun aLayoutModelWithNoMeasuredBaselineCannotBePromoted() {
        val naked = card(
            id = "layout-nobase", cer = 1.0, category = ModelCategory.LAYOUT,
            metrics = mapOf(
                "layout_rows_f1" to 0.9, "layout_cols_f1" to 0.9,
                "layout_cells" to 0.9, "layout_tables" to 0.9, "test_documents" to 50.0
            )
        )
        val decision = PromotionGate.decide(naked, null)
        assertFalse(decision.promote)
        assertTrue(decision.reasonsFa.joinToString(" ").contains("مبنا"))
    }

    @Test
    fun aLayoutModelMeasuredOnTooFewDocumentsIsRefused() {
        val decision = PromotionGate.decide(layoutCard(0.70, 0.90, docs = 2), null)
        assertFalse(decision.promote)
        assertTrue(decision.reasonsFa.joinToString(" ").contains("آزمون"))
    }
}

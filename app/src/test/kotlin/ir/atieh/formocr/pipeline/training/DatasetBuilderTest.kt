package ir.atieh.formocr.pipeline.training

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Dataset building: what may be trained on, and what may never leave the
 * training side.
 *
 * The failure these tests exist for is the quiet one: a split that puts cells of
 * the same photograph on both sides and reports 95 % accuracy for a model that
 * memorised one pen.
 */
class DatasetBuilderTest {

    private var nextId = 1L

    private fun sample(
        text: String,
        category: SampleCategory = SampleCategory.TEXT,
        group: String = "doc-1",
        verified: Boolean = true,
        hash: String = "",
        image: String? = "samples/x.jpg"
    ) = TrainingSample(
        id = nextId++,
        text = text,
        category = category,
        groupId = group,
        imagePath = image,
        verified = verified,
        createdAt = 1_700_000_000_000L + nextId,
        contentHash = hash
    )

    @Test
    fun `unverified and imageless samples never reach a split`() {
        val rows = listOf(
            sample("فولاد"),
            sample("اصفهان", verified = false),
            sample("بهارستان", image = null)
        )
        val r = DatasetBuilder.build(rows)
        assertEquals(1, r.usable.size)
        assertEquals(2, r.rejected.size)
        assertTrue(r.rejected.any { it.reason == "تأییدنشده" })
        assertTrue(r.rejected.any { it.reason.contains("تصویر") })
    }

    @Test
    fun `the same crop imported twice is a duplicate, not extra data`() {
        val rows = listOf(
            sample("فولاد", hash = "abc"),
            sample("فولاد", hash = "abc"),
            sample("اصفهان", hash = "def")
        )
        val r = DatasetBuilder.build(rows)
        assertEquals(2, r.usable.size)
        assertEquals(1, r.duplicates.size)
        assertEquals(1L, r.duplicates.first().keptId)
    }

    @Test
    fun `the same transcript from the same page is a duplicate`() {
        val rows = listOf(
            sample("اصفهان"),
            sample("اصفهان"),
            sample("اصفهان", group = "doc-2")
        )
        val r = DatasetBuilder.build(rows)
        // Same page + same text = one example; the other page may legitimately
        // contain the same word, so it is kept.
        assertEquals(2, r.usable.size)
        assertEquals(1, r.duplicates.size)
    }

    @Test
    fun `invalid transcripts are rejected with a Persian reason`() {
        val rows = listOf(
            sample("۱۴۰۵/۱۳/۰۱", category = SampleCategory.DATE),
            sample("۱۲ab", category = SampleCategory.DIGITS),
            sample("سالم", category = SampleCategory.TEXT)
        )
        val r = DatasetBuilder.build(rows)
        assertEquals(1, r.usable.size)
        assertEquals(2, r.rejected.size)
        assertTrue(r.rejected.all { !it.reason.isBlank() })
    }

    @Test
    fun `no document contributes to more than one split`() {
        val rows = ArrayList<TrainingSample>()
        for (doc in 1..10) {
            for (i in 1..4) rows += sample("کلمه$doc-$i", group = "doc-$doc", hash = "h$doc-$i")
        }
        val r = DatasetBuilder.build(rows)
        val sides = HashMap<String, MutableSet<SplitName>>()
        for (s in r.usable) sides.getOrPut(s.sample.groupId) { HashSet() }.add(s.split)
        assertEquals(10, sides.size)
        for ((group, where) in sides) {
            assertEquals("گروه $group در بیش از یک بخش است: $where", 1, where.size)
        }
        assertTrue(r.count(SplitName.TEST) > 0)
        assertTrue(r.count(SplitName.VALIDATION) > 0)
        assertTrue(r.count(SplitName.TRAIN) > 0)
    }

    @Test
    fun `the split is deterministic for the same seed`() {
        val rows = (1..12).map { sample("کلمه$it", group = "doc-$it", hash = "h$it") }
        val a = DatasetBuilder.build(rows)
        val b = DatasetBuilder.build(rows.map { it.copy() })
        assertEquals(a.usable.map { it.sample.id to it.split }, b.usable.map { it.sample.id to it.split })
    }

    @Test
    fun `one document cannot produce a test split, and says so`() {
        val rows = (1..5).map { sample("کلمه$it", group = "doc-1", hash = "h$it") }
        val r = DatasetBuilder.build(rows)
        assertEquals(0, r.count(SplitName.TEST))
        assertEquals(0, r.count(SplitName.VALIDATION))
        assertTrue(r.warnings.any { it.contains("سه برگه") })
    }

    @Test
    fun `a small category is reported but no longer blocks anything`() {
        val rows = (1..60).map {
            sample("واژهٔ$it", category = SampleCategory.TEXT, group = "doc-${it % 6}", hash = "t$it")
        } + (1..10).map {
            sample("۱۴۰۵/۰۷/۱۴", category = SampleCategory.DATE, group = "d$it", hash = "d$it")
        }
        val r = DatasetBuilder.build(rows)
        val text = r.readiness.first { it.category == SampleCategory.TEXT }
        val date = r.readiness.first { it.category == SampleCategory.DATE }
        assertTrue(text.ok)
        assertFalse(date.ok)
        // The 50-sample floor used to refuse the run outright.  It is now a
        // recommendation: the run is allowed and the warning carries the counts.
        assertTrue(r.ready)
        assertTrue(r.small)
        assertTrue(r.warnings.any { it.contains("کم است") })
        assertTrue(DatasetBuilder.describe(r).contains("گروه"))
    }

    @Test
    fun `canonical transcripts are what the trainer receives`() {
        val rows = listOf(
            sample("علي كارتكس", group = "doc-1"),
            sample("  فولاد   و بالعکس ", group = "doc-2")
        )
        val r = DatasetBuilder.build(rows)
        val texts = r.usable.map { it.canonical }.toSet()
        assertTrue("علی کارتکس" in texts)
        assertTrue("فولاد و بالعکس" in texts)
    }
}

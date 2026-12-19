package ir.atieh.formocr.eval

/**
 * Hand-verified ground truth for the four reference forms that ship with this
 * repository (samples/).
 *
 * HOW THIS WAS PRODUCED
 * ---------------------
 * Every value below was read by eye from the full-resolution scan, then
 * cross-checked against the arithmetic the form itself prints:
 *
 *   - form D prints a totals row: kilometre 4900 and hours 140;
 *   - the per-row sums of this file reproduce both exactly;
 *   - form A prints no totals row, so its sums are derived, and are labelled
 *     as such;
 *   - the two scans C and D are the same document photographed twice, which is
 *     why their rows are identical. They must never be treated as independent
 *     test data for one another.
 *
 * CORRECTIONS MADE WHILE VERIFYING
 * -------------------------------
 * Two systematic errors were found in the first transcription and are fixed
 * here:
 *
 *   1. The hours column (sa'at-e dar ekhtiyar) was transcribed into the highway
 *      column for several rows. The printed sheet has a small pre-printed mark
 *      to the right of every numeric cell; in the hours column the clerk writes
 *      the value to the LEFT of that mark, while in the kilometre column the
 *      mark is the units zero of a round number. Reading the column boundaries
 *      correctly is what makes the counts come out.
 *   2. Form A's hours column held many more 10 entries than first recorded. The
 *      verified count is 20 rows of 10 and no 15, summing to 200; the highway
 *      column has 7 rows of 15,000,000.
 *
 * Fields left null are genuinely blank on the paper. Nothing here is inferred
 * from an OCR result; that would defeat the purpose of an evaluation set.
 */
object GroundTruth {

    data class Row(
        val rownum: Int,
        val serial: Long? = null,
        val toll: Long? = null,
        val food: Long? = null,
        val hotel: Long? = null,
        val highway: Long? = null,
        val hours: Long? = null,
        val km: Long? = null,
        val dest: String? = null,
        val origin: String? = null,
        val date: String? = null
    )

    data class Form(
        val id: String,
        val fileName: String,
        val rows: List<Row>,
        val totalsKm: Long? = null,
        val totalsHours: Long? = null,
        val totalsHighway: Long? = null,
        val note: String? = null
    )

    private fun row(
        rownum: Int,
        serial: Long? = null, toll: Long? = null, food: Long? = null,
        hotel: Long? = null, highway: Long? = null, hours: Long? = null,
        km: Long? = null, dest: String? = null, origin: String? = null,
        date: String? = null
    ) = Row(rownum, serial, toll, food, hotel, highway, hours, km, dest, origin, date)

    // -------------------------------------------------------------- form A
    val A = Form(
        id = "A",
        fileName = "SnapScanner 13-11-2026 18_51_5.jpg",
        rows = listOf(
            row(serial = 439, km = 80, dest = "فولاد", origin = "اصفهان", date = "1405/07/01", rownum = 1),
            row(serial = 1636, highway = 15000000, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/07/01", rownum = 2),
            row(serial = 440, highway = 15000000, km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/07/04", rownum = 3),
            row(serial = 1637, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/07/04", rownum = 4),
            row(serial = 436, km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/07/05", rownum = 5),
            row(serial = 438, highway = 15000000, km = 80, dest = "فولاد", origin = "اصفهان", date = "1405/07/05", rownum = 6),
            row(serial = 1638, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/07/05", rownum = 7),
            row(serial = 1639, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/07/06", rownum = 8),
            row(serial = 437, km = 60, dest = "بهارستان", origin = "فولاد", date = "1405/07/07", rownum = 9),
            row(serial = 1640, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/07/07", rownum = 10),
            row(serial = 1641, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/07/08", rownum = 11),
            row(serial = 1642, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/07/12", rownum = 12),
            row(serial = 2253, km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/07/12", rownum = 13),
            row(serial = 2254, km = 80, dest = "فولاد", origin = "اصفهان", date = "1405/07/12", rownum = 14),
            row(serial = 1643, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/07/13", rownum = 15),
            row(serial = 2252, highway = 15000000, km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/07/13", rownum = 16),
            row(serial = 1644, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/07/14", rownum = 17),
            row(serial = 2251, km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/07/14", rownum = 18),
            row(serial = 1645, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/07/15", rownum = 19),
            row(serial = 2660, km = 100, dest = "گل فردوس", origin = "فولاد", date = "1405/07/18", rownum = 20),
            row(serial = 3519, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/07/18", rownum = 21),
            row(serial = 2659, km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/07/19", rownum = 22),
            row(serial = 2520, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/07/19", rownum = 23),
            row(serial = 2658, km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/07/20", rownum = 24),
            row(serial = 3521, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/07/20", rownum = 25),
            row(serial = 2657, highway = 15000000, km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/07/21", rownum = 26),
            row(serial = 3522, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/07/21", rownum = 27),
            row(serial = 3523, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/07/22", rownum = 28),
            row(serial = 3524, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/07/25", rownum = 29),
            row(serial = 4764, highway = 15000000, km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/07/25", rownum = 30),
            row(serial = 3525, hours = 10, km = 80, dest = "فولاد", origin = "اصفهان", date = "1405/07/26", rownum = 31),
            row(serial = 3526, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/07/27", rownum = 32),
            row(serial = 3848, km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/07/27", rownum = 33),
            row(serial = 3856, km = 60, dest = "بهارستان", origin = "فولاد", date = "1405/07/27", rownum = 34),
            row(serial = 3527, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/07/28", rownum = 35),
            row(serial = 3855, km = 60, dest = "بهارستان", origin = "فولاد", date = "1405/07/28", rownum = 36),
            row(serial = 4749, highway = 15000000, hours = 10, km = 80, dest = "فولاد", origin = "اصفهان", date = "1405/07/28", rownum = 37),
            row(serial = 4750, km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/07/28", rownum = 38),
        ),
        totalsKm = 4440, totalsHours = 200, totalsHighway = 105000000,
        note = "no printed totals row; sums are derived from the rows",
    )

    // -------------------------------------------------------------- form C
    val C = Form(
        id = "C",
        fileName = "۲۰۲۶۱۱۱۲_۲۳۳۵۴۷.jpg",
        rows = listOf(
            row(km = 140, dest = "فولاد و بالعکس", origin = "بهارستان", date = "1405/05/02", rownum = 1),
            row(km = 1120, dest = "کارتکس نیمه اول", origin = "کارتکس نیمه اول", date = "1405/05/11", rownum = 2),
            row(km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/05/05", rownum = 3),
            row(km = 80, dest = "فولاد", origin = "اصفهان", date = "1405/05/05", rownum = 4),
            row(km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/05/05", rownum = 5),
            row(km = 80, dest = "فولاد", origin = "اصفهان", date = "1405/05/10", rownum = 6),
            row(km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/05/10", rownum = 7),
            row(km = 80, dest = "فولاد", origin = "اصفهان", date = "1405/05/11", rownum = 8),
            row(km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/05/11", rownum = 9),
            row(hours = 15, km = 240, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/05/12", rownum = 10),
            row(hours = 10, km = 120, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/05/13", rownum = 11),
            row(hours = 15, km = 240, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/05/14", rownum = 12),
            row(km = 80, dest = "فولاد", origin = "اصفهان", date = "1405/05/17", rownum = 13),
            row(hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/05/17", rownum = 14),
            row(km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/05/18", rownum = 15),
            row(km = 80, dest = "فولاد", origin = "اصفهان", date = "1405/05/18", rownum = 16),
            row(hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/05/18", rownum = 17),
            row(hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/05/19", rownum = 18),
            row(km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/05/20", rownum = 19),
            row(km = 80, dest = "فولاد", origin = "اصفهان", date = "1405/05/20", rownum = 20),
            row(km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/05/20", rownum = 21),
            row(hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/05/20", rownum = 22),
            row(hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/05/24", rownum = 23),
            row(km = 80, dest = "فولاد", origin = "اصفهان", date = "1405/05/25", rownum = 24),
            row(hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/05/25", rownum = 25),
            row(km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/05/26", rownum = 26),
            row(hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/05/26", rownum = 27),
            row(km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/05/27", rownum = 28),
            row(km = 80, dest = "فولاد", origin = "اصفهان", date = "1405/05/27", rownum = 29),
            row(hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/05/27", rownum = 30),
            row(hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/05/28", rownum = 31),
            row(km = 80, dest = "فولاد", origin = "اصفهان", date = "1405/05/31", rownum = 32),
            row(hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/05/31", rownum = 33),
        ),
        totalsKm = 4900, totalsHours = 140,
        note = "cropped on both sides: no serial, no rownum, no footer",
    )

    // -------------------------------------------------------------- form D
    val D = Form(
        id = "D",
        fileName = "CamScanner ۲۰۲۶-۱۱-۱۲ ۲۳.۳۰.jpg",
        rows = listOf(
            row(serial = 684, km = 140, dest = "فولاد و بالعکس", origin = "بهارستان", date = "1405/05/02", rownum = 1),
            row(serial = 1241, km = 1120, dest = "کارتکس نیمه اول", origin = "کارتکس نیمه اول", date = "1405/05/11", rownum = 2),
            row(serial = 682, km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/05/05", rownum = 3),
            row(serial = 683, km = 80, dest = "فولاد", origin = "اصفهان", date = "1405/05/05", rownum = 4),
            row(serial = 2782, km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/05/05", rownum = 5),
            row(serial = 1641, km = 80, dest = "فولاد", origin = "اصفهان", date = "1405/05/10", rownum = 6),
            row(serial = 1644, km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/05/10", rownum = 7),
            row(serial = 1642, km = 80, dest = "فولاد", origin = "اصفهان", date = "1405/05/11", rownum = 8),
            row(serial = 1643, km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/05/11", rownum = 9),
            row(serial = 1640, hours = 15, km = 240, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/05/12", rownum = 10),
            row(serial = 1638, hours = 10, km = 120, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/05/13", rownum = 11),
            row(serial = 1639, hours = 15, km = 240, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/05/14", rownum = 12),
            row(serial = 2551, km = 80, dest = "فولاد", origin = "اصفهان", date = "1405/05/17", rownum = 13),
            row(serial = 4141, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/05/17", rownum = 14),
            row(serial = 2472, km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/05/18", rownum = 15),
            row(serial = 2552, km = 80, dest = "فولاد", origin = "اصفهان", date = "1405/05/18", rownum = 16),
            row(serial = 4142, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/05/18", rownum = 17),
            row(serial = 4143, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/05/19", rownum = 18),
            row(serial = 2521, km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/05/20", rownum = 19),
            row(serial = 2534, km = 80, dest = "فولاد", origin = "اصفهان", date = "1405/05/20", rownum = 20),
            row(serial = 2783, km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/05/20", rownum = 21),
            row(serial = 4144, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/05/20", rownum = 22),
            row(serial = 4145, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/05/24", rownum = 23),
            row(serial = 2473, km = 80, dest = "فولاد", origin = "اصفهان", date = "1405/05/25", rownum = 24),
            row(serial = 4146, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/05/25", rownum = 25),
            row(serial = 3926, km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/05/26", rownum = 26),
            row(serial = 4147, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/05/26", rownum = 27),
            row(serial = 3880, km = 80, dest = "اصفهان", origin = "فولاد", date = "1405/05/27", rownum = 28),
            row(serial = 3925, km = 80, dest = "فولاد", origin = "اصفهان", date = "1405/05/27", rownum = 29),
            row(serial = 4148, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/05/27", rownum = 30),
            row(serial = 4149, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/05/28", rownum = 31),
            row(serial = 3924, km = 80, dest = "فولاد", origin = "اصفهان", date = "1405/05/31", rownum = 32),
            row(serial = 4150, hours = 10, km = 160, dest = "فولاد و بالعکس", origin = "اصفهان", date = "1405/05/31", rownum = 33),
        ),
        totalsKm = 4900, totalsHours = 140,
        note = "same document as C, different scan",
    )

    val ALL = listOf(A, C, D)
}

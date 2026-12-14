package ir.atieh.formocr.pipeline

/** Native-free preparation/parser for the independent whole-cell CRNN fallback. */
internal object WholeCellDate {
    fun prepare(cell: Gray): Gray {
        val binary = GaussianAdaptiveThreshold.apply(cell)
        if (cell.h >= 40) return binary
        // Nearest neighbour preserves the exact B&W input while doubling both axes.
        val out = Gray.of(binary.w * 2, binary.h * 2)
        for (y in 0 until out.h) for (x in 0 until out.w) out[x, y] = binary[x / 2, y / 2]
        return out
    }
    fun canonical(raw: String): String? {
        val ascii = PersianText.toAsciiDigits(raw.trim())
        // Do not delete '?' and silently join partial results into a fabricated date.
        if (ascii.any { !it.isDigit() && it !in "/.- " }) return null
        val digits = ascii.filter { it in '0'..'9' }
        if (digits.length != 8) return null
        val value = digits.substring(0, 4) + "/" + digits.substring(4, 6) + "/" + digits.substring(6)
        return PersianText.parseJalaliDate(value)
    }
}

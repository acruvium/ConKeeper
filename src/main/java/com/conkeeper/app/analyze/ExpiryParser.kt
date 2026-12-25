package com.conkeeper.app.analyze

import java.time.LocalDate
import java.time.DateTimeException
import java.time.temporal.ChronoUnit

/**
 * OCR 결과 텍스트에서 유효기간 날짜를 뽑아낸다.
 * `2027.03.15`, `2027-03-15`, `27.03.15`, `27년 3월 15일`, `3월 15일까지` 형태를 지원한다.
 */
object ExpiryParser {

    private val expiryKeywords = listOf("유효기간", "사용기한", "사용기간", "교환기한", "만료", "까지")

    private val fullDateRegex = Regex("""(20\d{2})\s*[.\-/]\s*(\d{1,2})\s*[.\-/]\s*(\d{1,2})""")
    /** 두 자리 연도 점 표기. 예: "~26.12.31". 앞뒤가 숫자이면(2026.12.31의 일부 등) 제외한다. */
    private val shortDateRegex = Regex("""(?<!\d)(\d{2})\s*\.\s*(\d{1,2})\s*\.\s*(\d{1,2})(?!\d)""")
    private val koreanDateRegex = Regex("""(\d{2})\s*년\s*(\d{1,2})\s*월\s*(\d{1,2})\s*일""")
    private val monthDayRegex = Regex("""(\d{1,2})\s*월\s*(\d{1,2})\s*일""")

    /**
     * 텍스트에서 유효기간 날짜를 추출한다. 못 찾으면 null.
     * @return epoch day
     */
    fun parse(text: String, today: LocalDate = LocalDate.now()): Long? {
        val candidates = mutableListOf<LocalDate>()

        // 1) "유효기간" 등 키워드가 있는 줄과 그 다음 줄에서 우선 추출
        val lines = text.lines()
        for ((index, line) in lines.withIndex()) {
            if (expiryKeywords.any { line.contains(it) }) {
                candidates += extractDates(line, today)
                if (index + 1 < lines.size) {
                    candidates += extractDates(lines[index + 1], today)
                }
            }
        }

        // 2) 키워드와 무관하게 전체 텍스트에서도 추출
        extractDates(text, today).firstOrNull()?.let { candidates += it }

        if (candidates.isEmpty()) return null

        // 오늘 기준 미래 날짜를 우선하고, 없으면 가장 최근 과거 날짜를 쓴다.
        val future = candidates.filter { !it.isBefore(today) }
        val chosen = future.maxOrNull() ?: candidates.maxOrNull() ?: return null
        return chosen.toEpochDay()
    }

    /**
     * 글에 나오는 날짜를 모두 뽑는다. "2026.01.01 ~ 2026.12.31"처럼 기간으로 적힌 줄에서
     * 앞 날짜(시작일)만 읽으면 아직 쓸 수 있는 쿠폰이 만료로 등록된다.
     */
    private fun extractDates(text: String, today: LocalDate): List<LocalDate> {
        for ((regex, century) in listOf(fullDateRegex to 0, shortDateRegex to 2000, koreanDateRegex to 2000)) {
            val dates = regex.findAll(text).mapNotNull { m ->
                val (y, mo, d) = m.destructured
                toLocalDate(century + y.toInt(), mo.toInt(), d.toInt())
            }.toList()
            if (dates.isNotEmpty()) return dates
        }
        return listOfNotNull(extractMonthDay(text, today))
    }

    private fun extractMonthDay(line: String, today: LocalDate): LocalDate? {
        monthDayRegex.find(line)?.let { m ->
            val (mo, d) = m.destructured
            val month = mo.toInt()
            val day = d.toInt()
            if (month in 1..12 && day in 1..31) {
                // 연도 없는 형태: 이미 지난 날짜면 내년으로 간주한다.
                val thisYear = runCatching { LocalDate.of(today.year, month, day) }.getOrNull()
                if (thisYear != null && thisYear.isBefore(today)) {
                    return runCatching { LocalDate.of(today.year + 1, month, day) }.getOrNull()
                }
                return thisYear
            }
        }
        return null
    }

    private fun toLocalDate(year: Int, month: Int, day: Int): LocalDate? {
        if (year < 2000 || year > 2100 || month !in 1..12 || day !in 1..31) return null
        return try {
            LocalDate.of(year, month, day)
        } catch (e: DateTimeException) {
            // 2월 30일처럼 달력에 없는 날짜
            null
        }
    }
}
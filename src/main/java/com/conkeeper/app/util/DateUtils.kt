package com.conkeeper.app.util

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** 날짜 관련 공용 유틸. DB에는 epoch day(정수)로 저장한다. */
object DateUtils {

    private val displayFormatter = DateTimeFormatter.ofPattern("yyyy.MM.dd")
    private val timeFormatter = DateTimeFormatter.ofPattern("M월 d일 HH:mm")
    private val zone: ZoneId get() = ZoneId.systemDefault()

    fun todayEpochDay(): Long = LocalDate.now(zone).toEpochDay()

    fun formatEpochDay(epochDay: Long): String =
        LocalDate.ofEpochDay(epochDay).format(displayFormatter)

    /** 오늘부터 epochDay까지 남은 일수. 음수와 0 포함. */
    fun daysUntil(epochDay: Long): Long =
        ChronoUnit.DAYS.between(LocalDate.now(zone), LocalDate.ofEpochDay(epochDay))

    /** D-3 / D-Day / D+2 형태. */
    fun formatDDay(epochDay: Long): String {
        val days = daysUntil(epochDay)
        return when {
            days < 0 -> "D+${-days}"
            days == 0L -> "D-Day"
            else -> "D-$days"
        }
    }

    fun formatTimestamp(millis: Long): String =
        Instant.ofEpochMilli(millis).atZone(zone).format(timeFormatter)

    fun formatShortDateTime(millis: Long): String {
        val zdt = Instant.ofEpochMilli(millis).atZone(zone)
        return if (zdt.toLocalDate() == LocalDate.now(zone)) {
            "오늘 ${zdt.format(DateTimeFormatter.ofPattern("HH:mm"))}"
        } else if (zdt.toLocalDate() == LocalDate.now(zone).minusDays(1)) {
            "어제 ${zdt.format(DateTimeFormatter.ofPattern("HH:mm"))}"
        } else {
            zdt.format(DateTimeFormatter.ofPattern("M.d HH:mm"))
        }
    }

    fun nowMillis(): Long = System.currentTimeMillis()
}
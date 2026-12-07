package com.wamemory.app.util

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Thread-safe cached date/time formatters so Compose lists and cards never
 * allocate [SimpleDateFormat] instances during composition or scrolling.
 */
object DateFormatters {

    private val timeFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("h:mm a", Locale.getDefault())
    }

    private val fullDateTimeFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("dd MMM yyyy, h:mm a", Locale.getDefault())
    }

    private val shortDateTimeFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("d MMM, h:mm a", Locale.getDefault())
    }

    private val timeAndShortDateFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("h:mm a · dd MMM", Locale.getDefault())
    }

    private val dayHeaderFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("EEE, d MMM", Locale.getDefault())
    }

    private val dayKeyFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("yyyyMMdd", Locale.US)
    }

    fun formatTime(millis: Long): String {
        if (millis <= 0L) return ""
        return timeFormat.get()!!.format(Date(millis))
    }

    fun formatTime12h(millis: Long): String = formatTime(millis)

    fun isSameCalendarDay(first: Long, second: Long): Boolean {
        if (first <= 0L || second <= 0L) return false
        return formatDayKey(first) == formatDayKey(second)
    }

    fun formatFullDateTime(millis: Long): String {
        if (millis <= 0L) return "Unknown"
        return fullDateTimeFormat.get()!!.format(Date(millis))
    }

    fun formatShortDateTime(millis: Long): String {
        if (millis <= 0L) return "Unknown"
        return shortDateTimeFormat.get()!!.format(Date(millis))
    }

    fun formatTimeAndShortDate(millis: Long): String {
        if (millis <= 0L) return "Unknown"
        return timeAndShortDateFormat.get()!!.format(Date(millis))
    }

    fun formatDayHeader(millis: Long): String {
        if (millis <= 0L) return ""
        return dayHeaderFormat.get()!!.format(Date(millis))
    }

    fun formatDayKey(millis: Long): String {
        if (millis <= 0L) return ""
        return dayKeyFormat.get()!!.format(Date(millis))
    }

    fun relativeSectionLabel(millis: Long, nowMillis: Long = System.currentTimeMillis()): String {
        if (millis <= 0L) return "Earlier"
        val now = Calendar.getInstance().apply { timeInMillis = nowMillis }
        val item = Calendar.getInstance().apply { timeInMillis = millis }
        if (now.get(Calendar.YEAR) != item.get(Calendar.YEAR)) return "Earlier"
        return when (now.get(Calendar.DAY_OF_YEAR) - item.get(Calendar.DAY_OF_YEAR)) {
            0 -> "Today"
            1 -> "Yesterday"
            else -> "Earlier"
        }
    }
}

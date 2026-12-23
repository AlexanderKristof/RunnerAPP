package hu.runnerapp.data

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME
import android.provider.CalendarContract.EXTRA_EVENT_END_TIME
import android.provider.CalendarContract.Calendars as Cal
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Bejegyzés a telefon naptárába; ha van Google-fiók, annak a naptárába. Meglévő bejegyzéshez nem nyúl. */
object Calendars {
    val PERMS = arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
    fun allowed(ctx: Context) = PERMS.all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun rule(a: Alarm) = if (a.once) null else "FREQ=WEEKLY;BYDAY=" + a.days.joinToString(",") { listOf("MO", "TU", "WE", "TH", "FR", "SA", "SU")[it - 1] }
    private fun start(a: Alarm): Long {
        val d = if (a.once) LocalDate.parse(a.date) else (0L..6L).map { LocalDate.now().plusDays(it) }.first { it.dayOfWeek.value in a.days }
        return d.atTime(LocalTime.MIN.plusMinutes(a.at.toLong())).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }

    /** A naptár neve, ahová bekerült; null, ha nincs írható naptár. */
    fun add(ctx: Context, a: Alarm): String? {
        val cols = arrayOf(Cal._ID, Cal.CALENDAR_DISPLAY_NAME, Cal.ACCOUNT_TYPE, Cal.IS_PRIMARY)
        val best = ctx.contentResolver.query(Cal.CONTENT_URI, cols, "${Cal.CALENDAR_ACCESS_LEVEL}>=${Cal.CAL_ACCESS_CONTRIBUTOR}", null, null)?.use { c ->
            buildList { while (c.moveToNext()) add(Triple(c.getLong(0), c.getString(1).orEmpty(), (if (c.getString(2) == "com.google") 2 else 0) + (if (c.getInt(3) == 1) 1 else 0))) }
        }?.maxByOrNull { it.third } ?: return null
        val v = ContentValues().apply {
            put(Events.CALENDAR_ID, best.first); put(Events.TITLE, a.text); put(Events.DTSTART, start(a)); put(Events.EVENT_TIMEZONE, ZoneId.systemDefault().id)
            rule(a)?.let { put(Events.RRULE, it); put(Events.DURATION, "PT30M") } ?: put(Events.DTEND, start(a) + 30 * 60_000)
        }
        return ctx.contentResolver.insert(Events.CONTENT_URI, v)?.let { ContentUris.parseId(it); best.second.ifEmpty { "naptár" } }
    }

    /** Engedély nélkül: a naptár app nyílik meg kitöltve, ott kell elmenteni. */
    fun open(a: Alarm) = Intent(Intent.ACTION_INSERT, Events.CONTENT_URI).putExtra(Events.TITLE, a.text).putExtra(EXTRA_EVENT_BEGIN_TIME, start(a)).putExtra(EXTRA_EVENT_END_TIME, start(a) + 30 * 60_000).apply { rule(a)?.let { putExtra(Events.RRULE, it) } }
}

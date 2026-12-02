package dev.lily.app.device

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import dev.lily.device.CalendarEvent
import dev.lily.device.CalendarSource
import dev.lily.device.DaySchedule
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 系统日历。
 *
 * 走的是 Android 自带的 CalendarContract——不需要第三方 SDK，
 * 也不需要用户装什么。授权一次，角色就能知道你的日程。
 *
 * 只**读**：写入日程用日历应用的 intent 更好（用户看得见在改什么），
 * 这里不做写入，免得角色在背后悄悄改你的日历。
 */
class SystemCalendarSource(private val context: Context) : CalendarSource {

    override suspend fun available(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED

    override suspend fun read(date: LocalDate): DaySchedule {
        if (!available()) return DaySchedule(date.toString())
        val zone = ZoneId.systemDefault()
        val start = date.atStartOfDay(zone).toInstant()
        val end = date.plusDays(1).atStartOfDay(zone).toInstant()
        val now = Instant.now()

        // 查 **Events** 表而不是 Instances：
        // Instances 的 BEGIN/END 是「该时区下的本地毫秒」，不是 UTC epoch，
        // 拿 UTC 去比永远匹配不上。Events 用的才是 UTC epoch。
        // 重复事件在这一层还是一条，按「最近一次落在今天」来算。
        val projection = arrayOf(
            CalendarContract.Events._ID,
            CalendarContract.Events.TITLE,
            CalendarContract.Events.EVENT_LOCATION,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.DTEND,
            CalendarContract.Events.ALL_DAY,
            CalendarContract.Events.RRULE,
            CalendarContract.Events.DURATION,
        )
        val uri = CalendarContract.Events.CONTENT_URI

        val events = mutableListOf<CalendarEvent>()
        try {
            context.contentResolver.query(
                uri,
                projection,
                "${CalendarContract.Events.DTSTART} < ? AND " +
                    "(${CalendarContract.Events.DTEND} > ? OR ${CalendarContract.Events.DTEND} IS NULL)",
                arrayOf(end.toEpochMilli().toString(), start.toEpochMilli().toString()),
                "${CalendarContract.Events.DTSTART} ASC",
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(CalendarContract.Events._ID)
                val titleCol = cursor.getColumnIndexOrThrow(CalendarContract.Events.TITLE)
                val locCol = cursor.getColumnIndexOrThrow(CalendarContract.Events.EVENT_LOCATION)
                val beginCol = cursor.getColumnIndexOrThrow(CalendarContract.Events.DTSTART)
                val endCol = cursor.getColumnIndexOrThrow(CalendarContract.Events.DTEND)
                val allDayCol = cursor.getColumnIndexOrThrow(CalendarContract.Events.ALL_DAY)
                val rruleCol = cursor.getColumnIndexOrThrow(CalendarContract.Events.RRULE)
                val durationCol = cursor.getColumnIndexOrThrow(CalendarContract.Events.DURATION)
                while (cursor.moveToNext()) {
                    val begin = Instant.ofEpochMilli(cursor.getLong(beginCol))
                    val rrule = cursor.getString(rruleCol)
                    val durationMs = cursor.getLong(durationCol)
                    // 重复事件只显示起始的那一次（今天这次或最近一次）——
                    // 把整条重复规则展开不是这里该做的事。
                    if (rrule != null && begin < start) continue
                    val finish = if (cursor.isNull(endCol)) {
                        Instant.ofEpochMilli(cursor.getLong(beginCol) + durationMs)
                    } else {
                        Instant.ofEpochMilli(cursor.getLong(endCol))
                    }
                    events += CalendarEvent(
                        id = cursor.getLong(idCol).toString(),
                        title = cursor.getString(titleCol).orEmpty(),
                        location = cursor.getString(locCol).orEmpty(),
                        start = begin,
                        end = finish,
                        allDay = cursor.getInt(allDayCol) == 1,
                    )
                }
            }
        } catch (_: SecurityException) {
            // 权限被撤销：当作没有日程，不报错。
            return DaySchedule(date.toString())
        } catch (_: Exception) {
            return DaySchedule(date.toString())
        }
        return DaySchedule(date.toString(), events, now)
    }
}

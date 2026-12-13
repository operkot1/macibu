package lv.macibu.telemetry.server

import lv.macibu.telemetry.core.sync.CarDto
import lv.macibu.telemetry.core.sync.LessonDto
import lv.macibu.telemetry.core.sync.UserDto

/** A row together with its server-assigned change number (monotonic across all tables). */
data class Rev<T>(val rev: Long, val value: T)

data class ChangePage(val lessons: List<LessonDto>, val users: List<UserDto>, val cars: List<CarDto>, val cursor: Long, val hasMore: Boolean)

/**
 * Builds one pull page from per-table reads (each ordered by rev, at most [limit] rows, all from the same snapshot).
 *
 * The cursor is a server change number, not a timestamp: device clocks are not trusted for sync. When any table hit
 * the limit, the page is cut at the smallest "last rev" among the full tables, so no row below the next cursor is
 * skipped; rows above the cut are delivered again on the next page.
 */
fun mergeChangePage(cursor: Long, limit: Int, lessons: List<Rev<LessonDto>>, users: List<Rev<UserDto>>, cars: List<Rev<CarDto>>): ChangePage {
    val full = listOf(lessons, users, cars).filter { it.size >= limit }
    val cut = if (full.isEmpty()) Long.MAX_VALUE else full.minOf { it.last().rev }
    fun <T> List<Rev<T>>.upTo() = filter { it.rev <= cut }
    val l = lessons.upTo(); val u = users.upTo(); val c = cars.upTo()
    val maxSeen = (l.map { it.rev } + u.map { it.rev } + c.map { it.rev }).maxOrNull()
    val next = if (full.isEmpty()) maxOf(cursor, maxSeen ?: cursor) else cut
    return ChangePage(l.map { it.value }, u.map { it.value }, c.map { it.value }, next, hasMore = full.isNotEmpty())
}

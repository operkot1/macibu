package lv.macibu.telemetry.core

import lv.macibu.telemetry.core.auth.AccessPolicy
import lv.macibu.telemetry.core.auth.PasswordHasher
import lv.macibu.telemetry.core.auth.Permission
import lv.macibu.telemetry.core.auth.Role
import lv.macibu.telemetry.core.model.ScoreCategory
import lv.macibu.telemetry.core.progress.LessonSummary
import lv.macibu.telemetry.core.progress.Period
import lv.macibu.telemetry.core.progress.ProgressAnalyzer
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AuthAndProgressTest {
    @Test
    fun passwordHashing() {
        val h = PasswordHasher.hash("secret123".toCharArray(), iterations = 1_000)
        assertTrue(PasswordHasher.verify("secret123".toCharArray(), h))
        assertFalse(PasswordHasher.verify("secret124".toCharArray(), h))
        assertTrue(h != PasswordHasher.hash("secret123".toCharArray(), iterations = 1_000), "salted")
        assertNotNull(PasswordHasher.policyError("short1"))
    }

    @Test
    fun accessPolicy() {
        assertTrue(AccessPolicy.has(Role.ADMIN, Permission.MANAGE_USERS))
        assertFalse(AccessPolicy.has(Role.INSTRUCTOR, Permission.MANAGE_USERS))
        assertFalse(AccessPolicy.has(Role.STUDENT, Permission.CONDUCT_LESSON))
        assertTrue(AccessPolicy.canViewLesson(Role.STUDENT, "s1", "s1", "i1", emptySet()))
        assertFalse(AccessPolicy.canViewLesson(Role.STUDENT, "s2", "s1", "i1", emptySet()))
        assertTrue(AccessPolicy.canViewLesson(Role.INSTRUCTOR, "i2", "s1", "i1", setOf("s1")))
        assertFalse(AccessPolicy.canViewLesson(Role.INSTRUCTOR, "i2", "s1", "i1", emptySet()))
        assertFalse(AccessPolicy.canEditLesson(Role.INSTRUCTOR, "i2", "i1"))
    }

    @Test
    fun instructorOwnStudentsAndLessonStudentChange() {
        assertTrue(AccessPolicy.has(Role.INSTRUCTOR, Permission.ADD_OWN_STUDENTS))
        assertFalse(AccessPolicy.has(Role.STUDENT, Permission.ADD_OWN_STUDENTS))
        assertTrue(AccessPolicy.canEditOwnStudent(Role.INSTRUCTOR, "i1", Role.STUDENT, "i1"))
        assertFalse(AccessPolicy.canEditOwnStudent(Role.INSTRUCTOR, "i1", Role.STUDENT, "i2"), "someone else's student")
        assertFalse(AccessPolicy.canEditOwnStudent(Role.INSTRUCTOR, "i1", Role.INSTRUCTOR, null), "not a student")
        assertFalse(AccessPolicy.canEditOwnStudent(Role.STUDENT, "s1", Role.STUDENT, "s1"))
        // Own lesson to own student: yes.
        assertTrue(AccessPolicy.canChangeLessonStudent(Role.INSTRUCTOR, "i1", "i1", Role.STUDENT, "i1"))
        // Lesson of another instructor, target of another instructor, target not a student, admin: no.
        assertFalse(AccessPolicy.canChangeLessonStudent(Role.INSTRUCTOR, "i1", "i2", Role.STUDENT, "i1"))
        assertFalse(AccessPolicy.canChangeLessonStudent(Role.INSTRUCTOR, "i1", "i1", Role.STUDENT, "i2"))
        assertFalse(AccessPolicy.canChangeLessonStudent(Role.INSTRUCTOR, "i1", "i1", Role.INSTRUCTOR, null))
        assertFalse(AccessPolicy.canChangeLessonStudent(Role.ADMIN, "a1", "i1", Role.STUDENT, "i1"))
    }

    @Test
    fun progressTrendAndBuckets() {
        val day = 86_400_000L
        val now = 100 * day
        val lessons = (0 until 8).map { i ->
            LessonSummary(
                "l$i", now - (8 - i) * 3 * day, 10_000.0, 3600, 60 + i * 4,
                ScoreCategory.entries.associateWith { c -> if (c == ScoreCategory.BRAKING) 50 + i * 6 else 70 },
                emptyMap(), 10 - i,
            )
        }
        val all = ProgressAnalyzer.build(lessons, Period.ALL, now, ZoneOffset.UTC)
        assertTrue(all.trendPerLesson!! > 3.9)
        assertEquals(ScoreCategory.BRAKING, all.mostImproved)
        val month = ProgressAnalyzer.build(lessons, Period.MONTH, now, ZoneOffset.UTC)
        assertTrue(month.overall.size in 8..10)
        val week = ProgressAnalyzer.build(lessons, Period.WEEK, now, ZoneOffset.UTC)
        assertEquals(2, week.overall.size)
        val ev = all.eventsPer10Km.mapNotNull { it.value }
        assertTrue(ev.first() > ev.last(), "events per 10 km fall")
    }
}

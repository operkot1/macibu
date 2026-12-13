package lv.macibu.telemetry.server

import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import lv.macibu.telemetry.core.auth.PasswordHasher
import lv.macibu.telemetry.core.sync.CarDto
import lv.macibu.telemetry.core.sync.LessonDto
import lv.macibu.telemetry.core.sync.LoginRequest
import lv.macibu.telemetry.core.sync.LoginResponse
import lv.macibu.telemetry.core.sync.PullResponse
import lv.macibu.telemetry.core.sync.PushRequest
import lv.macibu.telemetry.core.sync.UserDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PullSyncTest {
    private fun stores(): List<Store> = buildList {
        add(InMemoryStore())
        System.getenv("TEST_DATABASE_URL")?.takeIf { it.isNotBlank() }?.let { add(PostgresStore.connect(it, null, null)) }
    }

    private fun ApplicationTestBuilder.jsonClient() = createClient { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }

    private suspend fun ApplicationTestBuilder.login(login: String, pw: String): LoginResponse =
        jsonClient().post("/api/v1/auth/login") { contentType(ContentType.Application.Json); setBody(LoginRequest(login, pw, "dev1")) }.body()

    /** Pulls every page from [from]; returns all pages. */
    private suspend fun ApplicationTestBuilder.pullAll(token: String, from: Long): List<PullResponse> {
        val pages = mutableListOf<PullResponse>()
        var cursor = from
        do {
            val p = jsonClient().get("/api/v1/sync/pull?cursor=$cursor") { bearerAuth(token) }.body<PullResponse>()
            assertTrue(p.cursor >= cursor, "cursor never goes back")
            pages += p; cursor = p.cursor
            check(pages.size < 100) { "pagination does not terminate" }
        } while (p.hasMore)
        return pages
    }

    private fun lesson(id: String, school: String, student: String, instructor: String, updatedAtMs: Long, grade: Int? = null) =
        LessonDto(id, school, student, instructor, null, 1_000, 2_000, false, 80, grade, null, null, emptyMap(), updatedAtMs)

    @Test fun mergeCutsAtSmallestFullTable() {
        val p = mergeChangePage(
            cursor = 10, limit = 2,
            lessons = listOf(Rev(11, lesson("a", "s", "st", "i", 1)), Rev(15, lesson("b", "s", "st", "i", 1))),
            users = listOf(Rev(12, UserDto("u1", "s", "STUDENT", "x", "X", updatedAtMs = 1)), Rev(13, UserDto("u2", "s", "STUDENT", "y", "Y", updatedAtMs = 1))),
            cars = listOf(Rev(14, CarDto("c1", "s", "AA-1", "M", "MANUAL", 1))),
        )
        // Users table is full at rev 13: lesson b (15) and car (14) wait for the next page, nothing is skipped.
        assertEquals(13, p.cursor); assertTrue(p.hasMore)
        assertEquals(listOf("a"), p.lessons.map { it.id }); assertEquals(listOf("u1", "u2"), p.users.map { it.id }); assertTrue(p.cars.isEmpty())
        val empty = mergeChangePage(42, 2, emptyList(), emptyList(), emptyList())
        assertEquals(42, empty.cursor); assertFalse(empty.hasMore)
    }

    @Test fun paginationDeliversEverythingAndFollowsServerOrderNotDeviceClocks() {
        for (store in stores()) {
            val sfx = System.nanoTime().toString()
            val school = "school-$sfx"
            val cfg = ServerConfig("x".repeat(40), schoolId = school, pullPageSize = 3)
            bootstrapAdmin(store, cfg, "admin$sfx", "admin12345")
            val instr = "i-$sfx"
            store.createUser(UserDto(instr, school, "INSTRUCTOR", "ivan$sfx", "Иван", updatedAtMs = 1), PasswordHasher.hash("pass12345".toCharArray(), 1000))
            testApplication {
                application { module(store, cfg) }
                val admin = login("admin$sfx", "admin12345").token
                val client = jsonClient()
                val students = (1..5).map { UserDto("s$it-$sfx", school, "STUDENT", "st$it$sfx", "Ученик $it", instr, updatedAtMs = 10) }
                val cars = (1..7).map { CarDto("c$it-$sfx", school, "AB-$it", "Skoda", "MANUAL", 10) }
                assertEquals(HttpStatusCode.OK, client.post("/api/v1/sync/push") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(PushRequest(emptyList(), emptyList(), students, cars)) }.status)
                val itok = login("ivan$sfx", "pass12345").token
                val lessons = (1..4).map { lesson("l$it-$sfx", school, students[it - 1].id, instr, 100L + it) }
                assertEquals(HttpStatusCode.OK, client.post("/api/v1/sync/push") { bearerAuth(itok); contentType(ContentType.Application.Json); setBody(PushRequest(lessons, emptyList())) }.status)

                val pages = pullAll(admin, 0)
                assertTrue(pages.size >= 3, "page size 3 must split the feed, got ${pages.size} pages")
                assertTrue(pages.dropLast(1).all { it.hasMore } && !pages.last().hasMore)
                assertEquals(students.map { it.id }.toSet() + instr, pages.flatMap { it.users }.map { it.id }.filter { it.endsWith(sfx) }.toSet())
                assertEquals(cars.map { it.id }.toSet(), pages.flatMap { it.cars }.map { it.id }.toSet())
                assertEquals(lessons.map { it.id }.toSet(), pages.flatMap { it.lessons }.map { it.id }.toSet())
                val cursor = pages.last().cursor
                assertTrue(pullAll(admin, cursor).single().let { it.lessons.isEmpty() && it.users.isEmpty() && it.cars.isEmpty() }, "nothing new after a full pull")

                // A head unit whose clock is far behind edits a lesson: updatedAtMs is "older" than the server time
                // of the previous pull, but still newer than the stored row. It must be delivered.
                client.post("/api/v1/sync/push") { bearerAuth(itok); contentType(ContentType.Application.Json); setBody(PushRequest(listOf(lessons[0].copy(instructorGrade = 95, updatedAtMs = 102)), emptyList())) }
                // A stale write (older than stored) is rejected by last-writer-wins and must not show up as a change.
                client.post("/api/v1/sync/push") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(PushRequest(emptyList(), emptyList(), cars = listOf(cars[0].copy(plate = "OLD", updatedAtMs = 5)))) }
                val delta = pullAll(admin, cursor)
                assertEquals(listOf(lessons[0].id), delta.flatMap { it.lessons }.map { it.id })
                assertEquals(95, delta.flatMap { it.lessons }.single().instructorGrade)
                assertTrue(delta.flatMap { it.cars }.isEmpty())

                // Student sees only own lessons and no directory, also across pages.
                store.createUser(students[0].copy(updatedAtMs = 11), PasswordHasher.hash("pass12345".toCharArray(), 1000))
                val st = pullAll(login(students[0].login, "pass12345").token, 0)
                assertEquals(listOf(lessons[0].id), st.flatMap { it.lessons }.map { it.id }.distinct())
                assertTrue(st.all { it.users.isEmpty() && it.cars.isEmpty() })
            }
        }
    }

    @Test fun instructorCannotDemoteOrDisableNonStudentsViaSync() {
        for (store in stores()) {
            val sfx = System.nanoTime().toString()
            val school = "school-$sfx"
            val cfg = ServerConfig("x".repeat(40), schoolId = school)
            val adminId = bootstrapAdminId(store, cfg, "admin$sfx")
            store.createUser(UserDto("i-$sfx", school, "INSTRUCTOR", "ivan$sfx", "Иван", updatedAtMs = 1), PasswordHasher.hash("pass12345".toCharArray(), 1000))
            store.createUser(UserDto("i2-$sfx", school, "INSTRUCTOR", "petr$sfx", "Пётр", updatedAtMs = 1), PasswordHasher.hash("pass12345".toCharArray(), 1000))
            testApplication {
                application { module(store, cfg) }
                val itok = login("ivan$sfx", "pass12345").token
                val attack = listOf(
                    UserDto(adminId, school, "STUDENT", "admin$sfx", "Взломан", active = false, updatedAtMs = Long.MAX_VALUE / 2),
                    UserDto("i2-$sfx", school, "STUDENT", "petr$sfx", "Взломан", active = false, updatedAtMs = Long.MAX_VALUE / 2),
                    UserDto("new-$sfx", school, "STUDENT", "new$sfx", "Новый", "i-$sfx", updatedAtMs = 5),
                )
                assertEquals(HttpStatusCode.OK, jsonClient().post("/api/v1/sync/push") { bearerAuth(itok); contentType(ContentType.Application.Json); setBody(PushRequest(emptyList(), emptyList(), attack)) }.status)
                assertEquals("ADMIN", store.userById(adminId)!!.role); assertTrue(store.userById(adminId)!!.active)
                assertEquals("INSTRUCTOR", store.userById("i2-$sfx")!!.role); assertTrue(store.userById("i2-$sfx")!!.active)
                assertEquals("STUDENT", store.userById("new-$sfx")!!.role, "creating a new student is still allowed")
            }
        }
    }

    @Test fun instructorCannotReassignAnotherInstructorsStudent() {
        for (store in stores()) {
            val sfx = System.nanoTime().toString()
            val school = "school-$sfx"
            val cfg = ServerConfig("x".repeat(40), schoolId = school)
            bootstrapAdmin(store, cfg, "admin$sfx", "admin12345")
            store.createUser(UserDto("i-$sfx", school, "INSTRUCTOR", "ivan$sfx", "Ivan", updatedAtMs = 1), PasswordHasher.hash("pass12345".toCharArray(), 1000))
            store.createUser(UserDto("i2-$sfx", school, "INSTRUCTOR", "petr$sfx", "Petr", updatedAtMs = 1), PasswordHasher.hash("pass12345".toCharArray(), 1000))
            store.createUser(UserDto("s2-$sfx", school, "STUDENT", "olga$sfx", "Olga", "i2-$sfx", updatedAtMs = 1), null)
            store.createUser(UserDto("s1-$sfx", school, "STUDENT", "anna$sfx", "Anna", "i-$sfx", updatedAtMs = 1), null)
            testApplication {
                application { module(store, cfg) }
                val itok = login("ivan$sfx", "pass12345").token
                val push = listOf(
                    // Takeover attempt: Petr's student moved to Ivan, renamed and deactivated.
                    UserDto("s2-$sfx", school, "STUDENT", "olga$sfx", "Taken", "i-$sfx", active = false, updatedAtMs = 100),
                    // Ivan's own student: edits are accepted.
                    UserDto("s1-$sfx", school, "STUDENT", "anna$sfx", "Anna B.", "i-$sfx", updatedAtMs = 100),
                    // A new student pretending to belong to Petr is assigned to the creator.
                    UserDto("n-$sfx", school, "STUDENT", "new$sfx", "New", "i2-$sfx", updatedAtMs = 100),
                )
                assertEquals(HttpStatusCode.OK, jsonClient().post("/api/v1/sync/push") { bearerAuth(itok); contentType(ContentType.Application.Json); setBody(PushRequest(emptyList(), emptyList(), push)) }.status)
                val s2 = store.userById("s2-$sfx")!!
                assertEquals("i2-$sfx", s2.instructorId); assertTrue(s2.active)
                val pulled = jsonClient().get("/api/v1/sync/pull?cursor=0") { bearerAuth(itok) }.body<PullResponse>()
                assertEquals("Olga", pulled.users.first { it.id == "s2-$sfx" }.displayName, "the foreign student is not renamed")
                assertEquals("Anna B.", pulled.users.first { it.id == "s1-$sfx" }.displayName)
                assertEquals("i-$sfx", store.userById("n-$sfx")!!.instructorId)
            }
        }
    }

    @Test fun instructorMovesOwnLessonToOwnNewStudentOnly() {
        for (store in stores()) {
            val sfx = System.nanoTime().toString()
            val school = "school-$sfx"
            val cfg = ServerConfig("x".repeat(40), schoolId = school)
            bootstrapAdmin(store, cfg, "admin$sfx", "admin12345")
            store.createUser(UserDto("i-$sfx", school, "INSTRUCTOR", "ivan$sfx", "Ivan", updatedAtMs = 1), PasswordHasher.hash("pass12345".toCharArray(), 1000))
            store.createUser(UserDto("i2-$sfx", school, "INSTRUCTOR", "petr$sfx", "Petr", updatedAtMs = 1), PasswordHasher.hash("pass12345".toCharArray(), 1000))
            store.createUser(UserDto("s1-$sfx", school, "STUDENT", "anna$sfx", "Anna", "i-$sfx", updatedAtMs = 1), null)
            store.createUser(UserDto("s2-$sfx", school, "STUDENT", "olga$sfx", "Olga", "i2-$sfx", updatedAtMs = 1), null)
            testApplication {
                application { module(store, cfg) }
                val itok = login("ivan$sfx", "pass12345").token
                suspend fun push(r: PushRequest) = jsonClient().post("/api/v1/sync/push") { bearerAuth(itok); contentType(ContentType.Application.Json); setBody(r) }.status
                // Lesson recorded for the wrong student (Anna).
                assertEquals(HttpStatusCode.OK, push(PushRequest(listOf(lesson("l-$sfx", school, "s1-$sfx", "i-$sfx", 10)), emptyList())))
                // The walk-in is added on the head unit and the lesson is moved to them in the same push.
                val walkIn = UserDto("w-$sfx", school, "STUDENT", "walk$sfx", "Walk-in", "i-$sfx", updatedAtMs = 20)
                assertEquals(HttpStatusCode.OK, push(PushRequest(listOf(lesson("l-$sfx", school, "w-$sfx", "i-$sfx", 20)), emptyList(), listOf(walkIn))))
                assertEquals("w-$sfx", store.lessonStudentId("l-$sfx"))
                // Moving it into the history of Petr's student is refused and changes nothing.
                assertEquals(HttpStatusCode.Forbidden, push(PushRequest(listOf(lesson("l-$sfx", school, "s2-$sfx", "i-$sfx", 30)), emptyList())))
                assertEquals("w-$sfx", store.lessonStudentId("l-$sfx"))
                // Moving it to an instructor account is refused too.
                assertEquals(HttpStatusCode.Forbidden, push(PushRequest(listOf(lesson("l-$sfx", school, "i2-$sfx", "i-$sfx", 40)), emptyList())))
                // Ivan pulls the moved lesson with the new student.
                val pulled = pullAll(itok, 0).flatMap { it.lessons }
                assertEquals("w-$sfx", pulled.single { it.id == "l-$sfx" }.studentId)
            }
        }
    }

    @Test fun deactivatedOrChangedUserLosesAccessImmediately() {
        for (store in stores()) {
            val sfx = System.nanoTime().toString()
            val school = "school-$sfx"
            val cfg = ServerConfig("x".repeat(40), schoolId = school)
            bootstrapAdmin(store, cfg, "admin$sfx", "admin12345")
            store.createUser(UserDto("i-$sfx", school, "INSTRUCTOR", "ivan$sfx", "Ivan", updatedAtMs = 1), PasswordHasher.hash("pass12345".toCharArray(), 1000))
            store.createUser(UserDto("i2-$sfx", school, "INSTRUCTOR", "petr$sfx", "Petr", updatedAtMs = 1), PasswordHasher.hash("pass12345".toCharArray(), 1000))
            testApplication {
                application { module(store, cfg) }
                val ivan = login("ivan$sfx", "pass12345").token
                val petr = login("petr$sfx", "pass12345").token
                assertEquals(HttpStatusCode.OK, jsonClient().get("/api/v1/sync/pull?cursor=0") { bearerAuth(ivan) }.status)
                // Admin deactivates Ivan and turns Petr into a student (pushed like the admin device does).
                val admin = login("admin$sfx", "admin12345").token
                val change = listOf(
                    UserDto("i-$sfx", school, "INSTRUCTOR", "ivan$sfx", "Ivan", active = false, updatedAtMs = 50),
                    UserDto("i2-$sfx", school, "STUDENT", "petr$sfx", "Petr", updatedAtMs = 50),
                )
                assertEquals(HttpStatusCode.OK, jsonClient().post("/api/v1/sync/push") { bearerAuth(admin); contentType(ContentType.Application.Json); setBody(PushRequest(emptyList(), emptyList(), change)) }.status)
                assertEquals(HttpStatusCode.Unauthorized, jsonClient().get("/api/v1/sync/pull?cursor=0") { bearerAuth(ivan) }.status, "deactivated")
                assertEquals(HttpStatusCode.Unauthorized, jsonClient().get("/api/v1/sync/pull?cursor=0") { bearerAuth(petr) }.status, "role changed")
            }
        }
    }

    @Test fun loginIsThrottledAfterRepeatedFailures() {
        for (store in stores()) {
            val sfx = System.nanoTime().toString()
            val cfg = ServerConfig("x".repeat(40), schoolId = "school-$sfx")
            bootstrapAdmin(store, cfg, "admin$sfx", "admin12345")
            store.createUser(UserDto("i-$sfx", cfg.schoolId, "INSTRUCTOR", "ivan$sfx", "Ivan", updatedAtMs = 1), PasswordHasher.hash("pass12345".toCharArray(), 1000))
            testApplication {
                application { module(store, cfg) }
                val c = jsonClient()
                suspend fun attempt(login: String, pw: String) =
                    c.post("/api/v1/auth/login") { contentType(ContentType.Application.Json); setBody(LoginRequest(login, pw, "d")) }.status
                repeat(5) { assertEquals(HttpStatusCode.Unauthorized, attempt("ivan$sfx", "wrong")) }
                assertEquals(HttpStatusCode.TooManyRequests, attempt("ivan$sfx", "pass12345"), "locked even with the right password")
                assertEquals(HttpStatusCode.Unauthorized, attempt("nobody$sfx", "whatever1"), "unknown login: same answer as a wrong password")
            }
        }
    }

    private fun bootstrapAdminId(store: Store, cfg: ServerConfig, login: String): String {
        bootstrapAdmin(store, cfg, login, "admin12345")
        return store.userByLogin(login)!!.id
    }
}

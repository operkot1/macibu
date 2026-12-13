package lv.macibu.telemetry.server

import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import lv.macibu.telemetry.core.analysis.TripAnalyzer
import lv.macibu.telemetry.core.auth.PasswordHasher
import lv.macibu.telemetry.core.demo.DemoPipeline
import lv.macibu.telemetry.core.demo.DemoTripGenerator
import lv.macibu.telemetry.core.model.TripReport
import lv.macibu.telemetry.core.sync.LessonDto
import lv.macibu.telemetry.core.sync.LoginRequest
import lv.macibu.telemetry.core.sync.LoginResponse
import lv.macibu.telemetry.core.sync.PullResponse
import lv.macibu.telemetry.core.sync.PushRequest
import lv.macibu.telemetry.core.sync.PushResponse
import lv.macibu.telemetry.core.sync.SampleBatchDto
import lv.macibu.telemetry.core.sync.UserDto
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ServerTest {
    private val cfg = ServerConfig("x".repeat(40))

    private fun stores(): List<Store> = buildList {
        add(InMemoryStore())
        System.getenv("TEST_DATABASE_URL")?.takeIf { it.isNotBlank() }?.let { add(PostgresStore.connect(it, null, null)) }
    }

    private fun ApplicationTestBuilder.jsonClient() = createClient { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }

    private suspend fun ApplicationTestBuilder.login(login: String, pw: String): LoginResponse =
        jsonClient().post("/api/v1/auth/login") { contentType(ContentType.Application.Json); setBody(LoginRequest(login, pw, "dev1")) }.body()

    @Test fun syncFlowWithRoles() {
        for (store in stores()) {
            val suffix = System.nanoTime().toString()
            bootstrapAdmin(store, cfg, "admin$suffix", "admin12345")
            val instructorId = "i-$suffix"
            store.createUser(UserDto(instructorId, cfg.schoolId, "INSTRUCTOR", "ivan$suffix", "Иван", updatedAtMs = 1), PasswordHasher.hash("pass12345".toCharArray(), 1000))
            store.createUser(UserDto("s-$suffix", cfg.schoolId, "STUDENT", "anna$suffix", "Анна", instructorId, updatedAtMs = 1), PasswordHasher.hash("pass12345".toCharArray(), 1000))
            testApplication {
                application { module(store, cfg) }
                val client = jsonClient()
                assertEquals(HttpStatusCode.Unauthorized, client.post("/api/v1/sync/push") { contentType(ContentType.Application.Json); setBody(PushRequest(emptyList(), emptyList())) }.status)
                assertEquals(HttpStatusCode.Unauthorized, client.post("/api/v1/auth/login") { contentType(ContentType.Application.Json); setBody(LoginRequest("ivan$suffix", "bad", "d")) }.status)

                val tok = login("ivan$suffix", "pass12345")
                val samples = DemoPipeline.run(DemoTripGenerator().generate()).samples
                val report = TripAnalyzer().analyze(samples)
                val lessonId = "l-$suffix"
                val lesson = LessonDto(lessonId, "", "s-$suffix", instructorId, null, samples.first().tMs, samples.last().tMs, true, report.overallScore, 80, "ok",
                    Json.encodeToString(TripReport.serializer(), report), emptyMap(), 100)
                // Device sends gzip-compressed bodies, like SyncWorker does.
                val body = Json.encodeToString(PushRequest.serializer(), PushRequest(listOf(lesson), listOf(SampleBatchDto(lessonId, 0, samples))))
                val gz = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(body.toByteArray()) } }.toByteArray()
                val push = client.post("/api/v1/sync/push") { bearerAuth(tok.token); contentType(ContentType.Application.Json); header("Content-Encoding", "gzip"); setBody(gz) }
                assertEquals(HttpStatusCode.OK, push.status, push.body<String>())
                assertEquals(listOf(lessonId), push.body<PushResponse>().acceptedLessonIds)
                // Re-sending is idempotent.
                client.post("/api/v1/sync/push") { bearerAuth(tok.token); contentType(ContentType.Application.Json); header("Content-Encoding", "gzip"); setBody(gz) }
                assertEquals(samples.size, store.sampleCount(lessonId))

                // Another instructor cannot overwrite the lesson.
                store.createUser(UserDto("i2-$suffix", cfg.schoolId, "INSTRUCTOR", "other$suffix", "Другой", updatedAtMs = 1), PasswordHasher.hash("pass12345".toCharArray(), 1000))
                val other = login("other$suffix", "pass12345")
                assertEquals(HttpStatusCode.Forbidden, client.post("/api/v1/sync/push") { bearerAuth(other.token); contentType(ContentType.Application.Json)
                    setBody(PushRequest(listOf(lesson.copy(instructorId = "i2-$suffix", updatedAtMs = 200)), emptyList())) }.status)

                // Student: can pull own lessons, cannot push.
                val st = login("anna$suffix", "pass12345")
                assertEquals(HttpStatusCode.Forbidden, client.post("/api/v1/sync/push") { bearerAuth(st.token); contentType(ContentType.Application.Json); setBody(PushRequest(emptyList(), emptyList())) }.status)
                val pulled = client.get("/api/v1/sync/pull?cursor=0") { bearerAuth(st.token) }.body<PullResponse>()
                assertEquals(listOf(lessonId), pulled.lessons.map { it.id })
                assertTrue(pulled.users.isEmpty(), "students do not get the user list")
                val otherPull = client.get("/api/v1/sync/pull?cursor=0") { bearerAuth(other.token) }.body<PullResponse>()
                assertTrue(otherPull.lessons.none { it.id == lessonId }, "foreign instructor does not see the lesson")
            }
        }
    }
}

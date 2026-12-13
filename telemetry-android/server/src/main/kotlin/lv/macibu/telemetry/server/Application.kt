package lv.macibu.telemetry.server

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.auth.jwt.jwt
import io.ktor.server.auth.principal
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.compression.Compression
import io.ktor.server.plugins.compression.gzip
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.application.ApplicationCall
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import lv.macibu.telemetry.core.auth.PasswordHasher
import lv.macibu.telemetry.core.auth.Role
import lv.macibu.telemetry.core.sync.LoginRequest
import lv.macibu.telemetry.core.sync.LoginResponse
import lv.macibu.telemetry.core.sync.PullResponse
import lv.macibu.telemetry.core.sync.PushRequest
import lv.macibu.telemetry.core.sync.PushResponse
import lv.macibu.telemetry.core.sync.UserDto
import java.util.Date
import java.util.UUID

data class ServerConfig(
    val jwtSecret: String,
    val jwtIssuer: String = "dst-server",
    val tokenTtlMs: Long = 30L * 24 * 3600 * 1000,
    val schoolId: String = "default",
    val schoolName: String = "Driving school",
    /** Max rows per table in one pull page. */
    val pullPageSize: Int = 200,
)

@Serializable data class ErrorBody(val error: String)

class Forbidden(msg: String) : RuntimeException(msg)

data class Caller(val userId: String, val role: Role, val schoolId: String)

private fun ApplicationCall.caller(): Caller {
    val p = principal<JWTPrincipal>()!!
    return Caller(p.subject!!, Role.valueOf(p.getClaim("role", String::class)!!), p.getClaim("school", String::class)!!)
}

private val wireJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

/** Devices gzip their uploads (Content-Encoding: gzip). Body size is capped to protect the server. */
private suspend fun <T> ApplicationCall.receiveMaybeGzip(ser: kotlinx.serialization.KSerializer<T>): T {
    val raw = receive<ByteArray>()
    // Detect gzip by its magic bytes: proxies and the Compression plugin may rewrite Content-Encoding.
    val gz = raw.size > 2 && raw[0] == 0x1f.toByte() && raw[1] == 0x8b.toByte()
    val bytes = if (gz) java.util.zip.GZIPInputStream(raw.inputStream()).use { it.readNBytes(MAX_BODY_BYTES + 1) } else raw
    if (bytes.size > MAX_BODY_BYTES) throw io.ktor.server.plugins.BadRequestException("body too large")
    return wireJson.decodeFromString(ser, bytes.decodeToString())
}

private const val MAX_BODY_BYTES = 64 * 1024 * 1024

fun main() {
    val env = System.getenv()
    val secret = env["JWT_SECRET"]?.takeIf { it.length >= 32 } ?: error("JWT_SECRET (≥ 32 characters) is required")
    val store = PostgresStore.connect(
        env["DATABASE_URL"] ?: "jdbc:postgresql://localhost:5432/telemetry", env["DATABASE_USER"], env["DATABASE_PASSWORD"],
    )
    val cfg = ServerConfig(secret, schoolId = env["SCHOOL_ID"] ?: "default", schoolName = env["SCHOOL_NAME"] ?: "Driving school")
    bootstrapAdmin(store, cfg, env["ADMIN_LOGIN"], env["ADMIN_PASSWORD"])
    embeddedServer(Netty, port = env["PORT"]?.toInt() ?: 8080) { module(store, cfg) }.start(wait = true)
}

/** Creates the first server administrator from environment variables (only if the login is free). */
fun bootstrapAdmin(store: Store, cfg: ServerConfig, login: String?, password: String?) {
    store.ensureSchool(cfg.schoolId, cfg.schoolName)
    if (login.isNullOrBlank() || password.isNullOrBlank()) return
    if (store.userByLogin(login) != null) return
    PasswordHasher.policyError(password)?.let { error("ADMIN_PASSWORD: $it") }
    store.createUser(UserDto(UUID.randomUUID().toString(), cfg.schoolId, Role.ADMIN.name, login, "Administrator", updatedAtMs = System.currentTimeMillis()),
        PasswordHasher.hash(password.toCharArray()))
}

fun Application.module(store: Store, cfg: ServerConfig) {
    val algorithm = Algorithm.HMAC256(cfg.jwtSecret)
    install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; encodeDefaults = true }) }
    install(Compression) { gzip() } // responses; request bodies are decompressed in receiveMaybeGzip

    install(CallLogging)
    install(StatusPages) {
        exception<Forbidden> { call, e -> call.respond(HttpStatusCode.Forbidden, ErrorBody(e.message ?: "forbidden")) }
        exception<kotlinx.serialization.SerializationException> { call, e -> call.respond(HttpStatusCode.BadRequest, ErrorBody("bad json: ${e.message?.take(200)}")) }
        exception<io.ktor.server.plugins.BadRequestException> { call, e -> call.respond(HttpStatusCode.BadRequest, ErrorBody("bad request: ${(e.cause?.message ?: e.message)?.take(200)}")) }
    }
    install(Authentication) {
        jwt("device") {
            realm = "dst"
            verifier(JWT.require(algorithm).withIssuer(cfg.jwtIssuer).build())
            validate { c -> if (c.payload.subject != null && c.payload.getClaim("role").asString() != null) JWTPrincipal(c.payload) else null }
            challenge { _, _ -> call.respond(HttpStatusCode.Unauthorized, ErrorBody("token required")) }
        }
    }
    routing {
        get("/health") { call.respond(mapOf("status" to "ok")) }

        post("/api/v1/auth/login") {
            val req = call.receive<LoginRequest>()
            val u = store.userByLogin(req.login.trim())
            if (u == null || !u.active || u.passwordHash == null || !PasswordHasher.verify(req.password.toCharArray(), u.passwordHash)) {
                store.audit(null, "login_failed", req.login.take(64))
                call.respond(HttpStatusCode.Unauthorized, ErrorBody("invalid credentials")); return@post
            }
            val exp = System.currentTimeMillis() + cfg.tokenTtlMs
            val token = JWT.create().withIssuer(cfg.jwtIssuer).withSubject(u.id).withClaim("role", u.role).withClaim("school", u.schoolId)
                .withClaim("device", req.deviceId.take(64)).withExpiresAt(Date(exp)).sign(algorithm)
            store.audit(u.id, "login", "device=${req.deviceId.take(64)}")
            call.respond(LoginResponse(token, u.id, u.role, u.schoolId, exp))
        }

        authenticate("device") {
            post("/api/v1/sync/push") {
                val c = call.caller()
                val req = call.receiveMaybeGzip(PushRequest.serializer())
                if (c.role == Role.STUDENT) throw Forbidden("students cannot upload data")
                if ((req.users.isNotEmpty() || req.cars.isNotEmpty()) && c.role != Role.ADMIN && c.role != Role.INSTRUCTOR) throw Forbidden("no rights")
                // Instructors may only create students (e.g. on an offline head unit); admin rights are not escalated via sync.
                // An instructor also must not touch an existing admin/instructor account by sending it as a "student"
                // (that would demote or deactivate it), nor an account of another school.
                val users = if (c.role == Role.ADMIN) req.users else req.users.filter { u ->
                    u.role == Role.STUDENT.name && store.userById(u.id).let { cur -> cur == null || (cur.role == Role.STUDENT.name && cur.schoolId == c.schoolId) }
                }
                store.upsertUsers(c.schoolId, users)
                if (c.role == Role.ADMIN) store.upsertCars(c.schoolId, req.cars)
                val accepted = mutableListOf<String>()
                for (l in req.lessons) {
                    if (c.role == Role.INSTRUCTOR && l.instructorId != c.userId) throw Forbidden("lesson ${l.id} belongs to another instructor")
                    val owner = store.lessonOwner(l.id)
                    if (owner != null && owner.first != c.schoolId) throw Forbidden("lesson ${l.id} belongs to another school")
                    // The stored owner wins over what the client claims: nobody can take over someone else's lesson.
                    if (owner != null && c.role == Role.INSTRUCTOR && owner.second != c.userId) throw Forbidden("lesson ${l.id} belongs to another instructor")
                    store.upsertLesson(c.schoolId, l)
                    accepted += l.id
                }
                var batches = 0
                for (b in req.sampleBatches) {
                    val owner = store.lessonOwner(b.lessonId)
                    if (owner != null && (owner.first != c.schoolId || (c.role == Role.INSTRUCTOR && owner.second != c.userId))) throw Forbidden("samples for foreign lesson")
                    store.insertSamples(b); batches++
                }
                store.audit(c.userId, "push", "lessons=${accepted.size} batches=$batches users=${users.size} cars=${req.cars.size}")
                call.respond(PushResponse(accepted, batches, System.currentTimeMillis()))
            }

            get("/api/v1/sync/pull") {
                val c = call.caller()
                // Server change number from the previous page (0 = everything). Not a timestamp: device clocks drift.
                val cursor = call.request.queryParameters["cursor"]?.toLongOrNull()?.coerceAtLeast(0) ?: 0L
                val page = store.changes(
                    c.schoolId, cursor, cfg.pullPageSize,
                    studentId = c.userId.takeIf { c.role == Role.STUDENT },
                    instructorId = c.userId.takeIf { c.role == Role.INSTRUCTOR },
                    includeDirectory = c.role != Role.STUDENT,
                )
                call.respond(PullResponse(page.lessons, page.users, page.cars, System.currentTimeMillis(), page.cursor, page.hasMore))
            }
        }
    }
}

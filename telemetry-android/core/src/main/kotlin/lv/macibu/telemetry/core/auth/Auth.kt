package lv.macibu.telemetry.core.auth

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

enum class Role(val title: String) { ADMIN("Administrator"), INSTRUCTOR("Instructor"), STUDENT("Student") }

enum class Permission {
    MANAGE_USERS, MANAGE_CARS, VIEW_SCHOOL_STATS, VIEW_ALL_LESSONS,
    CONDUCT_LESSON, REVIEW_EVENTS, COMMENT_AND_GRADE, VIEW_ASSIGNED_STUDENTS,
    VIEW_OWN_LESSONS, EXPORT_REPORTS, CONFIGURE_DEVICE,
    /** Instructor: add a student (assigned to themselves) and edit the name/phone of their own students. */
    ADD_OWN_STUDENTS,
}

/** Role-based access control. One table, used by the app and mirrored by the server. */
object AccessPolicy {
    private val matrix: Map<Role, Set<Permission>> = mapOf(
        Role.ADMIN to setOf(
            Permission.MANAGE_USERS, Permission.MANAGE_CARS, Permission.VIEW_SCHOOL_STATS,
            Permission.VIEW_ALL_LESSONS, Permission.EXPORT_REPORTS, Permission.CONFIGURE_DEVICE,
        ),
        Role.INSTRUCTOR to setOf(
            Permission.CONDUCT_LESSON, Permission.REVIEW_EVENTS, Permission.COMMENT_AND_GRADE,
            Permission.VIEW_ASSIGNED_STUDENTS, Permission.EXPORT_REPORTS, Permission.CONFIGURE_DEVICE,
            Permission.ADD_OWN_STUDENTS,
        ),
        Role.STUDENT to setOf(Permission.VIEW_OWN_LESSONS),
    )

    fun has(role: Role, p: Permission) = p in matrix.getValue(role)

    /**
     * Can [userId] with [role] open a lesson of [studentId] conducted by [instructorId]?
     * Admin: any lesson. Instructor: lessons they conducted or of students assigned to them.
     * Student: only their own.
     */
    fun canViewLesson(role: Role, userId: String, studentId: String, instructorId: String, assignedStudentIds: Set<String>): Boolean =
        when (role) {
            Role.ADMIN -> true
            Role.INSTRUCTOR -> instructorId == userId || studentId in assignedStudentIds
            Role.STUDENT -> studentId == userId
        }

    fun canEditLesson(role: Role, userId: String, instructorId: String) = role == Role.INSTRUCTOR && instructorId == userId

    /**
     * Can the lesson (conducted by [lessonInstructorId]) be moved to another student, e.g. after the wrong student
     * was picked? Only by the instructor who conducted it, and only to a student assigned to that instructor
     * ([targetRole], [targetInstructorId] describe the new student): nobody can push a lesson into the history of
     * someone else's student, or take one away from a lesson they did not conduct.
     */
    fun canChangeLessonStudent(role: Role, userId: String, lessonInstructorId: String, targetRole: Role, targetInstructorId: String?) =
        canEditLesson(role, userId, lessonInstructorId) && targetRole == Role.STUDENT && targetInstructorId == userId

    /** Can an instructor edit (name, phone, password on this device) this user? Only students assigned to them. */
    fun canEditOwnStudent(role: Role, userId: String, targetRole: Role, targetInstructorId: String?) =
        has(role, Permission.ADD_OWN_STUDENTS) && targetRole == Role.STUDENT && targetInstructorId == userId
}

/** PBKDF2-HMAC-SHA256 password hashing; format "pbkdf2$iterations$salt$hash" (Base64). */
object PasswordHasher {
    private const val ITERATIONS = 120_000
    private const val KEY_BITS = 256
    private val rnd = SecureRandom()

    fun hash(password: CharArray, iterations: Int = ITERATIONS): String {
        val salt = ByteArray(16).also(rnd::nextBytes)
        val h = derive(password, salt, iterations)
        val b64 = Base64.getEncoder()
        return "pbkdf2$$iterations$${b64.encodeToString(salt)}$${b64.encodeToString(h)}"
    }

    fun verify(password: CharArray, stored: String): Boolean {
        val parts = stored.split('$')
        if (parts.size != 4 || parts[0] != "pbkdf2") return false
        val it = parts[1].toIntOrNull() ?: return false
        val dec = Base64.getDecoder()
        val salt = dec.decode(parts[2])
        val expected = dec.decode(parts[3])
        return MessageDigest.isEqual(derive(password, salt, it), expected)
    }

    private fun derive(password: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val pw = utf8(password)
        try {
            return Pbkdf2.hmacSha256(pw, salt, iterations, KEY_BITS / 8)
        } finally {
            pw.fill(0)
        }
    }

    /** UTF-8 bytes of the password, as the JCE/BouncyCastle PBKDF2 key factories encode it. */
    private fun utf8(password: CharArray): ByteArray {
        val bb = Charsets.UTF_8.encode(java.nio.CharBuffer.wrap(password))
        val out = ByteArray(bb.remaining()).also { bb.get(it) }
        if (bb.hasArray()) bb.array().fill(0)
        return out
    }

    /** Minimal password policy: ≥ 8 chars, letters and digits. */
    fun policyError(password: String): String? = when {
        password.length < 8 -> "Password must be at least 8 characters"
        password.none { it.isDigit() } || password.none { it.isLetter() } -> "Password must contain letters and digits"
        else -> null
    }
}

/**
 * PBKDF2-HMAC-SHA256 (RFC 8018) built on [Mac] ("HmacSHA256" exists on every Android API level).
 * `SecretKeyFactory("PBKDF2WithHmacSHA256")` only appears on API 26, but minSdk is 24. The output is
 * byte-identical to the key factory, so hashes stored before this change still verify.
 */
object Pbkdf2 {
    fun hmacSha256(password: ByteArray, salt: ByteArray, iterations: Int, keyLength: Int): ByteArray {
        require(iterations > 0 && keyLength > 0)
        val mac = Mac.getInstance("HmacSHA256")
        // HMAC zero-pads short keys to the block size, so an empty key equals a single 0x00 byte;
        // SecretKeySpec rejects empty keys, hence the substitution (same result).
        mac.init(SecretKeySpec(if (password.isEmpty()) byteArrayOf(0) else password, "HmacSHA256"))
        val hLen = mac.macLength
        val blocks = (keyLength + hLen - 1) / hLen
        val out = ByteArray(keyLength)
        val u = ByteArray(hLen)
        val t = ByteArray(hLen)
        for (i in 1..blocks) {
            mac.update(salt)
            mac.update(byteArrayOf((i ushr 24).toByte(), (i ushr 16).toByte(), (i ushr 8).toByte(), i.toByte()))
            mac.doFinal(u, 0)
            u.copyInto(t)
            repeat(iterations - 1) {
                mac.update(u)
                mac.doFinal(u, 0)
                for (k in 0 until hLen) t[k] = (t[k].toInt() xor u[k].toInt()).toByte()
            }
            val off = (i - 1) * hLen
            t.copyInto(out, off, 0, minOf(hLen, keyLength - off))
        }
        return out
    }
}

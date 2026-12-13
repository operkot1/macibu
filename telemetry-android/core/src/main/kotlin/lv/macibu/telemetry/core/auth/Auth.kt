package lv.macibu.telemetry.core.auth

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

enum class Role(val title: String) { ADMIN("Administrator"), INSTRUCTOR("Instructor"), STUDENT("Student") }

enum class Permission {
    MANAGE_USERS, MANAGE_CARS, VIEW_SCHOOL_STATS, VIEW_ALL_LESSONS,
    CONDUCT_LESSON, REVIEW_EVENTS, COMMENT_AND_GRADE, VIEW_ASSIGNED_STUDENTS,
    VIEW_OWN_LESSONS, EXPORT_REPORTS, CONFIGURE_DEVICE,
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
        val spec = PBEKeySpec(password, salt, iterations, KEY_BITS)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    /** Minimal password policy: ≥ 8 chars, letters and digits. */
    fun policyError(password: String): String? = when {
        password.length < 8 -> "Password must be at least 8 characters"
        password.none { it.isDigit() } || password.none { it.isLetter() } -> "Password must contain letters and digits"
        else -> null
    }
}

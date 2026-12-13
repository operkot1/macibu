package lv.macibu.telemetry.core

import lv.macibu.telemetry.core.auth.PasswordHasher
import lv.macibu.telemetry.core.auth.Pbkdf2
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The hand-written PBKDF2 must match the JVM key factory byte for byte (old stored hashes keep working). */
class Pbkdf2Test {
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    @Test
    fun rfc7914Vector() {
        // RFC 7914 section 11: PBKDF2-HMAC-SHA256, P="passwd", S="salt", c=1, dkLen=64.
        assertEquals(
            "55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc" +
                "49ca9cccf179b645991664b39d77ef317c71b845b1e30bd509112041d3a19783",
            hex(Pbkdf2.hmacSha256("passwd".toByteArray(), "salt".toByteArray(), 1, 64)),
        )
    }

    @Test
    fun matchesJvmKeyFactory() {
        for (pw in listOf("secret123", "pass12345", "пароль1A", "a", "x".repeat(100))) {
            for (it in listOf(1, 2, 1000)) {
                for (len in listOf(20, 32, 64)) {
                    val salt = "salt-${pw.length}".toByteArray()
                    val ref = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                        .generateSecret(PBEKeySpec(pw.toCharArray(), salt, it, len * 8)).encoded
                    assertContentEquals(ref, Pbkdf2.hmacSha256(pw.toByteArray(Charsets.UTF_8), salt, it, len), "$pw/$it/$len")
                }
            }
        }
    }

    @Test
    fun hashMadeByKeyFactoryStillVerifies() {
        val salt = ByteArray(16) { it.toByte() }
        val ref = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec("pass12345".toCharArray(), salt, 1000, 256)).encoded
        val b64 = Base64.getEncoder()
        val stored = listOf("pbkdf2", "1000", b64.encodeToString(salt), b64.encodeToString(ref)).joinToString("$")
        assertTrue(PasswordHasher.verify("pass12345".toCharArray(), stored))
        assertFalse(PasswordHasher.verify("pass12346".toCharArray(), stored))
        assertFalse(PasswordHasher.verify(CharArray(0), stored), "empty password must not throw")
    }
}

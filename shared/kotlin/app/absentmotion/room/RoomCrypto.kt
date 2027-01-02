package app.absentmotion.room

import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal object RoomCrypto {
    private const val TAG = 128
    private const val NONCE = 12
    private const val CURVE = "secp256r1"
    private val random = SecureRandom()

    fun bytes(count: Int): ByteArray = ByteArray(count).also(random::nextBytes)

    fun sha(vararg parts: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").run { parts.forEach(::update); digest() }

    private fun mac(key: ByteArray, vararg parts: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key, "HmacSHA256")); parts.forEach(::update); doFinal() }

    fun derive(secret: ByteArray, salt: ByteArray, purpose: String, size: Int = 32): ByteArray {
        require(size <= 32)
        val root = mac(salt, secret)
        return mac(root, purpose.toByteArray(), byteArrayOf(1)).copyOf(size).also { root.fill(0) }
    }

    fun seal(key: ByteArray, plain: ByteArray, bound: ByteArray, nonce: ByteArray = bytes(NONCE)): ByteArray = nonce + Cipher.getInstance("AES/GCM/NoPadding").run {
        init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG, nonce))
        updateAAD(bound)
        doFinal(plain)
    }

    fun open(key: ByteArray, sealed: ByteArray, bound: ByteArray): ByteArray? = if (sealed.size < NONCE + TAG / 8) null else runCatching {
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG, sealed, 0, NONCE))
            updateAAD(bound)
            doFinal(sealed, NONCE, sealed.size - NONCE)
        }
    }.getOrNull()

    fun pair(): KeyPair = KeyPairGenerator.getInstance("EC").run { initialize(ECGenParameterSpec(CURVE), random); generateKeyPair() }

    fun publicKey(encoded: ByteArray, mine: KeyPair): ECPublicKey? = runCatching {
        if (encoded.size !in 80..120) return null
        val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(encoded)) as ECPublicKey
        val curve = (mine.public as ECPublicKey).params.curve
        val p = (curve.field as java.security.spec.ECFieldFp).p
        val x = key.w.affineX
        val y = key.w.affineY
        val fits = key.params.curve == curve && x.signum() >= 0 && y.signum() >= 0 && x < p && y < p && y.multiply(y).mod(p) == x.multiply(x).multiply(x).add(curve.a.multiply(x)).add(curve.b).mod(p)
        key.takeIf { fits }
    }.getOrNull()

    fun agree(mine: KeyPair, other: ECPublicKey, hostPublic: ByteArray, guestPublic: ByteArray): ByteArray {
        val shared = KeyAgreement.getInstance("ECDH").run { init(mine.private); doPhase(other, true); generateSecret() }
        return derive(shared, sha(hostPublic, guestPublic), "wrap").also { shared.fill(0) }
    }
}

internal class RoomCode private constructor(private val secret: ByteArray, val server: String) {
    val room: String = RoomCrypto.derive(secret, SALT, "room", 16).joinToString("") { "%02x".format(it) }
    val joinKey: ByteArray = RoomCrypto.derive(secret, SALT, "join")
    val text: String get() = encode(secret).chunked(4).joinToString("-") + "@" + server

    companion object {
        private const val SIZE = 15
        private const val LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private val SALT = "absent-room-v1".toByteArray()
        private val Server = Regex("[a-z0-9]([a-z0-9.-]{1,120})[a-z0-9](:\\d{2,5})?")

        fun make(server: String): RoomCode? = cleanServer(server)?.let { RoomCode(RoomCrypto.bytes(SIZE), it) }

        fun read(text: String): RoomCode? {
            val tidy = text.trim()
            val at = tidy.indexOf('@')
            if (at < 0) return null
            val code = tidy.substring(0, at).uppercase().filter { it != '-' && it != ' ' }
            if (code.length != SIZE * 8 / 5 || code.any { it !in LETTERS }) return null
            return cleanServer(tidy.substring(at + 1))?.let { RoomCode(decode(code), it) }
        }

        fun cleanServer(text: String): String? = text.trim().lowercase().removePrefix("https://").trimEnd('/').takeIf { Server.matches(it) && ".." !in it }

        private fun encode(bytes: ByteArray): String = buildString {
            var held = 0
            var bits = 0
            for (b in bytes) { held = (held shl 8) or (b.toInt() and 255); bits += 8; while (bits >= 5) { bits -= 5; append(LETTERS[(held ushr bits) and 31]) } }
        }

        private fun decode(text: String): ByteArray {
            val out = ByteBuffer.allocate(SIZE)
            var held = 0
            var bits = 0
            for (c in text) { held = (held shl 5) or LETTERS.indexOf(c); bits += 5; if (bits >= 8) { bits -= 8; out.put((held ushr bits).toByte()) } }
            return out.array()
        }
    }
}

internal class RoomSeal(private val key: ByteArray, val epoch: Int, private val me: ByteArray) {
    private val mine = RoomCrypto.derive(key, me, "from")
    private val theirs = HashMap<String, ByteArray>()
    private val seen = HashMap<String, Long>()
    private var count = 0L

    fun wrap(slot: Int, plain: ByteArray): ByteArray {
        val number = ++count
        val head = ByteBuffer.allocate(HEAD).put(epoch.toByte()).put(me).putLong(number).array()
        val nonce = ByteBuffer.allocate(12).putInt(0).putLong(number).array()
        return head + RoomCrypto.seal(mine, plain, head + slot.toByte(), nonce)
    }

    fun unwrap(slot: Int, frame: ByteArray, expected: ByteArray): ByteArray? {
        if (frame.size < HEAD + 28 || frame[0].toInt() != epoch.toByte().toInt()) return null
        val head = frame.copyOf(HEAD)
        val from = head.copyOfRange(1, 9)
        if (!from.contentEquals(expected)) return null
        val number = ByteBuffer.wrap(head, 9, 8).long
        val name = from.joinToString(",")
        if (number <= (seen[name] ?: 0L)) return null
        val sealed = frame.copyOfRange(HEAD, frame.size)
        if (ByteBuffer.wrap(sealed, 4, 8).long != number) return null
        val opened = RoomCrypto.open(theirs.getOrPut(name) { RoomCrypto.derive(key, from, "from") }, sealed, head + slot.toByte()) ?: return null
        seen[name] = number
        return opened
    }

    fun forget() { key.fill(0); mine.fill(0); theirs.values.forEach { it.fill(0) }; theirs.clear(); seen.clear() }

    companion object { const val HEAD = 17 }
}

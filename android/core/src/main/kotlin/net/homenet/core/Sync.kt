package net.homenet.core

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 0xff) }

data class PairingCode(val household: Household, val hosts: List<String>)

/** The secret shared by the linked devices, and the keys made from it. See shared/protocol.md. */
class Household(secret: ByteArray) {
    val secret: ByteArray = secret.copyOf().also { require(it.size == 20) }
    val encKey = mac("homenet1 enc")
    val tag = mac("homenet1 tag").copyOf(8).hex()
    private fun mac(s: String) = Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(secret, "HmacSHA256")); doFinal(s.toByteArray()) }

    val code: String get() {
        val bits = secret.joinToString("") { (it.toInt() and 0xff).toString(2).padStart(8, '0') }
        return bits.chunked(5).map { ALPHABET[it.toInt(2)] }.joinToString("").chunked(4).joinToString("-")
    }
    fun pairingText(hosts: List<String>) = "$SCHEME${code.replace("-", "")}?h=${hosts.joinToString(",")}"

    companion object {
        private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        private const val SCHEME = "homenet1:"
        fun create() = Household(ByteArray(20).also { SecureRandom().nextBytes(it) })

        /** Accepts the QR text or the typed code. Null when it is neither. */
        fun parse(input: String): PairingCode? {
            var text = input.trim()
            if (text.startsWith(SCHEME, true)) text = text.substring(SCHEME.length)
            val hosts = text.substringAfter("?h=", "").split(',').filter { it.isNotEmpty() }
            val code = text.substringBefore("?h=").filter { it != '-' && !it.isWhitespace() }.uppercase(java.util.Locale.ROOT)
            if (code.length != 32 || code.any { it !in ALPHABET }) return null
            val bits = code.map { ALPHABET.indexOf(it).toString(2).padStart(5, '0') }.joinToString("")
            return PairingCode(Household(ByteArray(20) { bits.substring(it * 8, it * 8 + 8).toInt(2).toByte() }), hosts)
        }
    }
}

@Serializable
data class Message(
    val v: Int = 1, val from: String = "", val have: Map<String, Long> = emptyMap(),
    val devices: List<Device>? = null, val networks: List<Network>? = null, val prefs: List<Pref>? = null,
    /** device -> network -> [hour, rx, tx, rev] */
    val usage: Map<String, Map<String, List<List<Long>>>>? = null,
    val haveApps: Map<String, Long> = emptyMap(), val appNames: List<AppName>? = null,
    /** device -> network -> app -> [day, rx, tx, rev] */
    val apps: Map<String, Map<String, Map<String, List<List<Long>>>>>? = null,
)

object SyncCodec {
    const val HELLO_LIMIT = 64 * 1024
    const val FRAME_LIMIT = 64 * 1024 * 1024
    private const val JSON_LIMIT = 256L * 1024 * 1024
    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

    private fun cipher(mode: Int, h: Household, nonce: ByteArray, n: Int, first: ByteArray?) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, SecretKeySpec(h.encKey, "AES"), GCMParameterSpec(128, nonce))
        updateAAD("homenet1|$n|${first?.hex() ?: ""}".toByteArray())
    }

    fun seal(h: Household, m: Message, n: Int, first: ByteArray?): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(json.encodeToString(m).toByteArray()) }
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        return nonce + cipher(Cipher.ENCRYPT_MODE, h, nonce, n, first).doFinal(out.toByteArray())
    }

    fun open(h: Household, frame: ByteArray, n: Int, first: ByteArray?): Message {
        if (frame.size < 28) throw IOException("short frame")
        val plain = cipher(Cipher.DECRYPT_MODE, h, frame.copyOf(12), n, first).doFinal(frame, 12, frame.size - 12)
        val out = ByteArrayOutputStream()
        GZIPInputStream(ByteArrayInputStream(plain)).use { z ->
            val buf = ByteArray(65536)
            while (true) { val r = z.read(buf); if (r < 0) break; out.write(buf, 0, r); if (out.size() > JSON_LIMIT) throw IOException("message too large") }
        }
        val m = json.decodeFromString<Message>(out.toString("UTF-8"))
        if (m.v != 1) throw IOException("unsupported version ${m.v}")
        return m
    }

    fun write(o: OutputStream, frame: ByteArray) {
        val n = frame.size
        o.write(byteArrayOf((n shr 24).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte()) + frame); o.flush()
    }
    fun read(i: InputStream, limit: Int): ByteArray {
        val d = DataInputStream(i)
        val n = d.readInt()
        if (n < 28 || n > limit) throw IOException("bad frame length")
        return ByteArray(n).also { d.readFully(it) }
    }
}

/** One exchange, from either side. Returns the peer's device id. */
object SyncSession {
    private fun hello(s: Storage) = Message(from = s.deviceId, have = s.have(), haveApps = s.haveApps())
    private fun delta(s: Storage, peer: Message): Message {
        val m = hello(s); val have = peer.have; val known = peer.haveApps
        return m.copy(devices = s.devices(), networks = s.networks(), prefs = s.prefs(),
            usage = m.have.filter { (d, rev) -> rev > (have[d] ?: 0) }.mapValues { (d, _) ->
                s.usageAbove(d, have[d] ?: 0).groupBy({ it.network }, { listOf(it.hour, it.rx, it.tx, it.rev) })
            }, appNames = s.sharedAppNames(), apps = m.haveApps.filter { (d, rev) -> rev > (known[d] ?: 0) }.mapValues { (d, _) ->
                s.appsAbove(d, known[d] ?: 0).groupBy { it.network }.mapValues { n -> n.value.groupBy({ it.app }, { listOf(it.day, it.rx, it.tx, it.rev) }) }
            })
    }
    private fun apply(s: Storage, m: Message) {
        s.mergeApps(m.appNames.orEmpty(), sequence {
            for ((d, nets) in m.apps.orEmpty()) for ((n, apps) in nets) for ((a, rows) in apps) for (r in rows) yield(AppRow(d, n, a, r[0], r[1], r[2], r[3]))
        })
        s.merge(m.devices.orEmpty(), m.networks.orEmpty(), m.prefs.orEmpty(), sequence {
        for ((d, nets) in m.usage.orEmpty()) for ((n, rows) in nets) for (r in rows) yield(UsageRow(d, n, r[0], r[1], r[2], r[3]))
        })
    }

    fun connect(i: InputStream, o: OutputStream, s: Storage, h: Household): String {
        val f1 = SyncCodec.seal(h, hello(s), 1, null); val first = f1.copyOf(12)
        SyncCodec.write(o, f1)
        val reply = SyncCodec.open(h, SyncCodec.read(i, SyncCodec.FRAME_LIMIT), 2, first)
        apply(s, reply)
        SyncCodec.write(o, SyncCodec.seal(h, delta(s, reply), 3, first))
        SyncCodec.open(h, SyncCodec.read(i, SyncCodec.HELLO_LIMIT), 4, first)
        return reply.from
    }

    fun serve(i: InputStream, o: OutputStream, s: Storage, h: Household): String {
        val f1 = SyncCodec.read(i, SyncCodec.HELLO_LIMIT)
        val hi = SyncCodec.open(h, f1, 1, null); val first = f1.copyOf(12)
        SyncCodec.write(o, SyncCodec.seal(h, delta(s, hi), 2, first))
        apply(s, SyncCodec.open(h, SyncCodec.read(i, SyncCodec.FRAME_LIMIT), 3, first))
        SyncCodec.write(o, SyncCodec.seal(h, hello(s), 4, first))
        return hi.from
    }

    /** Usage never leaves the local network. */
    fun isLocal(a: InetAddress): Boolean =
        a.isLoopbackAddress || a.isLinkLocalAddress || a.isSiteLocalAddress || (a.address.size == 16 && (a.address[0].toInt() and 0xfe) == 0xfc)
}

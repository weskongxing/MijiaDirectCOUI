package com.mijiadirect.coui.core.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import com.mijiadirect.coui.core.model.LanDeviceEntry
import com.mijiadirect.coui.core.store.MijiaStore
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

object LanMiotClient {
    const val MIIO_PORT = 54321
    const val MIIO_MAGIC: Short = 0x2131
    private const val HELLO_TIMEOUT_MS = 220
    private const val RPC_TIMEOUT_MS = 260
    private const val SESSION_TTL_MS = 120_000L
    private const val MISS_COOLDOWN_MS = 45_000L
    private const val MAX_PACKET_LEN = 65_500

    private data class LanSession(
        val devIdBytes: ByteArray,
        val baseServerStamp: Long,
        val baseElapsedSec: Long,
        val createdAtMs: Long,
    )

    private val sessions = ConcurrentHashMap<String, LanSession>()
    private val missCooldownUntilMs = ConcurrentHashMap<String, Long>()
    private val rpcIdGen = AtomicInteger(1)

    @Volatile
    private var lastLanTransportCheckMs = 0L

    @Volatile
    private var lastLanTransportResult = false

    fun isRfc1918Ipv4(ip: String): Boolean {
        val parts = ip.trim().split('.')
        if (parts.size != 4) return false
        val nums = parts.map { it.toIntOrNull() ?: return false }
        if (nums.any { it !in 0..255 }) return false
        return nums[0] == 10 ||
            (nums[0] == 172 && nums[1] in 16..31) ||
            (nums[0] == 192 && nums[1] == 168)
    }

    fun isValidHexToken(token: String): Boolean {
        val t = token.trim()
        if (t.length != 32) return false
        if (!t.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return false
        if (t.all { it == '0' } || t.all { it == 'f' || it == 'F' }) return false
        return true
    }

    fun isLanEligibleDid(did: String): Boolean =
        did.isNotBlank() && !did.startsWith("blt.") && !did.startsWith("lumi.")

    fun hasActiveLocalLanTransport(context: Context): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (now - lastLanTransportCheckMs < 3000L) return lastLanTransportResult
        val ok = runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return@runCatching false
            val active = cm.activeNetwork ?: return@runCatching false
            val caps = cm.getNetworkCapabilities(active) ?: return@runCatching false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        }.getOrDefault(false)
        lastLanTransportResult = ok
        lastLanTransportCheckMs = now
        return ok
    }

    fun hexToBytes(hex: String): ByteArray {
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(hex[i * 2], 16)
            val lo = Character.digit(hex[i * 2 + 1], 16)
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }

    fun deriveAesKeyIv(tokenBytes: ByteArray): Pair<ByteArray, ByteArray> {
        val md5 = MessageDigest.getInstance("MD5")
        val key = md5.digest(tokenBytes)
        md5.reset()
        md5.update(key)
        md5.update(tokenBytes)
        val iv = md5.digest()
        return key to iv
    }

    fun buildEncryptedPacket(
        tokenBytes: ByteArray,
        devIdBytes: ByteArray,
        stamp: Long,
        jsonPayload: String,
    ): ByteArray {
        val (key, iv) = deriveAesKeyIv(tokenBytes)
        val plain = jsonPayload.toByteArray(Charsets.UTF_8) + byteArrayOf(0)
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        val ciphertext = cipher.doFinal(plain)
        val totalLen = 32 + ciphertext.size
        val header = ByteBuffer.allocate(16).order(ByteOrder.BIG_ENDIAN).apply {
            putShort(MIIO_MAGIC)
            putShort(totalLen.toShort())
            putInt(0)
            put(devIdBytes, 0, 4)
            putInt((stamp and 0xFFFFFFFFL).toInt())
        }.array()
        val md5 = MessageDigest.getInstance("MD5").apply {
            update(header)
            update(tokenBytes)
            update(ciphertext)
        }.digest()
        return ByteArray(totalLen).also { pkt ->
            System.arraycopy(header, 0, pkt, 0, 16)
            System.arraycopy(md5, 0, pkt, 16, 16)
            System.arraycopy(ciphertext, 0, pkt, 32, ciphertext.size)
        }
    }

    fun decryptPacket(tokenBytes: ByteArray, packet: ByteArray, length: Int = packet.size): String? {
        if (length <= 32 || length > MAX_PACKET_LEN) return null
        if (packet[0] != 0x21.toByte() || packet[1] != 0x31.toByte()) return null
        val declaredLen = ((packet[2].toInt() and 0xFF) shl 8) or (packet[3].toInt() and 0xFF)
        if (declaredLen != length || declaredLen <= 32) return null
        val ciphertextLen = declaredLen - 32
        val expectedMd5 = MessageDigest.getInstance("MD5").apply {
            update(packet, 0, 16)
            update(tokenBytes)
            update(packet, 32, ciphertextLen)
        }.digest()
        for (i in 0 until 16) {
            if (packet[16 + i] != expectedMd5[i]) return null
        }
        val (key, iv) = deriveAesKeyIv(tokenBytes)
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        val plain = cipher.doFinal(packet, 32, ciphertextLen)
        var end = plain.size
        while (end > 0 && plain[end - 1] == 0.toByte()) end--
        return String(plain, 0, end, Charsets.UTF_8)
    }

    private fun performHello(ip: String): LanSession? {
        val hello = ByteArray(32) { 0xFF.toByte() }.apply {
            this[0] = 0x21
            this[1] = 0x31
            this[2] = 0x00
            this[3] = 0x20
        }
        return runCatching {
            DatagramSocket().use { sock ->
                sock.soTimeout = HELLO_TIMEOUT_MS
                val addr = InetAddress.getByName(ip)
                sock.connect(addr, MIIO_PORT)
                sock.send(DatagramPacket(hello, hello.size, addr, MIIO_PORT))
                val buf = ByteArray(64)
                val resp = DatagramPacket(buf, buf.size)
                sock.receive(resp)
                if (resp.length < 32 || buf[0] != 0x21.toByte() || buf[1] != 0x31.toByte()) return@runCatching null
                val devId = buf.copyOfRange(8, 12)
                val stamp = ByteBuffer.wrap(buf, 12, 4).order(ByteOrder.BIG_ENDIAN).int.toLong() and 0xFFFFFFFFL
                LanSession(
                    devIdBytes = devId,
                    baseServerStamp = stamp,
                    baseElapsedSec = SystemClock.elapsedRealtime() / 1000L,
                    createdAtMs = SystemClock.elapsedRealtime(),
                )
            }
        }.getOrNull()
    }

    private fun nextRpcId(): Int {
        val id = rpcIdGen.incrementAndGet()
        return if (id > 2_000_000_000 || id <= 0) {
            rpcIdGen.set(1)
            1
        } else {
            id
        }
    }

    private fun executeRpc(
        context: Context,
        baseDid: String,
        method: String,
        params: Any,
    ): JSONObject? {
        if (!MijiaStore.isLanMiotEnabled(context)) return null
        if (!isLanEligibleDid(baseDid)) return null
        if (!hasActiveLocalLanTransport(context)) return null
        val now = SystemClock.elapsedRealtime()
        val cooldownUntil = missCooldownUntilMs[baseDid] ?: 0L
        if (now < cooldownUntil) return null

        val entry: LanDeviceEntry = MijiaStore.getLanDirectory(context)[baseDid] ?: return null
        if (!isRfc1918Ipv4(entry.ip) || !isValidHexToken(entry.token)) return null
        val tokenBytes = hexToBytes(entry.token)

        val cachedSession = sessions[baseDid]?.takeIf { now - it.createdAtMs <= SESSION_TTL_MS }
        val firstSession = cachedSession ?: performHello(entry.ip)?.also { sessions[baseDid] = it }
        if (firstSession == null) {
            missCooldownUntilMs[baseDid] = now + MISS_COOLDOWN_MS
            return null
        }

        val attempt1 = sendSingleRpc(entry.ip, tokenBytes, firstSession, method, params)
        if (attempt1 != null) return attempt1

        if (cachedSession != null && method == "get_properties") {
            sessions.remove(baseDid)
            val refreshed = performHello(entry.ip)?.also { sessions[baseDid] = it }
            if (refreshed != null) {
                val attempt2 = sendSingleRpc(entry.ip, tokenBytes, refreshed, method, params)
                if (attempt2 != null) return attempt2
            }
        }
        missCooldownUntilMs[baseDid] = SystemClock.elapsedRealtime() + MISS_COOLDOWN_MS
        return null
    }

    private fun sendSingleRpc(
        ip: String,
        tokenBytes: ByteArray,
        session: LanSession,
        method: String,
        params: Any,
    ): JSONObject? {
        val elapsedSec = SystemClock.elapsedRealtime() / 1000L
        val stamp = (session.baseServerStamp + (elapsedSec - session.baseElapsedSec).coerceAtLeast(0L) + 1L) and 0xFFFFFFFFL
        val rpcId = nextRpcId()
        val payload = JSONObject()
            .put("id", rpcId)
            .put("method", method)
            .put("params", params)
            .toString()
        val packet = buildEncryptedPacket(tokenBytes, session.devIdBytes, stamp, payload)
        return runCatching {
            DatagramSocket().use { sock ->
                sock.soTimeout = RPC_TIMEOUT_MS
                val addr = InetAddress.getByName(ip)
                sock.connect(addr, MIIO_PORT)
                sock.send(DatagramPacket(packet, packet.size, addr, MIIO_PORT))
                val buf = ByteArray(MAX_PACKET_LEN)
                val resp = DatagramPacket(buf, buf.size)
                sock.receive(resp)
                val plain = decryptPacket(tokenBytes, buf, resp.length) ?: return@runCatching null
                JSONObject(plain).takeIf { it.opt("id")?.toString() == rpcId.toString() }
            }
        }.getOrNull()
    }

    fun setProperty(context: Context, baseDid: String, siid: Int, piid: Int, value: Any): Boolean {
        val arr = JSONArray().put(
            JSONObject()
                .put("did", baseDid)
                .put("siid", siid)
                .put("piid", piid)
                .put("value", value),
        )
        val resp = executeRpc(context, baseDid, "set_properties", arr) ?: return false
        return MijiaCloudClient.propertyAck(resp, baseDid, siid, piid) == 0
    }

    fun callAction(context: Context, baseDid: String, siid: Int, aiid: Int, inArgs: List<Any> = emptyList()): Boolean {
        val obj = JSONObject()
            .put("did", baseDid)
            .put("siid", siid)
            .put("aiid", aiid)
            .put("in", JSONArray(inArgs))
        val resp = executeRpc(context, baseDid, "action", obj) ?: return false
        val result = resp.optJSONObject("result") ?: return false
        return result.optInt("code", -1) == 0
    }

    fun getProperties(
        context: Context,
        baseDid: String,
        specs: List<Pair<Int, Int>>,
    ): Map<String, Any>? {
        if (specs.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, Any>()
        for (chunk in specs.chunked(12)) {
            val arr = JSONArray()
            chunk.forEach { (siid, piid) ->
                arr.put(JSONObject().put("did", baseDid).put("siid", siid).put("piid", piid))
            }
            val resp = executeRpc(context, baseDid, "get_properties", arr) ?: return null
            val resArr = resp.optJSONArray("result") ?: return null
            for (i in 0 until resArr.length()) {
                val item = resArr.optJSONObject(i) ?: continue
                if (item.optInt("code", -1) == 0 && item.has("value") && !item.isNull("value")) {
                    out["${item.optInt("siid")}.${item.optInt("piid")}"] = item.get("value")
                }
            }
        }
        return out
    }

    fun clearCooldowns() {
        missCooldownUntilMs.clear()
        sessions.clear()
    }
}

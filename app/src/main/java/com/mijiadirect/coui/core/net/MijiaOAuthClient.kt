package com.mijiadirect.coui.core.net

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.provider.Settings
import com.mijiadirect.coui.core.model.MijiaAuthState
import com.mijiadirect.coui.core.store.MijiaStore
import com.mijiadirect.coui.engine.diag.TraceLogger
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

object MijiaOAuthClient {
    const val CLIENT_ID = "2882303761520251711"
    const val CLIENT_ID_LONG = 2882303761520251711L
    const val REDIRECT_URI = "http://homeassistant.local:8123"
    const val UA_PREFIX = "ha_xiaomi_home/0.4.5 Android client/"

    val SUPPORTED_REGIONS = listOf("cn", "de", "us", "sg", "ru", "i2")

    private val usedCodesLock = Any()
    private val usedAuthCodes = object : LinkedHashSet<String>() {
        override fun add(element: String): Boolean {
            val added = super.add(element)
            while (size > 64) {
                val first = iterator().next()
                remove(first)
            }
            return added
        }
    }

    private val refreshLock = Any()

    @SuppressLint("HardwareIds")
    fun resolveStableDeviceId(context: Context): String {
        val prefs = MijiaStore.prefs(context)
        val cached = prefs.getString(MijiaStore.KEY_DEVICE_ID, null)
        if (!cached.isNullOrBlank()) return cached
        val androidId = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty().trim()
        val devId = if (androidId.length >= 8 && !androidId.equals("9774d56d682e549c", ignoreCase = true)) {
            "ha." + sha256Hex("MijiaDirect-HwDev-v1:${androidId.lowercase(Locale.ROOT)}").take(32)
        } else {
            "ha." + UUID.randomUUID().toString().replace("-", "")
        }
        prefs.edit().putString(MijiaStore.KEY_DEVICE_ID, devId).apply()
        return devId
    }

    fun resolveCloudHost(region: String): String {
        val r = region.trim().lowercase(Locale.ROOT)
        return if (r.isBlank() || r == "cn") "ha.api.io.mi.com" else "$r.ha.api.io.mi.com"
    }

    fun resolveSceneHost(region: String): String {
        val r = region.trim().lowercase(Locale.ROOT)
        return if (r.isBlank() || r == "cn") "mico.api.mijia.tech" else "$r.mico.api.mijia.tech"
    }

    fun buildAuthorizeUrl(context: Context): String {
        val deviceId = resolveStableDeviceId(context)
        val state = sha1Hex("d=$deviceId")
        return "https://account.xiaomi.com/oauth2/authorize" +
            "?redirect_uri=${urlEncode(REDIRECT_URI)}" +
            "&client_id=$CLIENT_ID" +
            "&response_type=code" +
            "&device_id=${urlEncode(deviceId)}" +
            "&state=${urlEncode(state)}" +
            "&skip_confirm=false"
    }

    fun extractAuthCode(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isBlank()) return null
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            val code = runCatching { Uri.parse(trimmed).getQueryParameter("code") }.getOrNull()
            if (!code.isNullOrBlank()) return code.trim()
            val match = Regex("[?&]code=([^&#\\s]+)").find(trimmed)
            return match?.groupValues?.getOrNull(1)?.trim()
        }
        if (trimmed.contains("code=")) {
            val match = Regex("code=([^&#\\s]+)").find(trimmed)
            if (match != null) return match.groupValues[1].trim()
        }
        return if (trimmed.length >= 6 && !trimmed.contains(' ')) trimmed else null
    }

    fun exchangeAuthCode(context: Context, rawInput: String): Result<MijiaAuthState> {
        val code = extractAuthCode(rawInput)
            ?: return Result.failure(IllegalArgumentException("未能识别有效的授权回调 URL 或 code"))
        synchronized(usedCodesLock) {
            if (code in usedAuthCodes) {
                return Result.failure(IllegalStateException("该授权码已使用，请重新发起登录"))
            }
            usedAuthCodes.add(code)
        }
        val deviceId = resolveStableDeviceId(context)
        val prev = MijiaStore.getAuthState(context)
        val payload = JSONObject()
            .put("client_id", CLIENT_ID_LONG)
            .put("redirect_uri", REDIRECT_URI)
            .put("code", code)
            .put("device_id", deviceId)
            .toString()
        val tokenRes = requestOAuthToken(prev.cloudServer, deviceId, payload)
        return tokenRes.map { (accessToken, refreshToken, expiresAt) ->
            val nickname = fetchProfileNickname(deviceId, accessToken).orEmpty()
            val state = MijiaAuthState(
                accessToken = accessToken,
                refreshToken = refreshToken,
                expiresAtMillis = expiresAt,
                uid = prev.uid,
                nickname = nickname.ifBlank { prev.nickname },
                cloudServer = prev.cloudServer,
                lastError = "",
            )
            MijiaStore.saveAuthState(context, state)
            MijiaStore.prefs(context).edit().putBoolean(MijiaStore.KEY_FORCE_HOME_PROMPT, true).apply()
            TraceLogger.write("OAuth", "OAuth2 登录成功，nickname=${state.nickname}, server=${state.cloudServer}", context)
            state
        }.onFailure { err ->
            MijiaStore.setLastError(context, err.message ?: "授权失败")
            TraceLogger.write("OAuth", "OAuth2 换取令牌失败: ${err.message}", context)
        }
    }

    fun ensureValidAccessToken(context: Context, forceRefresh: Boolean = false): Result<MijiaAuthState> {
        synchronized(refreshLock) {
            val current = MijiaStore.getAuthState(context)
            if (!current.isAuthorized) {
                return Result.failure(IllegalStateException("尚未登录小米账号"))
            }
            val now = System.currentTimeMillis()
            if (!forceRefresh && current.expiresAtMillis > now + 300_000L) {
                return Result.success(current)
            }
            val deviceId = resolveStableDeviceId(context)
            val payload = JSONObject()
                .put("client_id", CLIENT_ID_LONG)
                .put("redirect_uri", REDIRECT_URI)
                .put("refresh_token", current.refreshToken)
                .toString()
            return requestOAuthToken(current.cloudServer, deviceId, payload)
                .map { (newAccess, newRefresh, expiresAt) ->
                    val updated = current.copy(
                        accessToken = newAccess,
                        refreshToken = newRefresh.ifBlank { current.refreshToken },
                        expiresAtMillis = expiresAt,
                        lastError = "",
                    )
                    MijiaStore.saveAuthState(context, updated)
                    TraceLogger.write("OAuth", "Token 自动续期成功", context)
                    updated
                }
                .onFailure { err ->
                    if (err is OAuthUnauthorizedException) {
                        MijiaStore.clearAuth(context, "米家授权已过期 (401)，请重新登录")
                    } else {
                        MijiaStore.setLastError(context, "续期失败：${err.message}")
                    }
                    TraceLogger.write("OAuth", "Token 续期失败: ${err.message}", context)
                }
        }
    }

    private class OAuthUnauthorizedException(msg: String) : RuntimeException(msg)

    private data class TokenTuple(val accessToken: String, val refreshToken: String, val expiresAtMs: Long)

    private fun requestOAuthToken(region: String, deviceId: String, dataJson: String): Result<TokenTuple> {
        return runCatching {
            val host = resolveCloudHost(region)
            val url = URL("https://$host/app/v2/ha/oauth/get_token?data=${urlEncode(dataJson)}")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 15_000
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                setRequestProperty("User-Agent", "$UA_PREFIX$deviceId")
            }
            try {
                val code = conn.responseCode
                val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                if (code == 401) throw OAuthUnauthorizedException("HTTP 401: $body")
                if (code !in 200..299) throw IllegalStateException("HTTP $code: $body")
                val obj = JSONObject(body)
                val apiCode = obj.optInt("code", 0)
                if (apiCode != 0) {
                    throw IllegalStateException(obj.optString("message").ifBlank { "OAuth 错误码 $apiCode" })
                }
                val result = obj.optJSONObject("result") ?: obj
                val accessToken = result.optString("access_token").ifBlank { obj.optString("access_token") }
                val refreshToken = result.optString("refresh_token").ifBlank { obj.optString("refresh_token") }
                val expiresIn = result.optLong("expires_in", obj.optLong("expires_in", 7200L)).coerceAtLeast(300L)
                if (accessToken.isBlank()) throw IllegalStateException("未返回 access_token")
                TokenTuple(accessToken, refreshToken, System.currentTimeMillis() + expiresIn * 1000L)
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun fetchProfileNickname(deviceId: String, accessToken: String): String? {
        return runCatching {
            val url = URL("https://open.account.xiaomi.com/user/profile?clientId=$CLIENT_ID&token=${urlEncode(accessToken)}")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                setRequestProperty("User-Agent", "$UA_PREFIX$deviceId")
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching null
                val obj = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                if (obj.optInt("code", -1) != 0) return@runCatching null
                obj.optJSONObject("data")?.optString("miliaoNick")?.takeIf { it.isNotBlank() }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private fun urlEncode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun sha256Hex(text: String): String = digestHex("SHA-256", text)
    private fun sha1Hex(text: String): String = digestHex("SHA-1", text)

    private fun digestHex(alg: String, text: String): String {
        val bytes = MessageDigest.getInstance(alg).digest(text.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}

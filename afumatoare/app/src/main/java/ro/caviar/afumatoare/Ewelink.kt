package ro.caviar.afumatoare

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class EwelinkException(val code: Int, message: String) : IOException(message)

data class DeviceInfo(val id: String, val name: String, val online: Boolean, val temp: Double?, val switchOn: Boolean?)

data class DeviceStatus(val temp: Double?, val switchOn: Boolean?)

/**
 * Client minimal pentru eWeLink Open API v2 (CoolKit), cu autentificare OAuth 2.0.
 * Documentație: https://coolkit-technologies.github.io/eWeLink-API/#/en/OAuth2.0
 * Limite cont gratuit: minim 500 ms între apeluri, max 300 apeluri / 5 minute, 50.000 / lună.
 */
class Ewelink(private val ctx: Context) {

    private val appId get() = Prefs.appId(ctx)
    private val appSecret get() = Prefs.appSecret(ctx)

    companion object {
        fun host(region: String): String = when (region) {
            "cn" -> "https://cn-apia.coolkit.cn"
            "as" -> "https://as-apia.coolkit.cc"
            "us" -> "https://us-apia.coolkit.cc"
            else -> "https://eu-apia.coolkit.cc"
        }

        fun hmac(secret: String, message: String): String {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
            return Base64.encodeToString(mac.doFinal(message.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        }

        fun nonce(): String {
            val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
            return (1..8).map { chars.random() }.joinToString("")
        }

        /** Adresa paginii de autorizare eWeLink (login cu contul tău eWeLink). */
        fun authUrl(appId: String, appSecret: String, redirectUrl: String): String {
            val seq = System.currentTimeMillis().toString()
            val sign = hmac(appSecret, "${appId}_$seq")
            fun e(s: String) = URLEncoder.encode(s, "UTF-8")
            return "https://c2ccdn.coolkit.cc/oauth/index.html" +
                "?clientId=${e(appId)}&seq=$seq&authorization=${e(sign)}" +
                "&redirectUrl=${e(redirectUrl)}&grantType=authorization_code" +
                "&state=afumatoare&nonce=${nonce()}&showQRCode=false"
        }

        /** Temperatura poate veni ca număr, ca text ("58.4") sau "unavailable". */
        fun parseTemp(v: Any?): Double? = when (v) {
            null -> null
            is Number -> v.toDouble()
            is String -> v.trim().toDoubleOrNull()
            else -> null
        }?.takeIf { it > -100 && it < 400 }

        fun parseSwitch(params: JSONObject): Boolean? {
            if (params.has("switch")) return params.optString("switch") == "on"
            val sw = params.optJSONArray("switches") ?: return null
            if (sw.length() == 0) return null
            return sw.getJSONObject(0).optString("switch") == "on"
        }
    }

    // ---------------------------------------------------------------- HTTP

    private fun request(method: String, path: String, body: JSONObject?, signed: Boolean): JSONObject {
        val region = Prefs.region(ctx)
        val url = URL(host(region) + path)
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 15000
        conn.readTimeout = 20000
        conn.setRequestProperty("X-CK-Appid", appId)
        conn.setRequestProperty("X-CK-Nonce", nonce())
        val bodyStr = body?.toString()
        if (signed) {
            // înainte de login: semnătura HMAC a corpului JSON
            conn.setRequestProperty("Authorization", "Sign " + hmac(appSecret, bodyStr ?: ""))
        } else {
            conn.setRequestProperty("Authorization", "Bearer " + Prefs.accessToken(ctx))
        }
        if (bodyStr != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.outputStream.use { it.write(bodyStr.toByteArray(Charsets.UTF_8)) }
        }
        val status = conn.responseCode
        val stream = if (status in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
        val text = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        conn.disconnect()
        if (status !in 200..299) throw EwelinkException(status, "HTTP $status: ${text.take(200)}")
        val json = JSONObject(text)
        val err = json.optInt("error", 0)
        if (err != 0) throw EwelinkException(err, "eWeLink eroare $err: ${json.optString("msg")}")
        return json.optJSONObject("data") ?: JSONObject()
    }

    /** Rulează un apel cu token; dacă tokenul a expirat, îl reîmprospătează o dată și reîncearcă. */
    private fun authed(method: String, path: String, body: JSONObject? = null): JSONObject {
        if (Prefs.atExpires(ctx) in 1 until System.currentTimeMillis() + 24 * 3600_000L) {
            try { refresh() } catch (_: Exception) { }
        }
        return try {
            request(method, path, body, signed = false)
        } catch (e: EwelinkException) {
            if (e.code == 401 || e.code == 402) {
                refresh()
                request(method, path, body, signed = false)
            } else throw e
        }
    }

    // ---------------------------------------------------------------- Login

    /** Schimbă codul primit după login pe token-uri. [region] vine din pagina de redirect. */
    fun exchangeCode(code: String, region: String) {
        Prefs.p(ctx).edit().putString("region", region).apply()
        val body = JSONObject()
            .put("code", code)
            .put("redirectUrl", Prefs.redirectUrl(ctx))
            .put("grantType", "authorization_code")
        val d = request("POST", "/v2/user/oauth/token", body, signed = true)
        Prefs.saveTokens(ctx, d.getString("accessToken"), d.getString("refreshToken"), d.optLong("atExpiredTime", 0L))
    }

    fun refresh() {
        val rt = Prefs.refreshToken(ctx)
        if (rt.isEmpty()) throw EwelinkException(401, "Nu ești conectat la eWeLink")
        val body = JSONObject().put("rt", rt)
        val d = try {
            request("POST", "/v2/user/refresh", body, signed = false)
        } catch (e: EwelinkException) {
            request("POST", "/v2/user/refresh", body, signed = true)
        }
        // tokenul nou e valabil 30 de zile
        Prefs.saveTokens(ctx, d.getString("at"), d.getString("rt"), System.currentTimeMillis() + 29L * 24 * 3600_000L)
    }

    // ---------------------------------------------------------------- Dispozitive

    fun listDevices(): List<DeviceInfo> {
        val d = authed("GET", "/v2/device/thing?num=0")
        val list = d.optJSONArray("thingList") ?: return emptyList()
        val out = mutableListOf<DeviceInfo>()
        for (i in 0 until list.length()) {
            val item = list.getJSONObject(i)
            if (item.optInt("itemType") == 3) continue // grup
            val data = item.optJSONObject("itemData") ?: continue
            val params = data.optJSONObject("params") ?: JSONObject()
            out += DeviceInfo(
                id = data.optString("deviceid"),
                name = data.optString("name"),
                online = data.optBoolean("online", true),
                temp = parseTemp(params.opt("currentTemperature")),
                switchOn = parseSwitch(params)
            )
        }
        return out
    }

    fun status(deviceId: String): DeviceStatus {
        val q = URLEncoder.encode("switch|switches|currentTemperature", "UTF-8")
        val d = authed("GET", "/v2/device/thing/status?type=1&id=${URLEncoder.encode(deviceId, "UTF-8")}&params=$q")
        val params = d.optJSONObject("params") ?: JSONObject()
        return DeviceStatus(parseTemp(params.opt("currentTemperature")), parseSwitch(params))
    }

    /** Toți parametrii dispozitivului (inclusiv regulile Auto). */
    fun params(deviceId: String): JSONObject {
        val d = authed("GET", "/v2/device/thing/status?type=1&id=${URLEncoder.encode(deviceId, "UTF-8")}")
        return d.optJSONObject("params") ?: JSONObject()
    }

    fun setParams(deviceId: String, params: JSONObject) {
        authed("POST", "/v2/device/thing/status", JSONObject().put("type", 1).put("id", deviceId).put("params", params))
    }

    fun setSwitch(deviceId: String, on: Boolean) {
        val body = JSONObject()
            .put("type", 1)
            .put("id", deviceId)
            .put("params", JSONObject().put("switch", if (on) "on" else "off"))
        authed("POST", "/v2/device/thing/status", body)
    }
}

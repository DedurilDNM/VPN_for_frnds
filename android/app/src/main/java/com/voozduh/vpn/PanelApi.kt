package com.voozduh.vpn

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

class ApiException(val code: Int, message: String) : IOException(message)

data class LoginResult(val token: String, val profile: Profile, val adminToken: String? = null)

/** Пользователь в админке приложения. */
data class AdminUser(
    val id: Int,
    val username: String,
    val enabled: Boolean,
    val active: Boolean,
    val expiresAt: Long?,
    val note: String,
    val trafficMonth: Long = 0,   // байт за текущий месяц
    val trafficTotal: Long = 0,   // байт за всё время
) {
    companion object {
        fun fromJson(o: JSONObject) = AdminUser(
            id = o.getInt("id"),
            username = o.getString("username"),
            enabled = o.getBoolean("enabled"),
            active = o.getBoolean("active"),
            expiresAt = if (o.isNull("expires_at")) null else o.getLong("expires_at"),
            note = o.optString("note", ""),
            trafficMonth = o.optLong("traffic_month", 0),
            trafficTotal = o.optLong("traffic_total", 0),
        )
    }
}

/** Список пользователей + трафик всего сервера (включая удалённых). */
data class AdminOverview(val users: List<AdminUser>, val trafficMonth: Long, val trafficTotal: Long)

/** Результат действия админа: пользователь и (если выдан) новый пароль. */
data class AdminResult(val user: AdminUser?, val password: String?)

/** Клиент API панели. code = 0 — сетевая ошибка. */
class PanelApi(baseUrl: String, private val timeoutMs: Int = 15_000) {
    val baseUrl: String = normalizeUrl(baseUrl)

    fun login(username: String, password: String): LoginResult {
        val body = JSONObject().put("username", username).put("password", password).toString()
        val o = request("POST", "/api/login", body = body)
        return parse {
            LoginResult(
                token = o.getString("token"),
                profile = Profile.fromJson(o.getJSONObject("profile")),
                adminToken = if (o.optBoolean("admin", false)) o.getString("admin_token") else null,
            )
        }
    }

    // ---------- админка ----------
    fun adminOverview(adminToken: String): AdminOverview =
        request("GET", "/api/admin/users", token = adminToken).let { o ->
            parse {
                val a = o.getJSONArray("users")
                val t = o.optJSONObject("traffic")
                AdminOverview(
                    users = (0 until a.length()).map { AdminUser.fromJson(a.getJSONObject(it)) },
                    trafficMonth = t?.optLong("month", 0) ?: 0,
                    trafficTotal = t?.optLong("total", 0) ?: 0,
                )
            }
        }

    fun adminUsers(adminToken: String): List<AdminUser> = adminOverview(adminToken).users

    fun adminCreate(adminToken: String, username: String, password: String, days: Int?, note: String): AdminResult {
        val body = JSONObject().put("username", username).put("password", password)
            .put("days", days ?: JSONObject.NULL).put("note", note)
        return adminResult(request("POST", "/api/admin/users", body.toString(), adminToken))
    }

    fun adminToggle(adminToken: String, id: Int) = adminResult(request("POST", "/api/admin/users/$id/toggle", "{}", adminToken))

    fun adminPassword(adminToken: String, id: Int, password: String = "") =
        adminResult(request("POST", "/api/admin/users/$id/password", JSONObject().put("password", password).toString(), adminToken))

    fun adminExpiry(adminToken: String, id: Int, days: Int?) =
        adminResult(request("POST", "/api/admin/users/$id/expiry",
            JSONObject().put("days", days ?: JSONObject.NULL).toString(), adminToken))

    fun adminRotate(adminToken: String, id: Int) = adminResult(request("POST", "/api/admin/users/$id/rotate", "{}", adminToken))

    fun adminDelete(adminToken: String, id: Int) {
        request("DELETE", "/api/admin/users/$id", token = adminToken)
    }

    private fun adminResult(o: JSONObject) = parse {
        AdminResult(
            user = o.optJSONObject("user")?.let { AdminUser.fromJson(it) },
            password = if (o.has("password")) o.getString("password") else null,
        )
    }

    fun profile(token: String): Profile =
        request("GET", "/api/profile", token = token).let { parse { Profile.fromJson(it) } }

    private inline fun <T> parse(block: () -> T): T = try {
        block()
    } catch (e: org.json.JSONException) {
        throw ApiException(0, "Неожиданный ответ сервера")
    }

    private fun request(method: String, path: String, body: String? = null, token: String? = null): JSONObject {
        val conn = try {
            URL(baseUrl + path).openConnection() as HttpURLConnection
        } catch (e: Exception) {
            throw ApiException(0, "Неверный адрес сервера")
        }
        try {
            conn.requestMethod = method
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.setRequestProperty("Accept", "application/json")
            token?.let { conn.setRequestProperty("Authorization", "Bearer $it") }
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val msg = runCatching { JSONObject(text).getString("error") }.getOrNull()
                    ?: "Ошибка сервера ($code)"
                throw ApiException(code, msg)
            }
            return try {
                JSONObject(text)
            } catch (e: Exception) {
                throw ApiException(code, "Неожиданный ответ сервера")
            }
        } catch (e: ApiException) {
            throw e
        } catch (e: IOException) {
            throw ApiException(0, "Нет связи с сервером")
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        fun normalizeUrl(input: String): String {
            var u = input.trim().trimEnd('/')
            if (u.isEmpty()) return u
            if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://$u"
            return u
        }
    }
}

/** voozduh://import?server=https://...&token=... */
data class ImportLink(val server: String, val token: String) {
    val host: String get() = URI(server).host.orEmpty()

    /** Ссылку может прислать кто угодно: без подтверждения — только на уже известный сервер. */
    fun needsConfirmation(trusted: String): Boolean {
        val t = PanelApi.normalizeUrl(trusted)
        return t.isEmpty() || runCatching { URI(t).host }.getOrNull()?.equals(host, ignoreCase = true) != true
    }

    companion object {
        fun parse(link: String?): ImportLink? {
            if (link == null) return null
            val uri = runCatching { URI(link) }.getOrNull() ?: return null
            if (uri.scheme != "voozduh" || uri.host != "import") return null
            val params = (uri.rawQuery ?: return null).split("&").mapNotNull {
                val i = it.indexOf('=')
                if (i <= 0) null else it.substring(0, i) to java.net.URLDecoder.decode(it.substring(i + 1), "UTF-8")
            }.toMap()
            val server = params["server"]?.takeIf { it.startsWith("https://") && runCatching { URI(it).host }.getOrNull() != null }
                ?: return null
            val token = params["token"]?.takeIf { it.isNotBlank() } ?: return null
            return ImportLink(server, token)
        }
    }
}

package com.voozduh.vpn

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/** [limitDevices] не пуст — вход отклонён: все места устройств заняты (код device_limit). */
class ApiException(val code: Int, message: String, val limitDevices: List<LimitDevice> = emptyList()) : IOException(message) {
    val isDeviceLimit get() = limitDevices.isNotEmpty()
}

/** Занятое место: «Телефон · Pixel 7», когда последний раз было на связи (unix, сек). */
data class LimitDevice(val name: String, val lastSeen: Long)

data class LoginResult(val token: String, val profile: Profile, val adminToken: String? = null)

/** Устройство пользователя (свой ключ VLESS). */
data class AdminDevice(val id: Int, val platform: String, val name: String, val lastSeen: Long, val linkUrl: String = "") {
    val isLink get() = platform == "link"
}

/** Выданная ссылка-подписка для устройства. */
data class LinkResult(val user: AdminUser?, val name: String, val url: String)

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
    val trusted: Boolean = false, // ссылки для iPhone (Happ/v2RayTun) и без лимита устройств
    val devices: Int = 0,         // сколько устройств сейчас
    val maxDevices: Int = 2,      // лимит устройств
    val deviceList: List<AdminDevice> = emptyList(),
    val monthlyGb: Int? = null,     // лимит ГБ в месяц
    val quotaExceeded: Boolean = false,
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
            trusted = o.optBoolean("trusted", false),
            devices = o.optInt("devices", 0),
            maxDevices = o.optInt("max_devices", 2),
            deviceList = o.optJSONArray("device_list")?.let { a ->
                (0 until a.length()).map { i ->
                    a.getJSONObject(i).let { d ->
                        AdminDevice(d.getInt("id"), d.optString("platform"), d.optString("name"), d.optLong("last_seen"),
                            d.optString("link_url", ""))
                    }
                }
            } ?: emptyList(),
            monthlyGb = if (o.isNull("monthly_gb") || !o.has("monthly_gb")) null else o.getInt("monthly_gb"),
            quotaExceeded = o.optBoolean("quota_exceeded", false),
        )
    }
}

/** Список пользователей + трафик всего сервера (включая удалённых). */
data class AdminOverview(val users: List<AdminUser>, val trafficMonth: Long, val trafficTotal: Long)

/** Версия APK, загруженного админом в панель. */
data class AppVersion(val code: Int, val name: String, val size: Long, val sha256: String, val signature: String = "")

/** Результат действия админа: пользователь и (если выдан) новый пароль. */
data class AdminResult(val user: AdminUser?, val password: String?)

/** Клиент API панели. code = 0 — сетевая ошибка. */
class PanelApi(baseUrl: String, private val timeoutMs: Int = 15_000) {
    val baseUrl: String = normalizeUrl(baseUrl)

    fun login(username: String, password: String, deviceId: String = "", platform: String = "", deviceName: String = ""): LoginResult {
        val body = JSONObject().put("username", username).put("password", password)
            .put("device_id", deviceId).put("platform", platform).put("device_name", deviceName).toString()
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

    /** Новый токен админа (срок заново 30 дней); 401 — пароль админа сменили, прав больше нет. */
    fun adminRenew(adminToken: String): String =
        request("POST", "/api/admin/renew", "{}", adminToken).let { o -> parse { o.getString("admin_token") } }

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

    fun adminDevices(adminToken: String, id: Int, max: Int) =
        adminResult(request("POST", "/api/admin/users/$id/devices", JSONObject().put("max", max).toString(), adminToken))

    fun adminQuota(adminToken: String, id: Int, gb: Int?) =
        adminResult(request("POST", "/api/admin/users/$id/quota", JSONObject().put("gb", gb ?: JSONObject.NULL).toString(), adminToken))

    fun adminCreateLink(adminToken: String, id: Int, name: String): LinkResult {
        val o = request("POST", "/api/admin/users/$id/links", JSONObject().put("name", name).toString(), adminToken)
        return parse {
            val l = o.getJSONObject("link")
            LinkResult(o.optJSONObject("user")?.let { AdminUser.fromJson(it) }, l.getString("name"), l.getString("url"))
        }
    }

    fun adminDeleteDevice(adminToken: String, id: Int, deviceId: Int) =
        adminResult(request("DELETE", "/api/admin/users/$id/devices/$deviceId", token = adminToken))

    fun adminTrusted(adminToken: String, id: Int) = adminResult(request("POST", "/api/admin/users/$id/trusted", "{}", adminToken))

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

    // ---------- обновление приложения ----------
    /** Версия приложения на сервере (android — APK, windows — установщик); null — админ ещё не загрузил. */
    fun appVersion(token: String, platform: String = "android"): AppVersion? = try {
        val q = if (platform == "android") "" else "?platform=$platform"
        request("GET", "/api/app/version$q", token = token).let { o ->
            parse {
                AppVersion(o.getInt("version_code"), o.getString("version_name"), o.getLong("size"), o.getString("sha256"),
                    o.optString("signature", ""))
            }
        }
    } catch (e: ApiException) {
        if (e.code == 404) null else throw e
    }

    /** Скачивает APK в [dest] и сверяет SHA-256. onProgress — доля 0..1. */
    fun downloadApk(token: String, v: AppVersion, dest: java.io.File, onProgress: (Float) -> Unit) =
        download("/api/app.apk", token, v, dest, onProgress)

    /** Установщик для Windows. */
    fun downloadWindows(token: String, v: AppVersion, dest: java.io.File, onProgress: (Float) -> Unit) =
        download("/api/app/windows.exe", token, v, dest, onProgress)

    private fun download(path: String, token: String, v: AppVersion, dest: java.io.File, onProgress: (Float) -> Unit) {
        val conn = URL(baseUrl + path).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = timeoutMs
            conn.readTimeout = 60_000
            conn.setRequestProperty("Authorization", "Bearer $token")
            val code = conn.responseCode
            if (code !in 200..299) throw ApiException(code, "Не удалось скачать обновление ($code)")
            val md = java.security.MessageDigest.getInstance("SHA-256")
            dest.parentFile?.mkdirs()
            var done = 0L
            conn.inputStream.use { input ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        md.update(buf, 0, n)
                        done += n
                        if (v.size > 0) onProgress((done.toFloat() / v.size).coerceAtMost(1f))
                    }
                }
            }
            val hex = md.digest().joinToString("") { "%02x".format(it) }
            if (!hex.equals(v.sha256, ignoreCase = true)) {
                dest.delete()
                throw ApiException(0, "Файл обновления повреждён, попробуй ещё раз")
            }
        } catch (e: ApiException) {
            throw e
        } catch (e: IOException) {
            dest.delete()
            throw ApiException(0, "Нет связи с сервером")
        } finally {
            conn.disconnect()
        }
    }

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
                val o = runCatching { JSONObject(text) }.getOrNull()
                val msg = o?.optString("error")?.takeIf { it.isNotEmpty() } ?: "Ошибка сервера ($code)"
                val devices = if (o?.optString("code") == "device_limit") o.optJSONArray("devices")?.let { a ->
                    (0 until a.length()).map { a.getJSONObject(it) }.map { LimitDevice(it.optString("name"), it.optLong("last_seen")) }
                }.orEmpty().ifEmpty { listOf(LimitDevice("Устройство", 0)) } else emptyList()
                throw ApiException(code, msg, devices)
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

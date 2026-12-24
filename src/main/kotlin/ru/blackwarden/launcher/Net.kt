package ru.blackwarden.launcher

import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

object Net {

    /** GET с ручным прохождением редиректов. Бросает исключение при ошибке. */
    fun httpGet(urlIn: String): String {
        var url = urlIn
        for (i in 0 until 5) {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 5000
            conn.readTimeout = 5000
            val code = conn.responseCode
            if (code == 301 || code == 302 || code == 307 || code == 308) {
                var loc = conn.getHeaderField("Location")
                    ?: throw Exception("редирект без Location")
                if (!loc.startsWith("http")) loc = URL(URL(url), loc).toString()
                url = loc
                conn.disconnect()
                continue
            }
            check(code == 200) { "HTTP $code ($url)" }
            val sb = StringBuilder()
            InputStreamReader(conn.inputStream, StandardCharsets.UTF_8).use { r ->
                while (true) {
                    val c = r.read()
                    if (c == -1) break
                    sb.append(c.toChar())
                }
            }
            return sb.toString()
        }
        throw Exception("слишком много редиректов")
    }

    /** GET без исключений: вернёт null при любой ошибке. */
    fun httpGetSafe(url: String): String? = try { httpGet(url) } catch (e: Exception) { null }

    /** POST с form-параметрами (application/x-www-form-urlencoded). Вернёт null при ошибке. */
    fun httpPostForm(urlStr: String, params: Map<String, String>): String? {
        return try {
            val conn = URL(urlStr).openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            conn.connectTimeout = 10000
            conn.readTimeout = 10000
            val body = params.entries.joinToString("&") {
                URLEncoder.encode(it.key, "UTF-8") + "=" + URLEncoder.encode(it.value, "UTF-8")
            }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode in 200..299)
                InputStreamReader(conn.inputStream, StandardCharsets.UTF_8).use { r -> r.readText() }
            else null
        } catch (e: Exception) { null }
    }

    /** Скачивает файл с заменой. */
    fun download(url: String, to: Path) {
        Files.createDirectories(to.parent)
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 10000
        conn.readTimeout = 30000
        check(conn.responseCode == 200) { "HTTP ${conn.responseCode} при скачивании $url" }
        conn.inputStream.use { Files.copy(it, to, StandardCopyOption.REPLACE_EXISTING) }
    }

    /** Скачивает, если файла нет или он пустой. */
    fun downloadIfAbsent(url: String, target: Path) {
        if (Files.exists(target) && Files.size(target) > 0) return
        download(url, target)
    }

    /** Скачивает с проверкой размера (как downloadVerified из Java). */
    fun downloadVerified(url: String, target: Path, expectedSize: Long) {
        if (expectedSize > 0 && Files.exists(target) && Files.size(target) == expectedSize) return
        if (expectedSize <= 0 && Files.exists(target) && Files.size(target) > 0) return
        download(url, target)
        check(expectedSize <= 0 || Files.size(target) == expectedSize) {
            "Размер не совпал после скачивания: $target — ожидалось $expectedSize, получено ${Files.size(target)}"
        }
    }
}

package ru.blackwarden.launcher

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.io.InputStream

object UpdateChecker {

    data class Info(
        val version: String, val title: String, val description: String,
        val fileUrl: String, val size: Long, val date: String
    )

    data class Announce(
    val version: String, val title: String, val description: String, val whenText: String
    )



    /** Адрес папки лаунчера на сайте BlackWarden. */
    const val SITE = "https://blackwarden.ru/launcher-site"

    /** Последний релиз с файлом. Нет сети или файла — вернёт null, это не ошибка. */
    fun fetchLatest(): Info? {
        val root = readUpdatesJson() ?: return null
        if (!root.has("latest") || root.get("latest").isJsonNull) return null
        return try {
            val o = root.getAsJsonObject("latest")
            Info(
                o.get("version").asString,
                if (o.has("title")) o.get("title").asString else "Обновление",
                if (o.has("description")) o.get("description").asString else "",
                "$SITE/${o.get("file").asString}",
                if (o.has("size")) o.get("size").asLong else 0,
                if (o.has("date")) o.get("date").asString else ""
            )
        } catch (e: Exception) {
            null
        }
    }

    /** Объявление о будущей версии: то, что админ опубликовал без файла. */
    fun fetchAnnounce(): Announce? {
        val root = readUpdatesJson() ?: return null
        if (!root.has("announce") || root.get("announce").isJsonNull) return null
        return try {
            val o = root.getAsJsonObject("announce")
            Announce(
                if (o.has("version")) o.get("version").asString else "",
                if (o.has("title")) o.get("title").asString else "Обновление в разработке",
                if (o.has("description")) o.get("description").asString else "",
                if (o.has("when")) o.get("when").asString else "дата не указана"
            )
        } catch (e: Exception) {
            null
        }
    }

    private fun readUpdatesJson(): JsonObject? {
        return try {
            val c = URL("$SITE/updates.json").openConnection() as HttpURLConnection
            c.connectTimeout = 5000
            c.readTimeout = 5000
            if (c.responseCode != 200) return null
            c.inputStream.use {
                JsonParser.parseString(it.readBytes().toString(StandardCharsets.UTF_8)).asJsonObject
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Сравнение версий по числам через точку: 1.1.0 > 1.0.0, 1.0.10 > 1.0.9. */
    fun isNewer(verNew: String, verOld: String): Boolean {
        return try {
            val a = verNew.split(".")
            val b = verOld.split(".")
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = if (i < a.size) a[i].trim().toInt() else 0
                val y = if (i < b.size) b[i].trim().toInt() else 0
                if (x != y) return x > y
            }
            false
        } catch (e: NumberFormatException) {
            false
        }
    }

    /** Скачивает файл обновления в «Загрузки» пользователя, возвращает путь. */
    fun download(info: Info): Path {
        val dir = Paths.get(System.getProperty("user.home"), "Downloads")
        Files.createDirectories(dir)
        val name = info.fileUrl.substring(info.fileUrl.lastIndexOf('/') + 1)
        val target = dir.resolve(name)
        Net.download(info.fileUrl, target)
        return target
    }
}

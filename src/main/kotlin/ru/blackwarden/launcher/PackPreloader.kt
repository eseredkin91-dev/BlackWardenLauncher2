package ru.blackwarden.launcher

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

object PackPreloader {

    private const val PACK_URL = "https://model.blackwarden.ru/model/resource-pack.zip"
    private const val SHA_URL = "https://model.blackwarden.ru/model/pack.sha1"

    /** Готовит пак в кэше игры. Вызывается перед запуском Minecraft (и можно при старте лаунчера). */
    fun preload(gameDir: Path) {
        try {
            var sha = Net.httpGetSafe(SHA_URL)
            if (sha == null || sha.length != 40) {
                println("[pack] не получил pack.sha1 с сайта — пропускаю")
                return
            }
            sha = sha.trim().lowercase()

            val downloads = gameDir.resolve("downloads").toFile()
            if (!downloads.isDirectory) downloads.mkdirs()

            val target = File(downloads, sha) // имя файла = хеш, без расширения

            if (target.isFile && target.length() > 0 && sha1(target) == sha) {
                println("[pack] пак уже в кэше: $sha")
                return
            }

            println("[pack] качаю ресурс-пак…")
            val tmp = File(downloads, "$sha.tmp")
            val c = URL(PACK_URL).openConnection() as HttpURLConnection
            c.connectTimeout = 10000
            c.readTimeout = 120000
            if (c.responseCode != 200) {
                println("[pack] HTTP ${c.responseCode} при скачивании пака")
                return
            }
            c.inputStream.use { Files.copy(it, tmp.toPath(), StandardCopyOption.REPLACE_EXISTING) }

            if (sha1(tmp) != sha) {
                tmp.delete()
                println("[pack] хеш не совпал — попробую в следующий раз")
                return
            }

            Files.move(tmp.toPath(), target.toPath(),
                StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            println("[pack] пак готов в кэше: ${target.name}")
        } catch (e: Exception) {
            println("[pack] ошибка: ${e.message}")
        }
    }

    private fun sha1(f: File): String {
        return try {
            val md = MessageDigest.getInstance("SHA-1")
            Files.newInputStream(f.toPath()).use { input ->
                val buf = ByteArray(8192)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
            }
            md.digest().joinToString("") { String.format("%02x", it) }
        } catch (e: Exception) { "" }
    }
}

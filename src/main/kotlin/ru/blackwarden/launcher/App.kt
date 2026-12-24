package ru.blackwarden.launcher

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

object App {
    const val LAUNCHER_VERSION = "1.2.0"

    val NEWS_URL    = "https://blackwarden.ru/launcher-site/news.json"
    val STATUS_URL  = "https://blackwarden.ru/launcher-site/status.php"
    val CHECK_URL   = "https://login.blackwarden.ru/check-account.php"
    val REGISTER_URL = "https://login.blackwarden.ru/register"
    val PROFILE_URL = "https://blackwarden.ru/profile"
    val LOGIN_URL   = "https://login.blackwarden.ru/check-login.php"
    val PROFILE_API_URL = "https://login.blackwarden.ru/profile-api.php"

    val SERVER_IP   = "mc.blackwarden.ru"
    val SERVER_PORT = 25695

    val VERSIONS = listOf("1.16.5", "1.20.1", "1.21.5")

    val APP_DIR: Path by lazy {
        when (GameLauncher.osName()) {
            "osx" -> Paths.get(System.getProperty("user.home"),
                "Library", "Application Support", "BlackWarden")
            "linux" -> Paths.get(System.getProperty("user.home"), ".config", "BlackWarden")
            else -> {
                val appdata = System.getenv("APPDATA")
                val base = if (!appdata.isNullOrBlank()) Paths.get(appdata)
                else Paths.get(System.getProperty("user.home"))
                base.resolve("BlackWarden")
            }
        }
    }
    val VERSION_FILE: Path get() = APP_DIR.resolve("version.txt")
    val CACHE_DIR: Path get() = APP_DIR.resolve("cache")
    val ACCOUNT_FILE: Path get() = APP_DIR.resolve("account.json")

    fun currentVersion(): String {
        return try {
            if (Files.exists(VERSION_FILE))
                String(Files.readAllBytes(VERSION_FILE), StandardCharsets.UTF_8).trim()
            else LAUNCHER_VERSION
        } catch (e: Exception) {
            LAUNCHER_VERSION
        }
    }

    fun loadAccountNick(): String {
        return try {
            if (Files.exists(ACCOUNT_FILE)) {
                val o = JsonParser.parseString(
                    Files.readString(ACCOUNT_FILE, StandardCharsets.UTF_8)).asJsonObject
                if (o.has("nick")) o.get("nick").asString else ""
            } else ""
        } catch (e: Exception) { "" }
    }

    fun loadAccountAvatar(): String {
        return try {
            if (Files.exists(ACCOUNT_FILE)) {
                val o = JsonParser.parseString(
                    Files.readString(ACCOUNT_FILE, StandardCharsets.UTF_8)).asJsonObject
                if (o.has("avatar") && !o.get("avatar").isJsonNull) o.get("avatar").asString else ""
            } else ""
        } catch (e: Exception) { "" }
    }

    fun saveAccount(nick: String, avatar: String) {
        try {
            Files.createDirectories(APP_DIR)
            val o = JsonObject()
            o.addProperty("nick", nick)
            o.addProperty("avatar", avatar)
            o.addProperty("saved", System.currentTimeMillis())
            Files.writeString(ACCOUNT_FILE, o.toString(), StandardCharsets.UTF_8)
        } catch (e: Exception) { }
    }

    fun clearAccount() {
        try { if (Files.exists(ACCOUNT_FILE)) Files.delete(ACCOUNT_FILE) } catch (e: Exception) { }
    }

    fun isOnline(): Boolean = Net.httpGetSafe(STATUS_URL) != null

    fun openBrowser(url: String) {
        try {
            java.awt.Desktop.getDesktop().browse(java.net.URI(url))
        } catch (e: Exception) { /* молча: не десктоп или нет браузера */ }
    }
}

package ru.blackwarden.launcher

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.UUID
import java.util.zip.ZipFile

object GameLauncher {

    fun interface Progress { fun update(message: String) }

    private const val MANIFEST_URL = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"

    val GAME_DIR: Path = resolveGameDir()
    val VERSIONS_DIR: Path = GAME_DIR.resolve("versions")
    val LIBS_DIR: Path = GAME_DIR.resolve("libraries")
    val ASSETS_DIR: Path = GAME_DIR.resolve("assets")
    val NATIVES_DIR: Path = GAME_DIR.resolve("natives")

    /** Имя ОС в терминах манифеста Mojang: windows / osx / linux. */
    fun osName(): String {
        val os = System.getProperty("os.name", "").lowercase()
        return when {
            os.contains("win") -> "windows"
            os.contains("mac") || os.contains("osx") || os.contains("darwin") -> "osx"
            else -> "linux"
        }
    }

    val isWindows: Boolean get() = osName() == "windows"

    private fun resolveGameDir(): Path {
        val base = when (osName()) {
            "windows" -> System.getenv("APPDATA")?.takeIf { it.isNotBlank() }
                ?.let { Paths.get(it) } ?: Paths.get(System.getProperty("user.home"))
            "osx" -> Paths.get(System.getProperty("user.home"), "Library", "Application Support")
            else -> Paths.get(System.getProperty("user.home"), ".config")
        }
        return base.resolve(".blackwarden")
    }

    /** Путь к java того рантайма, из которого запущен лаунчер. */
    private fun resolveJava(): Path {
        val java = Paths.get(System.getProperty("java.home"), "bin", if (isWindows) "java.exe" else "java")
        check(Files.exists(java)) { "Не найден исполняемый файл Java: $java" }
        return java
    }

    fun launch(versionId: String, nick: String, ip: String, port: Int, progress: Progress) {
        Files.createDirectories(VERSIONS_DIR)
        Files.createDirectories(LIBS_DIR)
        Files.createDirectories(ASSETS_DIR)
        Files.createDirectories(NATIVES_DIR)

        // --- манифест версий: находим URL json'а выбранной версии ---
        progress.update("Получаю данные версии $versionId...")
        val manifest: JsonObject = JsonParser.parseReader(openReader(MANIFEST_URL)).asJsonObject
        var versionUrl: String? = null
        for (el in manifest.getAsJsonArray("versions")) {
            val v = el.asJsonObject
            if (versionId == v.get("id").asString) { versionUrl = v.get("url").asString; break }
        }
        checkNotNull(versionUrl) { "Версия $versionId не найдена в манифесте" }

        // --- json версии и клиент ---
        val versionJson = VERSIONS_DIR.resolve("$versionId.json")
        val clientJar = VERSIONS_DIR.resolve("$versionId.jar")
        Net.downloadIfAbsent(versionUrl, versionJson)

        val ver: JsonObject = try {
            JsonParser.parseString(Files.readString(versionJson, StandardCharsets.UTF_8)).asJsonObject
        } catch (ex: Exception) {
            throw Exception("Не удалось прочитать $versionJson: ${ex.message}")
        }

        progress.update("Скачиваю клиент...")
        val clientDl = ver.getAsJsonObject("downloads").getAsJsonObject("client")
        Net.downloadVerified(clientDl.get("url").asString, clientJar, clientDl.get("size").asLong)

        // --- библиотеки ---
        progress.update("Проверяю библиотеки...")
        val classpath = ArrayList<Path>()
        var libIndex = 0
        for (libEl in ver.getAsJsonArray("libraries")) {
            val lib = libEl.asJsonObject
            if (!allowedOnOs(lib)) continue
            val downloads = lib.getAsJsonObject("downloads") ?: continue

            val artifact = downloads.getAsJsonObject("artifact")
            if (artifact != null) {
                val p = LIBS_DIR.resolve(artifact.get("path").asString)
                Net.downloadVerified(artifact.get("url").asString, p, artifact.get("size").asLong)
                classpath.add(p)
            }

            // natives под текущую ОС
            if (downloads.has("classifiers") && lib.has("natives")
                && lib.getAsJsonObject("natives").has(osName())) {
                val classifier = lib.getAsJsonObject("natives").get(osName()).asString
                    .replace("\${arch}", "64")
                val natDl = downloads.getAsJsonObject("classifiers").getAsJsonObject(classifier)
                if (natDl != null) {
                    val p = LIBS_DIR.resolve(natDl.get("path").asString)
                    Net.downloadVerified(natDl.get("url").asString, p, natDl.get("size").asLong)
                    extractNatives(p, NATIVES_DIR.resolve(versionId))
                }
            }
            libIndex++
            if (libIndex % 20 == 0) progress.update("Библиотеки: $libIndex...")
        }

        // --- ассеты ---
        progress.update("Скачиваю ассеты...")
        val assetIndex = ver.getAsJsonObject("assetIndex")
        val indexId = assetIndex.get("id").asString
        val indexFile = ASSETS_DIR.resolve("indexes").resolve("$indexId.json")
        Net.downloadIfAbsent(assetIndex.get("url").asString, indexFile)

        val index: JsonObject = try {
            JsonParser.parseString(Files.readString(indexFile, StandardCharsets.UTF_8)).asJsonObject
        } catch (ex: Exception) {
            throw Exception("Не удалось прочитать $indexFile: ${ex.message}")
        }

        val objects = index.getAsJsonObject("objects")
        var done = 0
        val total = objects.size()
        for ((_, value) in objects.entrySet()) {
            val o = value.asJsonObject
            val hash = o.get("hash").asString
            val file = ASSETS_DIR.resolve("objects").resolve(hash.substring(0, 2)).resolve(hash)
            if (!Files.exists(file)) {
                Net.downloadVerified(
                    "https://resources.download.minecraft.net/${hash.substring(0, 2)}/$hash",
                    file, o.get("size").asLong)
            }
            done++
            if (done % 200 == 0) progress.update("Ассеты: $done/$total")
        }

        // --- ресурс-пак ---
        progress.update("Готовлю ресурс-пак...")
        PackPreloader.preload(GAME_DIR)

        // --- запуск игры ---
        progress.update("Запускаю Minecraft...")
        val nativesDir = NATIVES_DIR.resolve(versionId)

        val cp = StringBuilder(clientJar.toAbsolutePath().toString())
        for (p in classpath) cp.append(java.io.File.pathSeparator).append(p.toAbsolutePath())

        val offlineUuid = UUID.nameUUIDFromBytes(("OfflinePlayer:" + nick).toByteArray(StandardCharsets.UTF_8))

        val vars = mapOf(
            "\${auth_player_name}" to nick,
            "\${version_name}" to versionId,
            "\${game_directory}" to GAME_DIR.toString(),
            "\${assets_root}" to ASSETS_DIR.toString(),
            "\${assets_index_name}" to indexId,
            "\${auth_uuid}" to offlineUuid.toString().replace("-", ""),
            "\${auth_access_token}" to "0",
            "\${auth_session}" to "0",
            "\${user_type}" to "legacy",
            "\${version_type}" to (if (ver.has("type")) ver.get("type").asString else "release"),
            "\${natives_directory}" to nativesDir.toString(),
            "\${launcher_name}" to "BlackWardenLauncher",
            "\${launcher_version}" to "1.0",
            "\${classpath}" to cp.toString(),
            "\${user_properties}" to "{}",
            "\${clientid}" to "0",
            "\${auth_xuid}" to "0"
        )

        val cmd = ArrayList<String>()
        cmd.add(resolveJava().toString())
        cmd.add("-Xmx2G")
        // обход блокировки сетевой игры у офлайн-аккаунтов (актуально для 1.16.4/1.16.5)
        cmd.add("-Dminecraft.api.auth.host=https://authserver.mojang.com")
        cmd.add("-Dminecraft.api.account.host=https://api.mojang.com")
        cmd.add("-Dminecraft.api.session.host=https://sessionserver.mojang.com")
        cmd.add("-Dminecraft.api.services.host=https://nope.invalid")
        cmd.add("-Djava.library.path=$nativesDir")
        cmd.add("-cp")
        cmd.add(cp.toString())
        cmd.add(ver.get("mainClass").asString)

        // игровые аргументы: старый формат строкой или новый массивом
        val gameArgs = ArrayList<String>()
        if (ver.has("minecraftArguments")) {
            gameArgs.addAll(ver.get("minecraftArguments").asString.split(" "))
        } else if (ver.has("arguments")) {
            for (el in ver.getAsJsonObject("arguments").getAsJsonArray("game")) {
                if (el.isJsonPrimitive) gameArgs.add(el.asString)
            }
        }
        for (a in gameArgs) {
            var arg = a
            for ((k, v) in vars) arg = arg.replace(k, v)
            cmd.add(arg)
        }

        cmd.add("--server"); cmd.add(ip)
        cmd.add("--port"); cmd.add(port.toString())

        ensureServerEntry()

        // диагностика: сохраняем полную команду запуска
        val diag = GAME_DIR.resolve("last_launch.txt")
        Files.createDirectories(diag.parent)
        Files.writeString(diag, cmd.joinToString("\n"), StandardCharsets.UTF_8)

        val pb = ProcessBuilder(cmd)
        pb.directory(GAME_DIR.toFile())
        Files.createDirectories(GAME_DIR.resolve("logs"))
        pb.redirectErrorStream(true)
        pb.redirectOutput(GAME_DIR.resolve("logs").resolve("game.log").toFile())
        pb.start()
        progress.update("Игра запущена!")
    }

    /** Список серверов: копируем готовый servers.dat из ресурсов лаунчера при каждом запуске. */
    private fun ensureServerEntry() {
        val file = GAME_DIR.resolve("servers.dat")
        GameLauncher::class.java.getResourceAsStream("/servers.dat")?.use {
            Files.copy(it, file, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /** Правила библиотек Mojang: разрешено ли на текущей ОС. Последнее совпавшее правило — итоговое. */
    private fun allowedOnOs(lib: JsonObject): Boolean {
        if (!lib.has("rules")) return true
        var result = false
        for (ruleEl in lib.getAsJsonArray("rules")) {
            val rule = ruleEl.asJsonObject
            if (matchesOs(rule)) result = rule.get("action").asString == "allow"
        }
        return result
    }

    private fun matchesOs(rule: JsonObject): Boolean {
        if (!rule.has("os")) return true
        val osRule = rule.getAsJsonObject("os")
        if (osRule.has("name") && osRule.get("name").asString != osName()) return false
        // манифест Mojang помечает 32-битные библиотеки правилом arch: x86
        if (osRule.has("arch") && osRule.get("arch").isJsonPrimitive) {
            val arch = osRule.get("arch").asString
            val myArch = System.getProperty("os.arch", "").lowercase()
            val is64 = myArch.contains("64") || myArch.contains("amd64") || myArch.contains("aarch64")
            if (arch == "x86" && is64) return false
        }
        return true
    }

    private fun extractNatives(jar: Path, dir: Path) {
        Files.createDirectories(dir)
        ZipFile(jar.toFile()).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val e = entries.nextElement()
                if (e.isDirectory) continue
                val name = e.name
                if (name.endsWith(".dll") || name.endsWith(".so") || name.endsWith(".jnilib")
                    || name.endsWith(".dylib")) {
                    val out = dir.resolve(java.nio.file.Path.of(name).fileName.toString())
                    zip.getInputStream(e).use { Files.copy(it, out, StandardCopyOption.REPLACE_EXISTING) }
                    if (!isWindows) {
                        try {
                            Files.setPosixFilePermissions(out, PosixFilePermissions.fromString("rwxr-xr-x"))
                        } catch (_: Exception) {}
                    }
                }
            }
        }
    }

    private fun openReader(url: String): InputStreamReader {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 10000
        conn.readTimeout = 10000
        check(conn.responseCode == 200) { "HTTP ${conn.responseCode} при скачивании $url" }
        return InputStreamReader(conn.inputStream, StandardCharsets.UTF_8)
    }
}

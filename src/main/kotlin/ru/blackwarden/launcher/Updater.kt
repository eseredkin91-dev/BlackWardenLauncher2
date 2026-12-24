package ru.blackwarden.launcher

import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

object Updater {

    /**
     * Применение обновления:
     *  — zip с manifest.json: файлы раскладываются по манифесту (appdata / install);
     *  — zip без манифеста: всё содержимое — в папку лаунчера;
     *  — exe/msi (только Windows): запускается установщик.
     */
    fun applyUpdate(
        file: Path,
        version: String?,
        setStatus: (String) -> Unit,
        showError: (String, String) -> Unit
    ) {
        val name = file.fileName.toString().lowercase()
        try {
            when {
                name.endsWith(".zip") -> {
                    setStatus("Устанавливаю обновление — перезаписываю файлы…")
                    try {
                        Files.createDirectories(App.APP_DIR)
                        ZipFile(file.toFile()).use { zip ->
                            val manifest = zip.getEntry("manifest.json")
                            if (manifest != null) {
                                applyManifestUpdate(zip, manifest, setStatus)
                            } else {
                                // старый формат: всё в APP_DIR как лежит
                                val entries = zip.entries()
                                while (entries.hasMoreElements()) {
                                    val e = entries.nextElement()
                                    val out = App.APP_DIR.resolve(e.name).normalize()
                                    if (!out.startsWith(App.APP_DIR)) continue
                                    if (e.isDirectory) Files.createDirectories(out)
                                    else {
                                        Files.createDirectories(out.parent)
                                        zip.getInputStream(e).use {
                                            Files.copy(it, out, StandardCopyOption.REPLACE_EXISTING)
                                        }
                                    }
                                }
                            }
                        }
                        if (!version.isNullOrBlank()) {
                            Files.writeString(App.VERSION_FILE, version, StandardCharsets.UTF_8)
                        }
                        restartOrAsk(setStatus)
                    } catch (ex: Exception) {
                        ex.printStackTrace()
                        showError("Ошибка установки",
                            "Не удалось установить обновление: ${ex.message}\nФайл лежит тут: $file")
                    }
                }

                name.endsWith(".exe") || name.endsWith(".msi") -> {
                    if (!GameLauncher.isWindows) {
                        showError("Обновление только для Windows",
                            "Этот файл — установщик для Windows. Для твоей ОС скачай " +
                                    (if (GameLauncher.osName() == "osx") "dmg-пакет" else "deb-пакет") + ".")
                        return
                    }
                    if (name.endsWith(".msi"))
                        ProcessBuilder("msiexec", "/i", file.toString()).start()
                    else
                        ProcessBuilder(file.toString()).start()
                    kotlin.system.exitProcess(0)
                }

                else -> showError("Неизвестный формат обновления",
                    "Не знаю, как установить файл: $name\nСкачай пакет под свою ОС.")
            }
        } catch (ex: Exception) {
            ex.printStackTrace()
            showError("Ошибка перезапуска",
                "Не удалось запустить установщик: ${ex.message}\nФайл лежит тут: $file")
        }
    }

    private fun restartOrAsk(setStatus: (String) -> Unit) {
        val exe = launcherBinary()
        if (exe != null) {
            ProcessBuilder(exe.toString()).start()
        } else {
            setStatus("Файлы обновлены — запусти лаунчер заново")
        }
        kotlin.system.exitProcess(0)
    }

    /** Исполняемый файл самого лаунчера — для перезапуска после zip-обновления. */
    fun launcherBinary(): Path? {
        val os = GameLauncher.osName()
        val jh = Paths.get(System.getProperty("java.home"))
        return try {
            when (os) {
                "windows" -> jh.parent.resolve("BlackWardenLauncher.exe")
                    .takeIf { Files.exists(it) }
                "osx" -> jh.parent.parent.resolve("MacOS").resolve("BlackWardenLauncher")
                    .takeIf { Files.exists(it) }
                else -> jh.parent.resolve("BlackWardenLauncher")
                    .takeIf { Files.exists(it) }
            }
        } catch (e: Exception) {
            null
        }
    }

    // ================= МАНИФЕСТ-ОБНОВЛЕНИЕ =================
    // manifest.json:
    // { "version":"1.2.1",
    //   "files":[ {"name":"launcher.jar","dest":"appdata","as":"launcher.jar"} ],
    //   "remove":["whats-new.txt"] }

    private fun jsonStr(json: String, key: String): String? {
        val i = json.indexOf("\"$key\":\"")
        if (i < 0) return null
        val s = i + key.length + 4
        val e = json.indexOf('"', s)
        return if (e < 0) null else json.substring(s, e)
    }

    private fun applyManifestUpdate(zip: ZipFile, manifest: ZipEntry, setStatus: (String) -> Unit) {
        val m = InputStreamReader(zip.getInputStream(manifest), StandardCharsets.UTF_8).use { it.readText() }

        data class MF(val name: String, val dest: String, val asName: String)

        val files = ArrayList<MF>()
        val rx = Regex("""\{[^{}]*\}""")
        for (blk in rx.findAll(m)) {
            val s = blk.value
            val nm = jsonStr(s, "name") ?: continue
            val ds = jsonStr(s, "dest") ?: "appdata"
            val asN = jsonStr(s, "as") ?: nm
            files.add(MF(nm, ds, asN))
        }
        if (files.isEmpty()) throw Exception("манифест пуст (нет файлов)")

        // 1) установка файлов по манифесту
        for (f in files) {
            val e = zip.getEntry("files/${f.name}")
                ?: throw Exception("в архиве нет files/${f.name}")
            val target: Path = if (f.dest == "install") {
                val jh = Paths.get(System.getProperty("java.home"))
                when (GameLauncher.osName()) {
                    "windows" -> jh.parent.resolve(f.asName)
                    "osx" -> jh.parent.parent.resolve("MacOS").resolve(f.asName)
                    else -> jh.parent.resolve(f.asName)
                }.also {
                    setStatus("Пишу в папку установки: $it (может понадобиться право администратора)")
                }
            } else {
                App.APP_DIR.resolve(f.asName)
            }
            Files.createDirectories(target.parent)
            zip.getInputStream(e).use { Files.copy(it, target, StandardCopyOption.REPLACE_EXISTING) }
        }

        // 2) удаление устаревших файлов из APP_DIR (только после успешной установки)
        val ri = m.indexOf("\"remove\"")
        if (ri >= 0) {
            val tail = m.substring(ri)
            val rmRx = Regex("\"([A-Za-z0-9._\\-]+)\"")
            for (rm in rmRx.findAll(tail)) {
                val fn = rm.groupValues[1]
                if (fn == "remove") continue
                try {
                    if (Files.deleteIfExists(App.APP_DIR.resolve(fn))) println("удалено: $fn")
                } catch (e: Exception) { }
            }
        }
    }
}

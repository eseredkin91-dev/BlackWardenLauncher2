package ru.blackwarden.launcher

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.jetbrains.skia.Image as SkiaImage
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import androidx.compose.ui.graphics.painter.BitmapPainter

// ================= ПАЛИТРА СЕРВЕРА =================
object C {
    val BG_TOP = Color(0xFF0D130D)
    val BG_BOTTOM = Color(0xFF141A12)
    val BORDER = Color(0xFF2B3A28)
    val GREEN = Color(0xFF55FF55)
    val GREEN_DK = Color(0xFF2EAA2E)
    val GREEN_SOFT = Color(0xFF8FAE94)
    val YELLOW = Color(0xFFFFFF55)
    val TEXT = Color(0xFFE6ECDF)
    val MUTED = Color(0xFF8A948A)
    val RED = Color(0xFFFF5A5A)
    val BLUE = Color(0xFF1F6FEB)
    val PANEL = Color(0xE1161D15)
}

// ================= КОД РЕГИСТРАЦИИ =================
object RegCode {
    private val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghjkmnpqrstuvwxyz23456789"
    private val rnd = java.security.SecureRandom()

    /** 13 случайных символов без похожих (0/O, 1/l/I исключены). */
    fun generate(): String = buildString {
        repeat(13) { append(ALPHABET[rnd.nextInt(ALPHABET.length)]) }
    }
}

data class NewsItem(val icon: String, val title: String, val date: String, val body: String)

data class ProfileInfo(
    val name: String,
    val email: String,
    val provider: String,
    val created: String,
    val verified: Boolean
)

data class DialogInput(val label: String, val password: Boolean = false, val value: String = "")

data class DialogSpec(
    val icon: String,
    val header: String,
    val body: String,
    val actions: List<Pair<String, Color>>,
    val onAction: (Int) -> Unit,
    val inputs: List<DialogInput> = emptyList(),
    val onInput: (Int, List<String>) -> Unit = { _, _ -> }
)

enum class UpdState { IDLE, AVAILABLE, DOWNLOADING, DOWNLOADED }

class AppVM {

    val pingText = mutableStateOf("● ● ● ● ●  подключение…")
    val pingOnline = mutableStateOf(false)
    val motdRaw = mutableStateOf("Загрузка статуса…")
    val status = mutableStateOf("Готов к запуску")
    val accountLine = mutableStateOf("")
    val accountLineGreen = mutableStateOf(false)
    val news = mutableStateOf(listOf(NewsItem("📰", "Загрузка новостей…", "", "")))

    val accountNick = mutableStateOf(App.loadAccountNick())
    val avatarUrl = mutableStateOf(App.loadAccountAvatar())
    val avatar = mutableStateOf<ImageBitmap?>(null)

    val updState = mutableStateOf(UpdState.IDLE)
    val dialog = mutableStateOf<DialogSpec?>(null)

    // ---------- окно профиля в лаунчере ----------
    val profileOpen = mutableStateOf(false)
    val profile = mutableStateOf<ProfileInfo?>(null)

    var pendingUpdate: UpdateChecker.Info? = null
    var pendingAnnounce: UpdateChecker.Announce? = null
    var downloadedPath: Path? = null
    var regCode: String? = null

    init {
        updateAccountLine()
    }

    // ---------- запуск фоновых задач (как в Java: потоки) ----------
    fun start() {
        Thread({ PackPreloader.preload(GameLauncher.GAME_DIR) }, "pack-preload").apply { isDaemon = true }.start()

        thread("server-status") { checkServer() }
        thread("news") { loadNews() }
        thread("updates") { checkForUpdates() }
        thread("account-silent") { silentCheckAccount() }
    }

    private fun thread(name: String, body: () -> Unit) = Thread(body, name).apply { isDaemon = true }.start()

    fun setStatus(s: String) {
        status.value = s
    }

    // ================= НОВОСТИ =================

    fun loadNews() {
        val raw = try {
            Net.httpGet(App.NEWS_URL)
        } catch (e: Exception) {
            null
        }
        if (raw != null) cacheSave("news.json", raw)

        val source = raw ?: cacheLoad("news.json")
        val offline = raw == null && source != null

        val cards = ArrayList<NewsItem>()
        try {
            if (source == null) throw Exception("нет сети и нет сохранённых новостей")
            val arr = JsonParser.parseString(source).asJsonArray
            for (el in arr) {
                val n = el.asJsonObject
                cards.add(
                    NewsItem(
                        icon = if (n.has("icon")) n.get("icon").asString else "📰",
                        title = if (n.has("title")) n.get("title").asString else "Новость",
                        date = if (n.has("date")) n.get("date").asString else "",
                        body = if (n.has("text")) n.get("text").asString else ""
                    )
                )
            }
            if (cards.isEmpty()) cards.add(
                NewsItem(
                    "📭", "Новостей пока нет", "", "Загляни позже — тут появятся свежие новости сервера."
                )
            )
            else if (offline) cards.add(
                NewsItem(
                    "🔌",
                    "Нет интернета",
                    "",
                    "Показаны последние сохранённые новости. Подключись к сети — новости обновятся автоматически."
                )
            )
        } catch (ex: Exception) {
            cards.add(
                NewsItem(
                    "⚠", "Новости недоступны", "", if (offline) "Не удалось прочитать сохранённые новости."
                    else "Сайт недоступен: ${ex.message}"
                )
            )
        }
        news.value = cards
    }

    fun reloadContent() {
        setStatus("Обновляю новости…")
        news.value = listOf(NewsItem("⟳", "Обновляю…", "", "Запрашиваю свежие новости с сайта"))
        thread("news") { loadNews() }
        thread("server-status") { checkServer() }
    }

    // ================= СТАТУС СЕРВЕРА =================

    fun checkServer() {
        val raw = try {
            Net.httpGet(App.STATUS_URL)
        } catch (e: Exception) {
            null
        }
        if (raw != null) cacheSave("status.json", raw)

        val source = raw ?: cacheLoad("status.json")
        val offline = raw == null && source != null

        try {
            if (source == null) throw Exception("нет сети и нет сохранённого статуса")
            val obj = JsonParser.parseString(source).asJsonObject
            val servers = obj.getAsJsonArray("servers")

            var totalOnline = 0
            var anyOnline = false
            val perServer = StringBuilder()
            for (el in servers) {
                val s = el.asJsonObject
                val on = s.get("online").asBoolean
                val online = if (on) s.getAsJsonObject("players").get("online").asInt else 0
                totalOnline += online
                if (on) anyOnline = true
                if (perServer.isNotEmpty()) perServer.append("  |  ")
                perServer.append(s.get("name").asString).append(": ").append(if (on) "$online online" else "offline")
            }
            var proxyMotd = ""
            var proxyTotal = totalOnline
            if (obj.has("proxy") && obj.get("proxy").isJsonObject) {
                val proxy = obj.getAsJsonObject("proxy")
                if (proxy.has("online") && proxy.get("online").asBoolean) {
                    if (proxy.has("motd") && proxy.get("motd").isJsonPrimitive) proxyMotd = proxy.get("motd").asString
                    if (proxy.has("players") && proxy.get("players").isJsonObject) proxyTotal =
                        proxy.getAsJsonObject("players").get("online").asInt
                }
            }

            if (anyOnline) {
                pingText.value = "● ● ● ● ●  " + (if (offline) "офлайн-кэш: " else "") + "всего: $proxyTotal"
                pingOnline.value = true
                motdRaw.value = proxyMotd.ifBlank { perServer.toString() }
            } else {
                pingText.value =
                    if (offline) "офлайн-кэш: данные на момент отключения" else "● ● ● ● ●  серверы недоступны"
                pingOnline.value = false
                motdRaw.value = "Серверы недоступны"
            }
        } catch (ex: Exception) {
            pingText.value = "● ● ● ● ●  ошибка"
            pingOnline.value = false
            motdRaw.value = "Статус: ${ex.message}"
        }
    }

    // ================= КЭШ ДЛЯ ОФЛАЙНА =================

    private fun cacheSave(name: String, content: String) {
        try {
            Files.createDirectories(App.CACHE_DIR)
            Files.writeString(App.CACHE_DIR.resolve(name), content, StandardCharsets.UTF_8)
        } catch (e: Exception) {
        }
    }

    private fun cacheLoad(name: String): String? {
        return try {
            val f = App.CACHE_DIR.resolve(name)
            if (Files.exists(f)) Files.readString(f, StandardCharsets.UTF_8) else null
        } catch (e: Exception) {
            null
        }
    }

    // ================= АККАУНТ =================

    fun updateAccountLine() {
        if (accountNick.value.isEmpty()) {
            accountLine.value = "Аккаунт не привязан — перед игрой нужна регистрация или вход"
            accountLineGreen.value = false
        } else {
            accountLine.value = "Аккаунт: ${accountNick.value} ✓"
            accountLineGreen.value = true
        }
    }

    /** Привязка аккаунта: ник, аватар, перерисовка. */
    private fun bindAccount(name: String, av: String) {
        accountNick.value = name
        avatarUrl.value = av
        App.saveAccount(name, av)
        updateAccountLine()
        loadAvatar(av)
        dialog.value = null
        profileOpen.value = false
        regCode = null
    }

    // ---------- регистрация с кодом привязки ----------

    fun showRegisterFlow(nick: String) {
        val code = RegCode.generate()
        regCode = code

        dialog.value = DialogSpec(
            icon = "🛡",
            header = "Нужен аккаунт BlackWarden",
            body = "Перед первым запуском нужен аккаунт на сайте.\n\n" +
                    "Сейчас откроется страница регистрации — код привязки уже вписан в ссылку:\n" +
                    "$code\n\n" +
                    "Зарегистрируйся там (укажи ник в игре), а лаунчер сам заметит новый аккаунт по этому коду.",
            actions = listOf(
                "Открыть регистрацию" to C.GREEN_DK,
                "Проверить сейчас" to Color(0xFF2B3A28),
                "У меня уже есть аккаунт" to Color(0xFF2B3A28)
            ),
            onAction = { idx ->
                when (idx) {
                    0 -> {
                        App.openBrowser("${App.REGISTER_URL}/$code")
                        startRegisterPolling(code)
                    }
                    1 -> thread("register-check") { verifyByCode(code) }
                    2 -> showLoginDialog()
                }
            }
        )
    }

    /** Фоновая проверка каждые 4 секунды, пока игрок не зарегистрируется (максимум 10 минут). */
    private fun startRegisterPolling(code: String) {
        thread("register-poll") {
            repeat(150) {
                Thread.sleep(4000)
                if (regCode != code) return@thread // открыли другой диалог — останавливаемся
                if (verifyByCode(code, silent = true)) return@thread
            }
        }
    }

    /** true — аккаунт найден по коду и привязан. */
    fun verifyByCode(code: String, silent: Boolean = false): Boolean {
        var ok = false
        try {
            val raw =
                Net.httpGet(App.CHECK_URL + "?code=" + URLEncoder.encode(code, StandardCharsets.UTF_8)) ?: return false
            val o = JsonParser.parseString(raw).asJsonObject
            if (o.has("exists") && o.get("exists").asBoolean) {
                val name = if (o.has("name")) o.get("name").asString else ""
                val av = if (o.has("avatar") && !o.get("avatar").isJsonNull) o.get("avatar").asString else ""
                if (name.isNotBlank()) {
                    bindAccount(name, av)
                    setStatus("Аккаунт найден — можно играть!")
                    if (!silent) infoDialog(
                        "✅",
                        "Аккаунт найден",
                        "Привет, $name! Твой профиль появился в лаунчере — кликни по карточке сверху, чтобы открыть его."
                    )
                    ok = true
                }
            } else if (!silent) {
                setStatus("Аккаунт по коду ещё не найден")
                errorDialog(
                    "Аккаунт ещё не найден",
                    "По коду $code аккаунта пока нет.\n\nЗаверши регистрацию в браузере — ссылка уже открыта с этим кодом — " + "и нажми «Проверить сейчас» ещё раз."
                )
            }
        } catch (e: Exception) {
            if (!silent) errorDialog("Ошибка проверки", "Не удалось связаться с сервером: ${e.message}")
        }
        return ok
    }

    // ---------- вход существующего аккаунта ----------

    fun showLoginDialog() {
        dialog.value = DialogSpec(
            icon = "🔐",
            header = "Вход в аккаунт",
            body = "Введи почту и пароль, которые указывал при регистрации на сайте.\n" +
                    "Пароль никуда не сохраняется — лаунчер держит его только на время проверки.",
            actions = listOf("Войти" to C.GREEN_DK, "Назад" to Color(0xFF2B3A28)),
            onAction = { _ -> },
            inputs = listOf(DialogInput("Почта"), DialogInput("Пароль", password = true)),
            onInput = { idx, vals ->
                if (idx == 0) loginAccount(vals.getOrNull(0) ?: "", vals.getOrNull(1) ?: "")
            }
        )
    }

    fun loginAccount(emailIn: String, passIn: String) {
        val e = emailIn.trim()
        if (e.isEmpty() || passIn.isEmpty()) {
            errorDialog(
                "Заполни оба поля", "Нужны и почта, и пароль — те же, что при регистрации на сайте."
            )
            return
        }
        setStatus("Проверяю аккаунт…")
        thread("account-login") {
            val raw = Net.httpPostForm(App.LOGIN_URL, mapOf("email" to e, "pass" to passIn))
            var ok = false
            var name = ""
            var av = ""
            if (raw != null) {
                try {
                    val o = JsonParser.parseString(raw).asJsonObject
                    if (o.has("ok") && o.get("ok").asBoolean) {
                        ok = true
                        name = o.get("name").asString
                        if (o.has("avatar") && !o.get("avatar").isJsonNull) av = o.get("avatar").asString
                    }
                } catch (ex: Exception) {
                }
            }
            if (ok) {
                bindAccount(name, av)
                setStatus("Вход выполнен — можно играть!")
                infoDialog("✅", "С возвращением, $name!", "Аккаунт привязан к лаунчеру — можно запускать игру.")
            } else {
                dialog.value = null
                setStatus("Не удалось войти")
                errorDialog(
                    "Не удалось войти",
                    "Почта или пароль неверные (либо нет связи с сайтом).\n\n" + "Проверь данные и попробуй ещё раз. Забыл пароль — восстанови на сайте: " + "https://login.blackwarden.ru/forgot"
                )
            }
        }
    }

    fun silentCheckAccount() {
        if (accountNick.value.isEmpty()) return
        if (!App.isOnline()) return
        try {
            val raw =
                Net.httpGet(App.CHECK_URL + "?nick=" + URLEncoder.encode(accountNick.value, StandardCharsets.UTF_8))
                    ?: return
            val o = JsonParser.parseString(raw).asJsonObject
            val exists = o.has("exists") && o.get("exists").asBoolean
            if (!exists) {
                setStatus("Аккаунт «${accountNick.value}» больше не найден — нужна регистрация заново")
                accountNick.value = ""
                avatarUrl.value = ""
                avatar.value = null
                App.clearAccount()
                updateAccountLine()
            } else if (o.has("avatar") && !o.get("avatar").isJsonNull) {
                val av = o.get("avatar").asString
                if (av != avatarUrl.value) {
                    avatarUrl.value = av
                    App.saveAccount(accountNick.value, av)
                    loadAvatar(av)
                }
            }
        } catch (e: Exception) {
        }
    }

    fun confirmUnbind() {
        dialog.value = DialogSpec(
            icon = "🚪",
            header = "Отвязать аккаунт?",
            body = "Профиль «${accountNick.value}» перестанет отображаться в лаунчере.\n" +
                    "Сам аккаунт на сайте останется — можно привязать снова.",
            actions = listOf("Отвязать" to Color(0xFF7A2A2A), "Отмена" to Color(0xFF2B3A28)),
            onAction = { idx ->
                if (idx == 0) {
                    accountNick.value = ""
                    avatarUrl.value = ""
                    avatar.value = null
                    App.clearAccount()
                    updateAccountLine()
                    profileOpen.value = false
                    setStatus("Аккаунт отвязан")
                }
            }
        )
    }

    // ---------- профиль в лаунчере ----------

    fun showProfile() {
        profileOpen.value = true
        profile.value = null
        thread("profile-load") {
            try {
                val raw = Net.httpGet(
                    App.PROFILE_API_URL + "?nick=" + URLEncoder.encode(accountNick.value, StandardCharsets.UTF_8)
                )
                val o = JsonParser.parseString(raw).asJsonObject
                if (o.has("ok") && o.get("ok").asBoolean) {
                    profile.value = ProfileInfo(
                        name = if (o.has("name")) o.get("name").asString else accountNick.value,
                        email = if (o.has("email") && !o.get("email").isJsonNull) o.get("email").asString else "",
                        provider = if (o.has("provider")) o.get("provider").asString else "Почта",
                        created = if (o.has("created") && !o.get("created").isJsonNull) o.get("created").asString else "",
                        verified = if (o.has("verified")) o.get("verified").asBoolean else true
                    )
                }
            } catch (e: Exception) { }
        }
    }

    fun loadAvatar(url: String) {
        if (url.isBlank()) {
            avatar.value = null; return
        }
        thread("avatar-load") {
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 5000
                c.readTimeout = 5000
                if (c.responseCode == 200) {
                    val bytes = c.inputStream.use { it.readBytes() }
                    avatar.value = SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap()
                    return@thread
                }
            } catch (e: Exception) {
            }
            avatar.value = null
        }
    }

    // ================= ОБНОВЛЕНИЯ =================

    fun checkForUpdates() {
        val upd = UpdateChecker.fetchLatest()
        val ann = UpdateChecker.fetchAnnounce()

        if (ann != null && (upd == null || !UpdateChecker.isNewer(upd.version, App.currentVersion()))) {
            pendingAnnounce = ann
        }
        if (upd != null && UpdateChecker.isNewer(upd.version, App.currentVersion())) {
            pendingUpdate = upd
        }
        if (pendingUpdate != null) {
            updState.value = UpdState.AVAILABLE
            setStatus("Доступна версия ${pendingUpdate!!.version} — нажми ↻ справа сверху")
        }
    }

    fun onUpdButton() {
        when (updState.value) {
            UpdState.DOWNLOADED -> {
                downloadedPath?.let { Updater.applyUpdate(it, pendingUpdate?.version, ::setStatus, ::errorDialog) }
            }

            UpdState.AVAILABLE -> showUpdateDialog(pendingUpdate!!)
            UpdState.DOWNLOADING -> { /* уже качается */
            }

            UpdState.IDLE -> {
                val ann = pendingAnnounce
                if (ann != null) showAnnounceDialog(ann)
                else infoDialog(
                    "ℹ",
                    "Обновление BlackWarden Launcher",
                    "У тебя установлена актуальная версия лаунчера (${App.currentVersion()}). Проверяем обновления при каждом запуске."
                )
            }
        }
    }

    fun showUpdateDialog(upd: UpdateChecker.Info) {
        val text =
            if (upd.description.isBlank()) "Доступна новая версия лаунчера ${upd.version} (у тебя ${App.currentVersion()})."
            else upd.description

        dialog.value = DialogSpec(
            icon = "⬇",
            header = "${upd.title}  (версия ${upd.version})",
            body = text,
            actions = listOf("Скачать" to C.BLUE, "Закрыть" to Color(0xFF2B3A28)),
            onAction = { choice ->
                if (choice == 0) {
                    updState.value = UpdState.DOWNLOADING
                    setStatus("Скачиваю обновление ${upd.version}…")
                    thread("update-download") {
                        try {
                            val p = UpdateChecker.download(upd)
                            downloadedPath = p
                            updState.value = UpdState.DOWNLOADED
                            setStatus("Обновление скачано — нажми «Установить»")
                        } catch (ex: Exception) {
                            updState.value = UpdState.AVAILABLE
                            setStatus("Не удалось скачать обновление")
                            errorDialog("Ошибка скачивания", "Не удалось скачать обновление: ${ex.message}")
                        }
                    }
                }
            }
        )
    }

    fun showAnnounceDialog(a: UpdateChecker.Announce) {
        val sb = StringBuilder()
        sb.append(a.title).append("\n\n")
        sb.append("Когда: ").append(a.whenText).append("\n\n")
        if (a.description.isNotBlank()) sb.append(a.description).append("\n\n")
        sb.append("Как только выйдет — круглая кнопка сверху справа станет синей, и можно будет скачать.")
        infoDialog("🔔", "Анонс обновления ${a.version}", sb.toString())
    }

    // ================= ЗАПУСК ИГРЫ =================

    fun onPlay(nick: String?, version: String?) {
        val n = nick?.trim().orEmpty()
        if (n.isEmpty()) {
            setStatus("Введи ник")
            return
        }
        if (!App.isOnline()) {
            errorDialog(
                "Нет интернета",
                "Не удалось связаться с сервером BlackWarden.\n\nВключи интернет и нажми «ИГРАТЬ» ещё раз."
            )
            return
        }
        if (accountNick.value.isEmpty()) {
            showRegisterFlow(n)
            return
        }
        val v = version?.takeIf { it.isNotBlank() } ?: App.VERSIONS[0]

        setStatus("Подготовка файлов ($v)…")
        thread("game-launch") {
            try {
                GameLauncher.launch(v, n, App.SERVER_IP, App.SERVER_PORT) { setStatus(it) }
                setStatus("Игра запущена")
            } catch (ex: Exception) {
                ex.printStackTrace()
                setStatus("Ошибка: ${ex.message}")
                errorDialog("Ошибка запуска игры", "Не удалось запустить Minecraft: ${ex.message}")
            }
        }
    }

    // ================= ОКНА =================

    fun infoDialog(icon: String, header: String, body: String) {
        dialog.value = DialogSpec(
            icon = icon,
            header = header,
            body = body,
            actions = listOf("Понятно" to C.GREEN_DK),
            onAction = { _ -> }
        )
    }

    fun errorDialog(header: String, body: String) {
        dialog.value = DialogSpec(
            icon = "⚠",
            header = header,
            body = body,
            actions = listOf("Понятно" to Color(0xFF7A2A2A)),
            onAction = { _ -> }
        )
    }
}

// ================= ПОСТРОЕНИЕ MOTD (AnnotatedString) =================

fun resolveMcColor(nameIn: String?): Color? {
    if (nameIn == null) return null
    val name = nameIn.trim().lowercase()
    if (name.startsWith("#")) {
        return try {
            if (name.length == 7) Color(name.removePrefix("#").toLong(16).toInt() or 0xFF000000.toInt()) else null
        } catch (e: Exception) {
            null
        }
    }
    return when (name) {
        "black" -> Color(0xFF000000)
        "dark_blue" -> Color(0xFF0000AA)
        "dark_green" -> Color(0xFF00AA00)
        "dark_aqua" -> Color(0xFF00AAAA)
        "dark_red" -> Color(0xFFAA0000)
        "dark_purple" -> Color(0xFFAA00AA)
        "gold" -> Color(0xFFFFAA00)
        "gray" -> Color(0xFFAAAAAA)
        "dark_gray" -> Color(0xFF555555)
        "blue" -> Color(0xFF5555FF)
        "green" -> Color(0xFF55FF55)
        "aqua" -> Color(0xFF55FFFF)
        "red" -> Color(0xFFFF5555)
        "light_purple" -> Color(0xFFFF55FF)
        "yellow" -> Color(0xFFFFFF55)
        "white" -> Color(0xFFFFFFFF)
        else -> null
    }
}

private fun motdStyle(color: Color, bold: Boolean, italic: Boolean) = SpanStyle(
    color = color, fontWeight = if (bold) FontWeight.Bold else null, fontStyle = if (italic) FontStyle.Italic else null
)

fun motdToAnnotated(raw: String?, defaultColor: Color): AnnotatedString {
    if (raw == null) return AnnotatedString("")
    val t = raw.trim()
    if (t.isEmpty()) return AnnotatedString("")

    if (t.startsWith("{")) {
        try {
            val obj = JsonParser.parseString(t).asJsonObject
            return buildAnnotatedString { walkJson(obj, defaultColor, false, false) }
        } catch (e: Exception) { /* падаем дальше */
        }
    }
    if (t.contains('§')) return buildAnnotatedString { walkSections(t, defaultColor) }

    return AnnotatedString(t)
}

private fun AnnotatedString.Builder.appendStyled(s: String, color: Color, bold: Boolean, italic: Boolean) {
    if (s.isEmpty()) return
    withStyle(motdStyle(color, bold, italic)) { append(s) }
}

private fun AnnotatedString.Builder.walkJson(comp: JsonObject, color: Color, bold: Boolean, italic: Boolean) {
    var cur = color
    var b = bold
    var i2 = italic
    comp.get("color")?.takeIf { !it.isJsonNull }?.let { resolveMcColor(it.asString)?.let { c -> cur = c } }
    comp.get("bold")?.takeIf { it.isJsonPrimitive }?.let { b = it.asBoolean }
    comp.get("italic")?.takeIf { it.isJsonPrimitive }?.let { i2 = it.asBoolean }

    val text = if (comp.has("text") && comp.get("text").isJsonPrimitive) comp.get("text").asString else ""
    if (text.isNotEmpty()) appendStyled(text, cur, b, i2)

    if (comp.has("extra") && comp.get("extra").isJsonArray) {
        for (el in comp.getAsJsonArray("extra")) {
            if (el.isJsonObject) walkJson(el.asJsonObject, cur, b, i2)
            else if (el.isJsonPrimitive) appendStyled(el.asString, cur, b, i2)
        }
    }
}

private fun AnnotatedString.Builder.walkSections(line: String, defaultColor: Color) {
    var color = defaultColor
    var bold = false
    var italic = false
    val buf = StringBuilder()

    var i = 0
    while (i < line.length) {
        val ch = line[i]
        if (ch == '§' && i + 1 < line.length) {
            appendStyled(buf.toString(), color, bold, italic)
            buf.setLength(0)
            i++
            var code = line[i]
            if (code == '#' && i + 6 < line.length) {
                try {
                    color = resolveMcColor(line.substring(i, i + 7)) ?: color
                    bold = false; italic = false
                    i += 6
                } catch (e: Exception) {
                }
            } else {
                code = code.lowercaseChar()
                when (code) {
                    'l' -> bold = true
                    'o' -> italic = true
                    'r' -> {
                        bold = false; italic = false; color = defaultColor
                    }

                    else -> resolveMcColor(legacyName(code))?.let { color = it; bold = false; italic = false }
                }
            }
        } else {
            buf.append(ch)
        }
        i++
    }
    appendStyled(buf.toString(), color, bold, italic)
}

private fun legacyName(code: Char): String = when (code) {
    '0' -> "black"; '1' -> "dark_blue"; '2' -> "dark_green"; '3' -> "dark_aqua"
    '4' -> "dark_red"; '5' -> "dark_purple"; '6' -> "gold"; '7' -> "gray"
    '8' -> "dark_gray"; '9' -> "blue"; 'a' -> "green"; 'b' -> "aqua"
    'c' -> "red"; 'd' -> "light_purple"; 'e' -> "yellow"; else -> "white"
}

// ================= РЕСУРСЫ =================

private fun loadResourceBitmap(path: String): ImageBitmap? {
    return try {
        App::class.java.getResourceAsStream(path)?.use { input ->
            SkiaImage.makeFromEncoded(input.readBytes()).toComposeImageBitmap()
        }
    } catch (e: Exception) {
        null
    }
}

// ================= UI =================

fun main() = application {
    val vm = remember { AppVM() }
    LaunchedEffect(Unit) { vm.start() }

    val icon = remember {
        try {
            val bytes = App::class.java.getResource("/server-icon.png")?.readBytes()
                ?: return@remember null
            BitmapPainter(SkiaImage.makeFromEncoded(bytes).toComposeImageBitmap())
        } catch (e: Exception) {
            null
        }
    }

    Window(
        onCloseRequest = ::exitApplication,
        title = "BlackWarden Launcher",
        icon = icon
    ) {
        AppScreen(vm)
    }
}


@Composable
fun AppScreen(vm: AppVM) {
    val bg = remember { loadResourceBitmap("/launcher_bg.png") }
    Box(Modifier.fillMaxSize().background(C.BG_TOP)) {
        if (bg != null) {
            Image(
                bg, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop
            )
        } else {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.linearGradient(listOf(C.BG_TOP, C.BG_BOTTOM))
                )
            )
        }
        Column(Modifier.fillMaxSize()) {
            Header(vm)
            NewsSection(vm, Modifier.weight(1f))
            BottomBar(vm)
        }
        vm.dialog.value?.let { spec -> DialogOverlay(vm, spec) }
        if (vm.profileOpen.value) ProfileOverlay(vm)
    }
}

@Composable
fun Header(vm: AppVM) {
    val logo = remember { loadResourceBitmap("/server-icon.png") }
    Row(
        Modifier.fillMaxWidth().background(Brush.horizontalGradient(listOf(Color(0xE10D130D), Color(0xB80D130D))))
            .padding(horizontal = 28.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        if (logo != null) {
            Image(logo, null, Modifier.size(56.dp))
            Spacer(Modifier.width(16.dp))
        }
        Column(Modifier.weight(1f)) {
            Text("BlackWarden", color = C.TEXT, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text("ЗИМНИЙ ВАЙП — с первого декабря", color = C.YELLOW, fontSize = 12.sp)
            Spacer(Modifier.height(4.dp))
            Text(
                vm.pingText.value, color = if (vm.pingOnline.value) C.GREEN else C.RED, fontSize = 13.sp
            )
            Text(
                motdToAnnotated(vm.motdRaw.value, C.TEXT),
                color = C.TEXT,
                fontSize = 14.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        // ---------- карточка профиля (клик открывает профиль в лаунчере) ----------
        if (vm.accountNick.value.isNotEmpty()) {
            Row(Modifier.clickable { vm.showProfile() }
                .background(Color(0xF0161D15), RoundedCornerShape(14.dp))
                .border(1.dp, C.BORDER, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(36.dp).background(Color(0xFF1A2317), CircleShape).clip(CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    val av = vm.avatar.value
                    if (av != null) Image(av, null, Modifier.fillMaxSize().clip(CircleShape))
                    else Text("👤", fontSize = 16.sp)
                }
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(vm.accountNick.value, color = C.TEXT, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text("мой профиль", color = C.MUTED, fontSize = 10.sp)
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    "✕", color = C.MUTED, fontSize = 11.sp, modifier = Modifier.clickable { vm.confirmUnbind() })
            }
            Spacer(Modifier.width(12.dp))
        }

        // ---------- значок анонса ----------
        if (vm.pendingAnnounce != null) {
            Box(
                Modifier.size(40.dp).background(Color(0xFF4A2A1A), CircleShape)
                    .clickable { vm.showAnnounceDialog(vm.pendingAnnounce!!) }, contentAlignment = Alignment.Center
            ) { Text("🔔", fontSize = 18.sp) }
            Spacer(Modifier.width(12.dp))
        }

        // ---------- круглая кнопка обновления ----------
        val updColor = when (vm.updState.value) {
            UpdState.AVAILABLE, UpdState.DOWNLOADED -> C.BLUE
            UpdState.DOWNLOADING -> C.BORDER
            UpdState.IDLE -> Color(0xFF2B3A28)
        }
        val updText = when (vm.updState.value) {
            UpdState.AVAILABLE -> "⬇"
            else -> "↻"
        }

        // пульсация, когда есть доступное обновление
        val pulse = rememberInfiniteTransition(label = "pulse")
        val scaleValue by pulse.animateFloat(
            initialValue = 1f, targetValue = 1.12f, animationSpec = infiniteRepeatable(
                animation = tween(450, easing = LinearEasing), repeatMode = RepeatMode.Reverse
            ), label = "pulseScale"
        )
        val scaleMod = if (vm.updState.value == UpdState.AVAILABLE) Modifier.size(52.dp).scale(scaleValue)
        else Modifier.size(52.dp)

        Button(
            onClick = { vm.onUpdButton() },
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = updColor, contentColor = Color.White),
            modifier = scaleMod,
            contentPadding = PaddingValues(0.dp)
        ) { Text(updText, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
    }
}

@Composable
fun NewsSection(vm: AppVM, modifier: Modifier) {
    Column(modifier.padding(horizontal = 28.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Новости", color = C.TEXT, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(12.dp))
            Button(
                onClick = { vm.reloadContent() },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xF0161D15), contentColor = C.GREEN_SOFT),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
            ) { Text("⟳ Обновить", fontSize = 12.sp) }
        }
        Spacer(Modifier.height(8.dp))
        LazyColumn(
            Modifier.fillMaxSize().background(Color(0x40161D15), RoundedCornerShape(14.dp))
                .border(1.dp, C.BORDER, RoundedCornerShape(14.dp)),
            contentPadding = PaddingValues(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(vm.news.value) { item -> NewsCard(item) }
        }
    }
}

@Composable
fun NewsCard(item: NewsItem) {
    Row(
        Modifier.fillMaxWidth().background(Color(0xF0161D15), RoundedCornerShape(12.dp))
            .border(1.dp, C.BORDER, RoundedCornerShape(12.dp)).padding(14.dp), verticalAlignment = Alignment.Top
    ) {
        Text(item.icon, fontSize = 24.sp)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(item.title, color = C.GREEN, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            if (item.date.isNotBlank()) Text(item.date, color = C.MUTED, fontSize = 11.sp)
            if (item.body.isNotBlank()) Text(item.body, color = Color(0xFFCDD8C9), fontSize = 13.sp)
        }
    }
}

@Composable
fun BottomBar(vm: AppVM) {
    var nick by remember { mutableStateOf(vm.accountNick.value) }
    var version by remember { mutableStateOf(App.VERSIONS[0]) }
    var versionExpanded by remember { mutableStateOf(false) }

    // привязан ли аккаунт — кнопки регистрации и входа показываем только если нет
    val hasAccount = vm.accountNick.value.isNotEmpty()

    Column(
        Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color(0x8C0D130D), Color(0xEB0D130D))))
            .padding(horizontal = 28.dp, vertical = 18.dp), horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (!hasAccount) {
                Button(
                    onClick = { vm.showRegisterFlow(nick.trim()) }, colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xF0161D15), contentColor = C.GREEN_SOFT
                    ), shape = RoundedCornerShape(10.dp)
                ) { Text("Регистрация", fontSize = 14.sp) }

                Button(
                    onClick = { vm.showLoginDialog() }, colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xF0161D15), contentColor = C.GREEN_SOFT
                    ), shape = RoundedCornerShape(10.dp)
                ) { Text("Вход", fontSize = 14.sp) }
            }

            OutlinedTextField(
                value = nick,
                onValueChange = { nick = it },
                placeholder = { Text("Ник игрока", color = Color(0xFF5A675A), fontSize = 14.sp) },
                singleLine = true,
                modifier = Modifier.width(220.dp),
                shape = RoundedCornerShape(10.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = C.TEXT,
                    unfocusedTextColor = C.TEXT,
                    focusedBorderColor = C.GREEN_SOFT,
                    unfocusedBorderColor = C.BORDER,
                    focusedContainerColor = Color(0xF01A2317),
                    unfocusedContainerColor = Color(0xF01A2317)
                )
            )

            Box {
                Button(
                    onClick = { versionExpanded = true },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xF01A2317), contentColor = C.TEXT),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.height(52.dp)
                ) { Text(version, fontSize = 14.sp) }
                DropdownMenu(expanded = versionExpanded, onDismissRequest = { versionExpanded = false }) {
                    App.VERSIONS.forEach { v ->
                        DropdownMenuItem(text = { Text(v) }, onClick = { version = v; versionExpanded = false })
                    }
                }
            }

            Button(
                onClick = { vm.onPlay(nick, version) },
                colors = ButtonDefaults.buttonColors(containerColor = C.GREEN_DK, contentColor = Color.White),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.width(180.dp).height(52.dp)
            ) { Text("ИГРАТЬ", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
        }
        Spacer(Modifier.height(10.dp))
        Text(vm.status.value, color = C.MUTED, fontSize = 12.sp)
        Text(
            vm.accountLine.value, color = if (vm.accountLineGreen.value) C.GREEN else C.YELLOW, fontSize = 12.sp
        )
    }
}

// ================= ОКНО ПРОФИЛЯ (в лаунчере) =================

@Composable
fun ProfileOverlay(vm: AppVM) {
    val p = vm.profile.value
    Box(
        Modifier.fillMaxSize().background(Color(0x80000000)), contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.widthIn(max = 420.dp).background(Color(0xFA161D15), RoundedCornerShape(16.dp))
                .border(1.dp, C.BORDER, RoundedCornerShape(16.dp)).padding(30.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Профиль", color = C.GREEN, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Box(
                Modifier.size(72.dp).background(Color(0xFF1A2317), CircleShape).clip(CircleShape),
                contentAlignment = Alignment.Center
            ) {
                val av = vm.avatar.value
                if (av != null) Image(av, null, Modifier.fillMaxSize().clip(CircleShape))
                else Text("👤", fontSize = 28.sp)
            }
            Text(p?.name ?: vm.accountNick.value, color = C.TEXT, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            if (p == null) {
                Text("Загружаю данные…", color = C.MUTED, fontSize = 13.sp)
            } else {
                ProfileRow("Почта", p.email.ifBlank { "—" })
                ProfileRow("Способ входа", p.provider)
                ProfileRow("На сервере с", p.created.ifBlank { "—" })
                if (p.verified) Text("✅ Почта подтверждена", color = C.GREEN, fontSize = 12.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { App.openBrowser(App.PROFILE_URL) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xF01A2317), contentColor = C.GREEN_SOFT
                    ),
                    shape = RoundedCornerShape(10.dp)
                ) { Text("Открыть на сайте", fontSize = 13.sp) }
                Button(
                    onClick = { vm.profileOpen.value = false },
                    colors = ButtonDefaults.buttonColors(containerColor = C.GREEN_DK, contentColor = Color.White),
                    shape = RoundedCornerShape(10.dp)
                ) { Text("Закрыть", fontSize = 13.sp) }
            }
        }
    }
}

@Composable
fun ProfileRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = C.MUTED, fontSize = 13.sp)
        Text(value, color = C.TEXT, fontSize = 13.sp)
    }
}

// ================= ДИАЛОГИ =================

@Composable
fun DialogOverlay(vm: AppVM, spec: DialogSpec) {
    val fieldValues = remember(spec) { spec.inputs.map { it.value }.toMutableStateList() }
    Box(
        Modifier.fillMaxSize().background(Color(0x80000000)), contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.widthIn(max = 440.dp).background(Color(0xFA161D15), RoundedCornerShape(16.dp))
                .border(1.dp, C.BORDER, RoundedCornerShape(16.dp)).padding(30.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(spec.icon, fontSize = 28.sp)
            Text(spec.header, color = C.GREEN, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(spec.body, color = C.TEXT, fontSize = 14.sp)

            spec.inputs.forEachIndexed { i, inp ->
                OutlinedTextField(
                    value = fieldValues.getOrNull(i) ?: "",
                    onValueChange = { if (i < fieldValues.size) fieldValues[i] = it },
                    placeholder = { Text(inp.label, color = Color(0xFF5A675A), fontSize = 14.sp) },
                    singleLine = true,
                    visualTransformation = if (inp.password) PasswordVisualTransformation() else VisualTransformation.None,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = C.TEXT,
                        unfocusedTextColor = C.TEXT,
                        focusedBorderColor = C.GREEN_SOFT,
                        unfocusedBorderColor = C.BORDER,
                        focusedContainerColor = Color(0xF01A2317),
                        unfocusedContainerColor = Color(0xF01A2317)
                    )
                )
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                spec.actions.forEachIndexed { idx, (label, color) ->
                    Spacer(Modifier.width(10.dp))
                    Button(
                        onClick = {
                            if (spec.inputs.isEmpty()) {
                                vm.dialog.value = null
                                spec.onAction(idx)
                            } else {
                                val vals = fieldValues.toList()
                                vm.dialog.value = null
                                spec.onInput(idx, vals)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.White),
                        shape = RoundedCornerShape(8.dp)
                    ) { Text(label, fontSize = 13.sp) }
                }
            }
        }
    }
}

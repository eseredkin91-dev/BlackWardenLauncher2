package ru.blackwarden.launcher

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets

object ServerPing {

    class Status {
        var online: Boolean = false
        var portOpen: Boolean = false
        var motd: String = ""
        var playersOnline: Int = 0
        var playersMax: Int = 0
        var latencyMs: Long = 0
        var error: String = ""
        var version: String = ""
    }

    // от новых к старым: 1.21.5 … 1.8.9
    private val PROTOCOLS = intArrayOf(770, 769, 768, 767, 766, 765, 764, 763, 762, 758, 754, 340, 47)

    fun ping(host: String, port: Int): Status {
        val best = Status()
        for (proto in PROTOCOLS) {
            val st = tryPing(host, port, proto)
            if (st.online) return st
            if (st.portOpen) best.portOpen = true
            if (st.error.isNotEmpty()) best.error = st.error
        }
        if (best.error.isEmpty()) best.error = "нет ответа (таймаут)"
        return best
    }

    private fun tryPing(host: String, port: Int, protocol: Int): Status {
        val st = Status()
        val t0 = System.currentTimeMillis()
        try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), 2500)
                socket.soTimeout = 2500
                st.portOpen = true

                val out = DataOutputStream(socket.getOutputStream())
                val input = DataInputStream(socket.getInputStream())

                // --- handshake ---
                val hbuf = ByteArrayOutputStream()
                val h = DataOutputStream(hbuf)
                writeVarInt(h, 0x00)
                writeVarInt(h, protocol)
                writeString(h, host)
                h.writeShort(port)
                writeVarInt(h, 1)
                writePacket(out, hbuf.toByteArray())

                // --- status request ---
                val rbuf = ByteArrayOutputStream()
                val r = DataOutputStream(rbuf)
                writeVarInt(r, 0x00)
                writePacket(out, rbuf.toByteArray())

                // --- ответ ---
                readVarInt(input)
                val packetId = readVarInt(input)
                if (packetId != 0x00) throw IOException("пакет $packetId вместо статуса")
                val json = readString(input)

                val obj = JsonParser.parseString(json).asJsonObject

                val ver = if (obj.has("version")) obj.getAsJsonObject("version") else null
                if (ver != null && ver.has("name")) st.version = ver.get("name").asString

                val players = if (obj.has("players")) obj.getAsJsonObject("players") else null
                if (players != null) {
                    st.playersOnline = if (players.has("online")) players.get("online").asInt else 0
                    st.playersMax = if (players.has("max")) players.get("max").asInt else 0
                }

                st.motd = extractMotd(obj.get("description"))
                st.online = true
                st.latencyMs = System.currentTimeMillis() - t0
                println("[Ping] протокол $protocol — OK, версия ${st.version}, MOTD: ${st.motd}")
            }
        } catch (ex: java.net.SocketTimeoutException) {
            st.error = "сервер не ответил за 2.5 с"
            println("[Ping] протокол $protocol — ${st.error}")
        } catch (ex: java.io.EOFException) {
            st.error = "сервер разорвал соединение (EOF)"
            println("[Ping] протокол $protocol — ${st.error}")
        } catch (ex: java.net.SocketException) {
            st.error = "соединение сброшено: ${ex.message}"
            println("[Ping] протокол $protocol — ${st.error}")
        } catch (ex: Exception) {
            st.error = "${ex::class.java.simpleName}: ${ex.message}"
            println("[Ping] протокол $protocol — ${st.error}")
        }
        return st
    }

    private fun extractMotd(el: JsonElement?): String {
        if (el == null) return ""
        if (el.isJsonPrimitive) return el.asString
        if (el.isJsonObject) {
            val o = el.asJsonObject
            val sb = StringBuilder()
            if (o.has("text")) sb.append(o.get("text").asString)
            if (o.has("extra")) {
                for (part in o.getAsJsonArray("extra")) {
                    if (part.isJsonPrimitive) sb.append(part.asString)
                    else if (part.asJsonObject.has("text"))
                        sb.append(part.asJsonObject.get("text").asString)
                }
            }
            return sb.toString()
        }
        return ""
    }

    private fun writePacket(out: DataOutputStream, data: ByteArray) {
        val len = ByteArrayOutputStream()
        writeVarInt(DataOutputStream(len), data.size)
        out.write(len.toByteArray())
        out.write(data)
        out.flush()
    }

    private fun writeVarInt(out: DataOutputStream, valueIn: Int) {
        var value = valueIn
        while (true) {
            if ((value and 0x7F.inv()) == 0) { out.writeByte(value); return }
            out.writeByte((value and 0x7F) or 0x80)
            value = value ushr 7
        }
    }

    private fun readVarInt(input: DataInputStream): Int {
        var value = 0
        var shift = 0
        while (true) {
            val b = input.readByte()
            value = value or ((b.toInt() and 0x7F) shl shift)
            if ((b.toInt() and 0x80) == 0) return value
            shift += 7
            if (shift > 35) throw IOException("Слишком длинный VarInt")
        }
    }

    private fun writeString(out: DataOutputStream, s: String) {
        val b = s.toByteArray(StandardCharsets.UTF_8)
        writeVarInt(out, b.size)
        out.write(b)
    }

    private fun readString(input: DataInputStream): String {
        val len = readVarInt(input)
        val b = ByteArray(len)
        input.readFully(b)
        return String(b, StandardCharsets.UTF_8)
    }
}

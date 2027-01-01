package com.lw5.opc

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File

data class RouterConfig(val host: String, val username: String, val password: String, val port: Int) {
    fun valid() = host.isNotBlank() && host.none { it.isWhitespace() || it == '/' } &&
        username.isNotBlank() && password.isNotEmpty() && port in 1..65535

    // Keep credentials out of incidental diagnostics.
    override fun toString() = "$host:$port"

    companion object {
        fun parse(json: String): RouterConfig {
            val o = JSONObject(json)
            return RouterConfig(o.getString("host").trim(), o.getString("username").trim(),
                o.getString("password"), if (o.has("port")) o.getInt("port") else 22)
                .also { require(it.valid()) }
        }
    }
}

class ConfigStore(private val context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "config.json"))

    fun read(): RouterConfig? = synchronized(lock) {
        if (file.baseFile.exists()) return@synchronized runCatching {
            RouterConfig.parse(file.readFully().decodeToString())
        }.getOrNull()
        // Older OnePlus builds may reject external storage. Never gate internal storage on it.
        runCatching {
            val dir = context.getExternalFilesDir(null) ?: return@runCatching null
            RouterConfig.parse(File(dir, "config.json").readText())
        }.getOrNull()
    }

    fun import(uri: Uri): RouterConfig {
        val input = requireNotNull(context.contentResolver.openInputStream(uri))
        val data = input.buffered().use { stream ->
            val buf = ByteArray(16385)
            var n = 0
            while (n < buf.size) {
                val count = stream.read(buf, n, buf.size - n)
                if (count < 0) break
                n += count
            }
            require(n < buf.size)
            String(buf, 0, n, Charsets.UTF_8)
        }
        return RouterConfig.parse(data)
    }

    fun save(config: RouterConfig) = synchronized(lock) {
        require(config.valid())
        val bytes = JSONObject().put("host", config.host).put("username", config.username)
            .put("password", config.password).put("port", config.port).toString().toByteArray()
        val out = file.startWrite()
        try {
            out.write(bytes)
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }
    private companion object { val lock = Any() }
}

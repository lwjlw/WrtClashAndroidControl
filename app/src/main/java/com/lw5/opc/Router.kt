package com.lw5.opc

import android.content.Context
import android.net.ConnectivityManager
import android.os.SystemClock
import android.service.quicksettings.TileService
import android.content.ComponentName
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream
import java.io.IOException

internal fun RouterConfig.connect(): Session {
    val session = JSch().getSession(username, host, port)
    session.setConfig("StrictHostKeyChecking", "no")
    session.setPassword(password)
    session.timeout = 8000
    try {
        session.connect(3500)
        return session
    } catch (e: Exception) {
        session.disconnect()
        throw e
    }
}

internal suspend fun Session.execute(command: String, timeout: Long = 8000): CommandResult {
    val channel = openChannel("exec") as ChannelExec
    try {
        val output = ByteArrayOutputStream()
        channel.setCommand(command)
        channel.setOutputStream(output)
        channel.setErrStream(null)
        channel.connect(3500)
        val deadline = SystemClock.elapsedRealtime() + timeout
        while (!channel.isClosed) {
            if (SystemClock.elapsedRealtime() > deadline) throw IOException("命令超时")
            delay(80)
        }
        return CommandResult(channel.exitStatus, output.toString("UTF-8").trim())
    } finally {
        channel.disconnect()
    }
}

object Router {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private var session: Session? = null
    private var key: RouterConfig? = null
    private var network: android.net.Network? = null
    private var idleJob: Job? = null
    private val current = MutableStateFlow(Snapshot(Status.UNKNOWN))
    val state = current.asStateFlow()
    private val working = MutableStateFlow(false)
    val busy = working.asStateFlow()

    private fun reset() {
        session?.disconnect()
        session = null
        key = null
    }

    private fun publish(status: Status, message: String = "") {
        current.value = Snapshot(status, message, SystemClock.elapsedRealtime())
    }

    private suspend fun readStatus(ssh: Session): Status =
        serviceState(ssh.execute("/etc/init.d/openclash status"))

    suspend fun save(context: Context, config: RouterConfig) = withContext(Dispatchers.IO) {
        lock.withLock {
            ConfigStore(context).save(config)
            reset()
            current.value = Snapshot(Status.UNKNOWN)
        }
        refresh(context, true)
    }

    suspend fun refresh(context: Context, force: Boolean = false) = withContext(Dispatchers.IO) {
        if (!force && lock.isLocked) return@withContext
        lock.withLock { operate(context, false, force) }
    }

    // A click belongs to the user, even when the shade closes or the activity stops.
    fun toggle(context: Context, expected: Status? = null) {
        val app = context.applicationContext
        if (!working.compareAndSet(false, true)) return
        scope.launch {
            try {
                lock.withLock { operate(app, true, true, expected) }
            } finally {
                working.value = false
                runCatching { TileService.requestListeningState(app,
                    ComponentName(app, ClashToggleTileService::class.java)) }
            }
        }
    }

    private suspend fun operate(context: Context, toggle: Boolean, force: Boolean,
                                expected: Status? = null) {
        val config = ConfigStore(context).read()
        if (config == null) {
            reset()
            publish(Status.UNSET, "请填写路由器信息")
            return
        }
        val active = context.getSystemService(ConnectivityManager::class.java).activeNetwork
        if (config != key || active != network) reset()
        val age = SystemClock.elapsedRealtime() - state.value.time
        if (!force && session?.isConnected == true && age < 15000) return
        idleJob?.cancel()
        var sent = false
        try {
            fun open() = config.connect().also {
                session = it
                key = config
                network = active
            }
            val cached = session?.takeIf { it.isConnected }
            var ssh = cached ?: open()
            // A reused session may have expired. Only retry the read, never a mutation.
            val actual = try {
                readStatus(ssh)
            } catch (e: Exception) {
                if (e is CancellationException || cached == null) throw e
                reset()
                ssh = open()
                readStatus(ssh)
            }
            val target = opposite(actual)
            if (target == null) {
                publish(actual, "无法确认服务状态，请检查 OpenClash")
                return
            }
            if (toggle) {
                if (expected != null && expected != actual) {
                    publish(actual, "状态已变化，请重新确认")
                    return
                }
                publish(if (target == Status.RUNNING) Status.STARTING else Status.STOPPING)
                sent = true
                val result = ssh.execute(commandFor(target), 30000)
                if (result.exit != 0) {
                    publish(Status.ERROR, "切换命令失败（${result.exit}），请刷新")
                    return
                }
                repeat(8) {
                    delay(1250)
                    if (readStatus(ssh) == target) {
                        publish(target)
                        return
                    }
                }
                publish(Status.UNKNOWN, "暂未确认切换结果，请刷新")
            } else publish(actual)
        } catch (e: CancellationException) {
            reset()
            throw e
        } catch (e: Exception) {
            reset()
            if (sent) publish(Status.UNKNOWN, "连接中断，请刷新确认切换结果")
            else publish(Status.OFFLINE, if (e.message?.contains("Auth fail") == true)
                "SSH 登录失败，请检查账号和密码" else "请检查网络、路由器地址和 SSH 端口")
        } finally {
            idleJob = scope.launch { delay(60000); lock.withLock { reset() } }
        }
    }
}

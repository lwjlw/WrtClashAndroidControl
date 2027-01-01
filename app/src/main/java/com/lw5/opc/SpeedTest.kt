package com.lw5.opc

import com.jcraft.jsch.ChannelExec
import kotlinx.coroutines.*
import java.net.InetSocketAddress
import kotlin.random.Random

// Foreground, single-use server. The watchdog bounds the lifetime even if SSH drops.
// The child PID is scoped to this invocation; other iperf3 services are untouched.
suspend fun measure(config: RouterConfig, mode: Mode): Measurement = withContext(Dispatchers.IO) {
    val ssh = config.connect()
    try {
        val port = Random.nextInt(30000, 45000)
        val channel = ssh.openChannel("exec") as ChannelExec
        try {
            channel.setCommand("""
                iperf3 -s -1 -p $port &
                server=$!
                ( sleep 18; kill "${'$'}server" 2>/dev/null ) </dev/null >/dev/null 2>&1 &
                timer=$!
                wait "${'$'}server"
                kill "${'$'}timer" 2>/dev/null
            """.trimIndent())
            channel.setOutputStream(null)
            channel.connect(3500)
            delay(600)
            check(!channel.isClosed)
            IperfClient(InetSocketAddress(config.host, port)).run(mode)
        } finally {
            channel.disconnect()
        }
    } finally {
        ssh.disconnect()
    }
}

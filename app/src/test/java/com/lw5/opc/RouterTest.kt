package com.lw5.opc

import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class RouterTest {
    @Test fun stoppedBeforeRunning() {
        for (s in listOf("inactive", "not active", "not running", "stopped")) {
            assertEquals(Status.STOPPED, serviceState(CommandResult(3, s)))
        }
        assertEquals(Status.RUNNING, serviceState(CommandResult(0, "running")))
    }

    @Test fun unknownNeverToggles() {
        for (s in listOf("", "1", "command not found", "failed", "active with no instances", "unknown")) {
            assertNull(opposite(serviceState(CommandResult(0, s))))
        }
        assertNull(opposite(serviceState(CommandResult(127, "running"))))
        assertNull(opposite(Status.STARTING))
        assertEquals(Status.STOPPED, opposite(Status.RUNNING))
        assertEquals(Status.RUNNING, opposite(Status.STOPPED))
    }

    @Test fun legacyJson() {
        val cfg = RouterConfig.parse("""{"host":"192.168.1.1","username":"root","password":"test"}""")
        assertEquals(22, cfg.port)
        assertFalse(cfg.copy(port = 0).valid())
        assertFalse(cfg.copy(password = "").valid())
        assertFalse(cfg.toString().contains("test"))
    }

    @Test fun loopback() {
        val binary = System.getenv("IPERF3_TEST_BIN")
        assumeTrue(!binary.isNullOrEmpty())
        for (mode in Mode.entries) {
            val port = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }
            val server = ProcessBuilder(binary, "-s", "-1", "-B", "127.0.0.1", "-p", port.toString())
                .redirectErrorStream(true).start()
            try {
                Thread.sleep(500)
                val result = runBlocking { IperfClient(InetSocketAddress("127.0.0.1", port), 1).run(mode) }
                println("$mode $result")
                assertTrue(result.mbps > 0)
                assertTrue(result.loss in 0.0..100.0)
            } finally {
                server.destroy()
            }
        }
    }
}

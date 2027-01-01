package com.lw5.opc

import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.*
import java.nio.ByteBuffer
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.util.UUID
import java.util.concurrent.locks.LockSupport
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

enum class Mode(val title: String) { UP("TCP 上传"), DOWN("TCP 下载"), UDP("UDP 上行") }
data class Measurement(val mbps: Double, val loss: Double, val jitterMs: Double)

// Single-stream iperf3 client. The control connection exchanges length-prefixed JSON.
// Only the phone opens data connections. No SSH tunnel or remote client is involved.
class IperfClient(private val address: InetSocketAddress, private val seconds: Int = 5) {
    private val cookie = (UUID.randomUUID().toString() + '\u0000').toByteArray()
    private var bytes = 0L
    private var packets = 0
    private var elapsed = 0.0

    suspend fun run(mode: Mode): Measurement = Socket().use { control ->
        control.connect(address, 2000)
        control.soTimeout = 3000
        control.tcpNoDelay = true
        val input = DataInputStream(control.getInputStream())
        val out = DataOutputStream(control.getOutputStream())
        fun expect(code: Int) {
            val actual = input.readUnsignedByte()
            check(actual == code) { "iperf3: expected $code, received $actual" }
        }
        fun send(json: JSONObject) {
            val body = json.toString().toByteArray()
            out.writeInt(body.size)
            out.write(body)
        }
        out.write(cookie)
        expect(9) // PARAM_EXCHANGE
        val udp = mode == Mode.UDP
        val params = JSONObject().put(if (udp) "udp" else "tcp", true)
            .put("time", seconds).put("parallel", 1).put("omit", 0)
            .put("len", if (udp) UDP_SIZE else 128 * 1024)
        if (mode == Mode.DOWN) params.put("reverse", true)
        if (udp) params.put("bandwidth", UDP_RATE)
        send(params)
        expect(10) // CREATE_STREAMS
        fun start() { expect(1); expect(2) }
        fun finish(): Measurement {
            out.writeByte(4) // TEST_END
            expect(13)
            val stream = JSONObject().put("id", 1).put("bytes", bytes).put("retransmits", -1)
                .put("jitter", 0).put("errors", 0).put("packets", packets)
                .put("omitted_packets", 0).put("omitted_errors", 0)
                .put("start_time", 0).put("end_time", elapsed)
            send(JSONObject().put("cpu_util_total", 0).put("cpu_util_user", 0)
                .put("cpu_util_system", 0).put("sender_has_retransmits", -1)
                .put("streams", JSONArray().put(stream)))
            val n = input.readInt()
            require(n in 1..1048576)
            val response = ByteArray(n)
            input.readFully(response)
            val remote = JSONObject(String(response, Charsets.UTF_8))
                .getJSONArray("streams").getJSONObject(0)
            expect(14)
            out.writeByte(16)
            val received = if (mode == Mode.DOWN) bytes else remote.getLong("bytes")
            check(received > 0)
            val lost = if (udp) (packets - received / UDP_SIZE).coerceAtLeast(0) else 0L
            return Measurement(received * 8.0 / elapsed / 1e6,
                if (udp) lost * 100.0 / packets else 0.0, remote.optDouble("jitter", 0.0) * 1000)
        }
        if (udp) DatagramSocket().use { socket ->
            socket.connect(address)
            socket.soTimeout = 2500
            socket.send(DatagramPacket("9876".toByteArray(), 4))
            socket.receive(DatagramPacket(ByteArray(128), 128))
            start()
            sendUdp(socket)
            finish()
        } else SocketChannel.open().use { channel ->
            channel.socket().connect(address, 2000)
            channel.socket().getOutputStream().write(cookie)
            start()
            transfer(channel, mode == Mode.DOWN)
            finish()
        }
    }

    private suspend fun transfer(channel: SocketChannel, download: Boolean) {
        val data = ByteBuffer.allocateDirect(128 * 1024)
        channel.configureBlocking(false)
        Selector.open().use { selector ->
            channel.register(selector, if (download) SelectionKey.OP_READ else SelectionKey.OP_WRITE)
            val start = System.nanoTime()
            while (System.nanoTime() - start < seconds * 1_000_000_000L) {
                currentCoroutineContext().ensureActive()
                data.clear()
                val count = if (download) channel.read(data) else channel.write(data)
                check(count >= 0)
                if (count == 0) {
                    selector.select(50)
                    selector.selectedKeys().clear()
                }
                bytes += count
            }
            elapsed = (System.nanoTime() - start) / 1e9
        }
    }

    private suspend fun sendUdp(socket: DatagramSocket) {
        val data = ByteBuffer.allocate(UDP_SIZE)
        val packet = DatagramPacket(data.array(), UDP_SIZE)
        val start = System.nanoTime()
        val interval = UDP_SIZE * 8_000_000_000L / UDP_RATE
        val epoch = System.currentTimeMillis() * 1000L
        while (System.nanoTime() - start < seconds * 1_000_000_000L) {
            currentCoroutineContext().ensureActive()
            val us = epoch + (System.nanoTime() - start) / 1000
            data.putInt(0, (us / 1000000).toInt())
            data.putInt(4, (us % 1000000).toInt())
            data.putInt(8, ++packets)
            socket.send(packet)
            bytes += UDP_SIZE
            LockSupport.parkNanos(start + packets * interval - System.nanoTime())
        }
        elapsed = (System.nanoTime() - start) / 1e9
    }

    private companion object {
        const val UDP_SIZE = 1200
        const val UDP_RATE = 10_000_000
    }
}

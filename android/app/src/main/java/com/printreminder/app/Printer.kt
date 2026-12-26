package com.printreminder.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

enum class Link(val text: String) {
    NOT_SET("No printer set up"), CHECKING("Checking"), CONNECTED("Connected"),
    DISCONNECTED("Disconnected"), NO_PAPER("Out of paper"), COVER_OPEN("Cover open"), ERROR("Printer error"),
}

sealed interface SendResult {
    data object Printed : SendResult
    /** Called off just before anything was sent. */
    data object Cancelled : SendResult
    /** Nothing reached the printer, so trying again later is safe. */
    data class NotSent(val link: Link) : SendResult
    /** Some or all of the data went out but the printer never confirmed it. */
    data object Unknown : SendResult
}

/** Talks ESC/POS straight to the printer's Ethernet port. */
class Printer(private val context: Context) {
    // The printer accepts one connection at a time.
    private val lock = Mutex()

    suspend fun status(host: String, port: Int): Link = lock.withLock {
        withContext(Dispatchers.IO) {
            if (host.isBlank()) return@withContext Link.NOT_SET
            try { open(host, port).use { probe(it).first } } catch (_: IOException) { Link.DISCONNECTED }
        }
    }

    suspend fun send(host: String, port: Int, data: ByteArray, beforeSend: () -> Boolean): SendResult = lock.withLock {
        withContext(Dispatchers.IO) {
            if (host.isBlank()) return@withContext SendResult.NotSent(Link.NOT_SET)
            val socket = try { open(host, port) } catch (_: IOException) { return@withContext SendResult.NotSent(Link.DISCONNECTED) }
            socket.use { s ->
                val (link, answers) = try { probe(s) } catch (_: IOException) { return@withContext SendResult.NotSent(Link.DISCONNECTED) }
                if (link != Link.CONNECTED) return@withContext SendResult.NotSent(link)
                if (!beforeSend()) return@withContext SendResult.Cancelled
                try {
                    s.getOutputStream().apply {
                        write(data)
                        // GS r 1 is handled in order, so its reply means everything before it was processed.
                        write(byteArrayOf(0x1D, 0x72, 0x01))
                        flush()
                    }
                    s.soTimeout = 20_000
                    when {
                        !answers -> { s.shutdownOutput(); SendResult.Printed }
                        s.getInputStream().read() >= 0 -> SendResult.Printed
                        else -> SendResult.Unknown
                    }
                } catch (_: IOException) {
                    SendResult.Unknown
                }
            }
        }
    }

    private fun open(host: String, port: Int): Socket {
        val s = Socket()
        try {
            // Use Wi-Fi even when Android currently prefers mobile data.
            wifi()?.bindSocket(s)
            s.connect(InetSocketAddress(host, port), 3_000)
            s.soTimeout = 1_500
            return s
        } catch (e: Exception) {
            s.close()
            throw e as? IOException ?: IOException(e)
        }
    }

    /** Asks for cover and paper state. Second value: whether this printer answers status requests at all. */
    private fun probe(s: Socket): Pair<Link, Boolean> {
        fun ask(n: Int): Int? = try {
            s.getOutputStream().apply { write(byteArrayOf(0x10, 0x04, n.toByte())); flush() }
            s.getInputStream().read().also { if (it < 0) throw IOException("closed") }
        } catch (_: SocketTimeoutException) { null }

        val offline = ask(2) ?: return Link.CONNECTED to false
        val paper = ask(4) ?: 0
        return when {
            offline and 0x04 != 0 -> Link.COVER_OPEN
            paper and 0x60 != 0 || offline and 0x20 != 0 -> Link.NO_PAPER
            offline and 0x40 != 0 -> Link.ERROR
            else -> Link.CONNECTED
        } to true
    }

    private val cm get() = context.getSystemService(ConnectivityManager::class.java)

    @Suppress("DEPRECATION")
    private fun wifi() = cm.allNetworks.firstOrNull {
        cm.getNetworkCapabilities(it)?.run {
            hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        } == true
    }

    /** Finds devices on this Wi-Fi with the raw printing port open. Only connects, sends nothing. */
    suspend fun discover(port: Int): List<String> = withContext(Dispatchers.IO) {
        val net = wifi() ?: return@withContext emptyList()
        val own = cm.getLinkProperties(net)?.linkAddresses?.map { it.address }?.filterIsInstance<Inet4Address>()?.firstOrNull()
            ?: return@withContext emptyList()
        val base = own.hostAddress!!.substringBeforeLast('.')
        val gate = Semaphore(48)
        coroutineScope {
            (1..254).map { "$base.$it" }.filter { it != own.hostAddress }.map { ip ->
                async {
                    gate.withPermit {
                        try { Socket().use { net.bindSocket(it); it.connect(InetSocketAddress(ip, port), 700); ip } } catch (_: IOException) { null }
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }
}

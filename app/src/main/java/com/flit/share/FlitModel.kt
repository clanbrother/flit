package com.flit.share

import android.app.Application
import android.content.Context
import android.net.Network
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CompletableFuture
import kotlin.concurrent.thread

enum class Screen { HOME, PICK, CONNECT, RECEIVE, TRANSFER, DONE }

class Request(val sender: String, val summary: String, val answer: CompletableFuture<Boolean>)

class FlitModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("flit", Context.MODE_PRIVATE)
    /** The name other phones see. Empty until the first-run screen is finished. */
    var deviceName by mutableStateOf(prefs.getString("name", "") ?: "")
        private set
    val suggestedName: String =
        Settings.Global.getString(app.contentResolver, Settings.Global.DEVICE_NAME) ?: Build.MODEL

    fun saveName(name: String) {
        deviceName = name.trim().take(24)
        prefs.edit().putString("name", deviceName).apply()
    }

    private val history = History(app)
    var recent by mutableStateOf(history.load())
        private set

    private fun remember(files: List<Header>, peer: String, sent: Boolean) {
        recent = history.add(Record(recordTitle(files), peer, sent, System.currentTimeMillis()))
    }

    var screen by mutableStateOf(Screen.HOME)
    var apps by mutableStateOf(listOf<Pick>())
    var photos by mutableStateOf(listOf<Media>())
    var videos by mutableStateOf(listOf<Media>())
    var received by mutableStateOf(listOf<Media>())
    var viewing by mutableStateOf<Media?>(null)

    var update by mutableStateOf<Update?>(null)
    var updateProgress by mutableStateOf<Float?>(null)
    private var lastCheck = 0L

    /** Runs each time Flit comes to the front, at most once in ten minutes. */
    fun checkUpdate() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (lastCheck != 0L && now - lastCheck < 10 * 60_000) return
        lastCheck = now
        thread {
            val found = runCatching { findUpdate(getApplication()) }
            // Offline or rate limited: try again next time.
            main.post { found.onSuccess { update = it }.onFailure { lastCheck = 0L } }
        }
    }

    fun installUpdate() {
        val target = update ?: return
        if (updateProgress != null) return
        updateProgress = 0f
        thread {
            val context = getApplication<Application>()
            runCatching {
                val apk = download(context, target) { p -> main.post { updateProgress = p } }
                main.post {
                    updateProgress = null
                    runCatching { install(context, listOf(apk)) }.onFailure { error = "Update failed: ${it.message}" }
                }
            }.onFailure {
                main.post {
                    updateProgress = null
                    error = "Update failed: ${it.message}"
                }
            }
        }
    }

    fun loadGallery() = thread {
        val context = getApplication<Application>()
        val mine = runCatching {
            loadMedia(context, video = false, receivedOnly = true) + loadMedia(context, video = true, receivedOnly = true)
        }.getOrDefault(emptyList())
        val allowed = canSeeMedia(context)
        val p = if (allowed) runCatching { loadMedia(context, video = false) }.getOrDefault(emptyList()) else emptyList()
        val v = if (allowed) runCatching { loadMedia(context, video = true) }.getOrDefault(emptyList()) else emptyList()
        main.post {
            received = mine
            photos = p
            videos = v
        }
    }
    val files = mutableStateListOf<Pick>()
    val selected = mutableStateListOf<String>()
    var ticket by mutableStateOf<Ticket?>(null)
    var code by mutableStateOf("")
    var bluetoothReady by mutableStateOf(false)
    var status by mutableStateOf("")
    var error by mutableStateOf<String?>(null)
    var done by mutableStateOf(0L)
    var total by mutableStateOf(0L)
    var speed by mutableStateOf(0.0)
    var sending by mutableStateOf(false)
    var request by mutableStateOf<Request?>(null)
    var justReceived by mutableStateOf(setOf<String>())
    var receivedApps by mutableStateOf(listOf<Pair<String, List<File>>>())

    private val main = Handler(Looper.getMainLooper())
    private val link = HotLink(app)
    private val joiner = Joiner(app)
    private val beacon = CodeBeacon(app)
    private val finder = CodeFinder(app)
    private var server: ServerSocket? = null
    private var socket: Socket? = null
    @Volatile private var session = 0
    private var startedAt = 0L
    private var lastUpdate = 0L

    fun loadApps() {
        if (apps.isNotEmpty()) return
        thread { installedApps(getApplication()).let { main.post { apps = it } } }
    }

    fun addFiles(uris: List<Uri>) {
        uris.mapNotNull { filePick(getApplication(), it) }.forEach { pick ->
            if (files.none { it.id == pick.id }) files.add(pick)
            if (pick.id !in selected) selected.add(pick.id)
        }
    }

    fun toggle(id: String) {
        if (!selected.remove(id)) selected.add(id)
    }

    fun chosen(): List<Pick> {
        val context = getApplication<Application>()
        val media = (photos + videos).filter { it.id in selected }.map { it.pick(context) }
        return (apps + media + files).filter { it.id in selected }.distinctBy { it.id }
    }

    fun home() {
        stopAll()
        screen = Screen.HOME
        loadGallery()
    }

    fun openPick() {
        stopAll()
        loadApps()
        loadGallery()
        screen = Screen.PICK
    }

    fun openConnect() {
        stopAll()
        status = ""
        screen = Screen.CONNECT
    }

    /* Receiving */

    fun startReceiving() {
        stopAll()
        val mine = session
        val t = Ticket.random().copy(name = deviceName)
        val c = Ticket.randomCode()
        ticket = null
        code = c
        status = "Starting Wi-Fi Direct"
        screen = Screen.RECEIVE
        link.start(t, onReady = {
            if (mine != session) return@start
            ticket = t
            status = ""
            bluetoothReady = runCatching { beacon.start(c, t) }.getOrDefault(false)
            listen(t.token, mine)
        }, onError = { fail(mine, it) })
    }

    private fun listen(token: String, mine: Int) = thread {
        var inbox: Inbox? = null
        try {
            val s = ServerSocket(Protocol.PORT).also { server = it }
            s.use {
                while (mine == session) {
                    val client = s.accept()
                    socket = client
                    val box = Inbox(getApplication()).also { inbox = it }
                    var accepted = false
                    var from = ""
                    var headers = listOf<Header>()
                    try {
                        client.use {
                            headers = Protocol.receive(client, token, { sender, list ->
                                accepted = ask(sender, list, mine)
                                from = sender
                                if (accepted) begin(mine, false, "Receiving from $sender")
                                accepted
                            }, box::open, { d, all -> progress(mine, d, all) })
                        }
                    } catch (e: Exception) {
                        box.discard()
                        // A stray or declined connection must not end receiving.
                        if (!accepted) continue
                        throw e
                    }
                    val apps = box.finish()
                    main.post {
                        remember(headers, from, false)
                        if (mine != session) return@post
                        receivedApps = apps
                        sending = false
                        justReceived = headers.filter { it.group.isEmpty() }.map { it.name }.toSet()
                        loadGallery()
                        screen = Screen.DONE
                        link.stop()
                        beacon.stop()
                    }
                    break
                }
            }
        } catch (e: Exception) {
            inbox?.discard()
            fail(mine, e.message ?: "Receiving failed")
        }
    }

    private fun ask(sender: String, list: List<Header>, mine: Int): Boolean {
        val answer = CompletableFuture<Boolean>()
        val size = list.sumOf { it.size }
        val names = list.map { if (it.group.isEmpty()) it.name else it.group.substringBefore('|') + " (app)" }.distinct()
        val summary = names.take(5).joinToString("\n") + (if (names.size > 5) "\nand ${names.size - 5} more" else "") + "\n${sizeText(size)}"
        main.post { if (mine == session) request = Request(sender, summary, answer) else answer.complete(false) }
        return answer.get()
    }

    fun answer(yes: Boolean) {
        request?.answer?.complete(yes)
        request = null
    }

    /* Sending */

    fun connectByCode(typed: String) {
        status = "Looking for $typed over Bluetooth"
        error = null
        val mine = session
        finder.find(typed, onTicket = { if (mine == session) connect(it) }, onError = { if (mine == session) { status = ""; error = it } })
    }

    fun connectByQr(text: String) {
        val t = Ticket.decode(text) ?: run { error = "That is not a Flit code"; return }
        connect(t)
    }

    private fun connect(t: Ticket) {
        val mine = session
        status = "Joining over Wi-Fi. Tap Connect if Android asks."
        error = null
        joiner.join(t, onJoined = { network -> send(network, t, mine) }, onError = { fail(mine, it) })
    }

    private fun send(network: Network, t: Ticket, mine: Int) = thread {
        try {
            val items = chosen().flatMap { it.parts() }
            val s = open(network)
            socket = s
            main.post { if (mine == session) status = "Waiting for the receiver to accept" }
            s.use {
                var started = false
                Protocol.send(s, t.token, deviceName, items) { d, all ->
                    if (!started) { started = true; begin(mine, true, "Sending") }
                    progress(mine, d, all)
                }
            }
            main.post {
                remember(items.map { it.header }, t.name.ifEmpty { "another phone" }, true)
                if (mine != session) return@post
                receivedApps = emptyList()
                sending = true
                screen = Screen.DONE
                joiner.stop()
            }
        } catch (e: Exception) {
            fail(mine, e.message ?: "Sending failed")
        }
    }

    /** The receiver's address can take a moment to answer after joining. */
    private fun open(network: Network): Socket {
        var last: Exception? = null
        repeat(10) {
            try {
                val s = network.socketFactory.createSocket()
                s.connect(InetSocketAddress("192.168.49.1", Protocol.PORT), 3000)
                return s
            } catch (e: Exception) {
                last = e
                Thread.sleep(500)
            }
        }
        throw last ?: IllegalStateException("No connection")
    }

    /* Shared */

    private fun begin(mine: Int, isSending: Boolean, title: String) {
        startedAt = SystemClock.elapsedRealtime()
        lastUpdate = 0L
        main.post {
            if (mine != session) return@post
            sending = isSending
            status = title
            done = 0L
            total = 0L
            speed = 0.0
            screen = Screen.TRANSFER
        }
    }

    private fun progress(mine: Int, d: Long, all: Long) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastUpdate < 100 && d < all) return
        lastUpdate = now
        val rate = d / 1_000_000.0 / maxOf(0.001, (now - startedAt) / 1000.0)
        main.post {
            if (mine != session) return@post
            done = d
            total = all
            speed = rate
        }
    }

    private fun fail(mine: Int, message: String) {
        main.post {
            if (mine != session) return@post
            stopAll()
            screen = Screen.HOME
            error = message
        }
    }

    private fun stopAll() {
        session++
        request?.answer?.complete(false)
        request = null
        error = null
        ticket = null
        finder.stop()
        beacon.stop()
        joiner.stop()
        runCatching { socket?.close() }
        runCatching { server?.close() }
        socket = null
        server = null
        link.stop()
    }

    override fun onCleared() = stopAll()
}

fun sizeText(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1e9)
    bytes >= 1_000_000 -> "%.0f MB".format(bytes / 1e6)
    else -> "${maxOf(1L, bytes / 1000)} KB"
}

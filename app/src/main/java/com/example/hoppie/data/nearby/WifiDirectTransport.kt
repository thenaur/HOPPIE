package com.example.hoppie.data.nearby

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceInfo
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceRequest
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import com.example.hoppie.data.local.ProfilePreferencesStore
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal fun logWifiDirect(message: String) {
    logNearby("[WiFiDirect] $message")
}

internal class WifiDirectTransport(
    context: Context,
    private val state: () -> SessionState
) : NearbyTransport {
    private data class DiscoveredService(
        val id: String,
        val deviceAddress: String,
        val name: String,
        val port: Int,
        val ssid: String?,
        val passphrase: String?
    )

    private val app = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val wifiManager = app.getSystemService(WifiManager::class.java)
    private val p2pManager = app.getSystemService(WifiP2pManager::class.java)
    private val currentLink = MutableStateFlow<TransferLink?>(null)
    val link = currentLink.asStateFlow()

    private val discovered = ConcurrentHashMap<String, DiscoveredService>()
    private var channel: WifiP2pManager.Channel? = null
    private var receiverRegistered = false
    private var scope: CoroutineScope? = null
    private var discoveryRefreshJob: Job? = null
    private var connectJob: Job? = null
    private var serverSocket: ServerSocket? = null
    private var socket: Socket? = null
    private var output: DataOutputStream? = null
    private val writeMutex = Mutex()

    private var activeEvents: NearbyTransport.Events? = null
    private var activeRole: NearbyRole? = null
    private var activePeer: Peer? = null
    private var localAccepted = false
    private var remoteAccepted = false
    private var localDeclined = false
    private var connectionEstablished = false
    private var connectionInfoWaiter: CompletableDeferred<WifiP2pInfo>? = null
    private val deviceModelName: String
        get() = ProfilePreferencesStore.readDeviceName(app)

    private val p2pReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    val p2p = p2pManager ?: return
                    val ch = channel ?: return
                    val p2pInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(WifiP2pManager.EXTRA_WIFI_P2P_INFO, WifiP2pInfo::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(WifiP2pManager.EXTRA_WIFI_P2P_INFO)
                    }
                    if (p2pInfo?.groupFormed == true && p2pInfo.groupOwnerAddress != null) {
                        connectionInfoWaiter?.complete(p2pInfo)
                    } else {
                        requestConnectionInfo(p2p, ch)
                    }
                }
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val p2pState = intent.getIntExtra(
                        WifiP2pManager.EXTRA_WIFI_STATE,
                        WifiP2pManager.WIFI_P2P_STATE_DISABLED
                    )
                    if (p2pState == WifiP2pManager.WIFI_P2P_STATE_DISABLED && activeEvents != null) {
                        postFailure("Wi-Fi was turned off. Please enable Wi-Fi to continue.")
                    }
                }
            }
        }
    }

    override fun start(role: NearbyRole, mode: NearbyTransportMode, events: NearbyTransport.Events) {
        if (mode != NearbyTransportMode.WifiDirect) {
            events.failed("Wi-Fi Direct transport called with wrong mode.")
            return
        }
        val wifi = wifiManager
        if (wifi == null || !wifi.isWifiEnabled) {
            events.failed("Wi-Fi is required to transfer files without Bluetooth. Please turn on Wi-Fi and try again.")
            return
        }
        val p2p = p2pManager
        if (p2p == null) {
            events.failed("Wi-Fi Direct is not supported on this device.")
            return
        }
        val ch = p2p.initialize(app, Looper.getMainLooper(), null)
        if (ch == null) {
            events.failed("Wi-Fi Direct could not be initialized on this device.")
            return
        }
        resetState()
        channel = ch
        activeEvents = events
        activeRole = role
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        registerP2pReceiver()

        when (role) {
            NearbyRole.Advertiser -> startAdvertising(p2p, ch, events)
            NearbyRole.Discoverer -> startDiscovery(p2p, ch, events)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startAdvertising(
        p2p: WifiP2pManager,
        ch: WifiP2pManager.Channel,
        events: NearbyTransport.Events
    ) {
        val currentScope = scope ?: return
        currentScope.launch {
            try {
                val server = ServerSocket(0)
                serverSocket = server
                val port = server.localPort
                logWifiDirect("advertiser server listening on port=$port")

                clearP2pState(p2p, ch)
                val created = createP2pGroupWithRetry(p2p, ch)
                if (!created) {
                    postFailure("Could not start Wi-Fi Direct group. Make sure Wi-Fi is on and try again.")
                    return@launch
                }
                val group = awaitGroupInfo(p2p, ch)
                val token = UUID.randomUUID().toString().replace("-", "").take(8)
                val txtRecord = buildMap {
                    put("app", "hoppie")
                    put("n", deviceModelName.take(32))
                    put("p", port.toString())
                    put("t", token)
                    group?.networkName?.takeIf { it.isNotBlank() }?.let { put("s", it) }
                    group?.passphrase?.takeIf { it.isNotBlank() }?.let { put("k", it) }
                }
                val serviceInfo = WifiP2pDnsSdServiceInfo.newInstance("hoppie", "_hoppie._tcp", txtRecord)
                val added = awaitAction { listener -> p2p.addLocalService(ch, serviceInfo, listener) }
                if (!added) {
                    postFailure("Could not advertise HOPPIE over Wi-Fi Direct.")
                    return@launch
                }
                logWifiDirect("advertiser service registered port=$port hasGroup=${group != null}")
                onMain {
                    if (activeEvents === events) events.started()
                }
                acceptIncomingClient(server, events)
            } catch (error: SecurityException) {
                logWifiDirect("advertiser security error=${error.message}")
                postFailure("Wi-Fi Direct permission is required. Check HOPPIE's permissions and retry.")
            } catch (error: Exception) {
                if (currentScope.isActive) {
                    logWifiDirect("advertiser error=${error.message}")
                    postFailure("Could not start Wi-Fi Direct sharing: ${error.localizedMessage ?: "error"}")
                }
            }
        }
    }

    private suspend fun acceptIncomingClient(server: ServerSocket, events: NearbyTransport.Events) {
        while (scope?.isActive == true && !server.isClosed && activeEvents === events) {
            val client = try {
                server.accept()
            } catch (_: IOException) {
                break
            }
            if (activePeer != null || activeEvents !== events) {
                runCatching { client.close() }
                continue
            }
            handleConnectedSocketAsSender(client, events)
            break
        }
    }

    private suspend fun handleConnectedSocketAsSender(client: Socket, events: NearbyTransport.Events) {
        try {
            client.tcpNoDelay = true
            socket = client
            val input = DataInputStream(client.getInputStream())
            val out = DataOutputStream(client.getOutputStream())
            output = out

            val (type, payload) = WifiDirectWire.readPacket(input)
            require(type == WifiDirectWire.PACKET_HELLO) { "Expected HELLO packet" }
            val hello = HelloPayload.decode(payload)
            val senderNonce = WifiDirectWire.newNonce()
            val ack = HelloPayload(deviceModelName, senderNonce).encode()
            sendPacket(WifiDirectWire.PACKET_HELLO_ACK, ack, ack.size)

            val peerId = client.inetAddress.hostAddress ?: UUID.randomUUID().toString()
            val peer = Peer(peerId, hello.name.ifBlank { "Nearby device" })
            val digits = WifiDirectWire.deriveVerificationDigits(senderNonce, hello.nonce)
            activePeer = peer
            onMain {
                if (activeEvents === events) events.initiated(peer, digits)
            }
            readLoop(peer.id, input, events)
        } catch (error: Exception) {
            logWifiDirect("sender handshake/read ended: ${error.message}")
            handleSocketTermination(events)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startDiscovery(
        p2p: WifiP2pManager,
        ch: WifiP2pManager.Channel,
        events: NearbyTransport.Events
    ) {
        val currentScope = scope ?: return
        currentScope.launch {
            try {
                clearP2pState(p2p, ch)
                p2p.setDnsSdResponseListeners(
                    ch,
                    { _, _, _ -> },
                    { fullDomainName, txtRecordMap, srcDevice ->
                        if (!fullDomainName.contains("_hoppie._tcp", ignoreCase = true)) return@setDnsSdResponseListeners
                        if (txtRecordMap["app"] != "hoppie") return@setDnsSdResponseListeners
                        val port = txtRecordMap["p"]?.toIntOrNull() ?: return@setDnsSdResponseListeners
                        val address = srcDevice?.deviceAddress?.takeIf { it.isNotBlank() } ?: return@setDnsSdResponseListeners
                        val peerName = txtRecordMap["n"]?.takeIf { it.isNotBlank() }
                            ?: srcDevice.deviceName.orEmpty().ifBlank { "Android device" }
                        val service = DiscoveredService(
                            id = address,
                            deviceAddress = address,
                            name = peerName,
                            port = port,
                            ssid = txtRecordMap["s"],
                            passphrase = txtRecordMap["k"]
                        )
                        discovered[address] = service
                        logWifiDirect("discovered service address=$address name=$peerName port=$port")
                        onMain {
                            if (activeEvents === events) events.found(Peer(service.id, service.name))
                        }
                    }
                )
                val request = WifiP2pDnsSdServiceRequest.newInstance()
                val added = awaitAction { listener -> p2p.addServiceRequest(ch, request, listener) }
                if (!added) {
                    postFailure("Could not start Wi-Fi Direct service discovery.")
                    return@launch
                }
                val started = awaitAction { listener -> p2p.discoverServices(ch, listener) }
                if (!started) {
                    postFailure("Could not scan for Wi-Fi Direct devices. Make sure Wi-Fi is on and try again.")
                    return@launch
                }
                onMain {
                    if (activeEvents === events) events.started()
                }
                discoveryRefreshJob = currentScope.launch {
                    while (isActive && activeEvents === events && state().phase in setOf(Phase.Starting, Phase.Searching)) {
                        delay(8_000)
                        if (state().phase == Phase.Searching && activeEvents === events) {
                            runCatching { p2p.discoverServices(ch, null) }
                        }
                    }
                }
            } catch (error: SecurityException) {
                logWifiDirect("discoverer security error=${error.message}")
                postFailure("Wi-Fi Direct permission is required. Check HOPPIE's permissions and retry.")
            } catch (error: Exception) {
                if (currentScope.isActive) {
                    logWifiDirect("discoverer error=${error.message}")
                    postFailure("Could not start Wi-Fi Direct search: ${error.localizedMessage ?: "error"}")
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    override fun request(id: String, events: NearbyTransport.Events) {
        val service = discovered[id]
        val p2p = p2pManager
        val ch = channel
        val currentScope = scope
        if (service == null || p2p == null || ch == null || currentScope == null) {
            events.failed("The selected device is no longer available.")
            return
        }
        discoveryRefreshJob?.cancel()
        connectJob?.cancel()
        connectJob = currentScope.launch {
            try {
                val waiter = CompletableDeferred<WifiP2pInfo>()
                connectionInfoWaiter = waiter
                val config = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                    !service.ssid.isNullOrBlank() && !service.passphrase.isNullOrBlank()
                ) {
                    WifiP2pConfig.Builder()
                        .setNetworkName(service.ssid)
                        .setPassphrase(service.passphrase)
                        .build()
                } else {
                    WifiP2pConfig().apply {
                        deviceAddress = service.deviceAddress
                        wps.setup = WpsInfo.PBC
                    }
                }
                val initiated = awaitAction { listener -> p2p.connect(ch, config, listener) }
                if (!initiated) {
                    postFailure("Could not connect to ${service.name} over Wi-Fi Direct.")
                    return@launch
                }
                val info = awaitGroupFormed(p2p, ch, waiter)
                val ownerAddress = info?.groupOwnerAddress
                if (info == null || !info.groupFormed || ownerAddress == null) {
                    postFailure("Could not establish Wi-Fi Direct link with ${service.name}.")
                    return@launch
                }
                logWifiDirect("p2p connected go=${ownerAddress.hostAddress} port=${service.port}")
                val tcpSocket = connectTcpWithRetry(ownerAddress.hostAddress ?: return@launch, service.port)
                if (tcpSocket == null) {
                    postFailure("Could not open transfer channel to ${service.name}.")
                    return@launch
                }
                tcpSocket.tcpNoDelay = true
                socket = tcpSocket
                val input = DataInputStream(tcpSocket.getInputStream())
                val out = DataOutputStream(tcpSocket.getOutputStream())
                output = out

                val receiverNonce = WifiDirectWire.newNonce()
                val hello = HelloPayload(deviceModelName, receiverNonce).encode()
                sendPacket(WifiDirectWire.PACKET_HELLO, hello, hello.size)

                val (type, payload) = WifiDirectWire.readPacket(input)
                require(type == WifiDirectWire.PACKET_HELLO_ACK) { "Expected HELLO_ACK packet" }
                val ack = HelloPayload.decode(payload)
                val peer = Peer(service.id, ack.name.ifBlank { service.name })
                val digits = WifiDirectWire.deriveVerificationDigits(ack.nonce, receiverNonce)
                activePeer = peer
                onMain {
                    if (activeEvents === events) events.initiated(peer, digits)
                }
                readLoop(peer.id, input, events)
            } catch (_: SecurityException) {
                postFailure("Wi-Fi Direct permission is required. Check HOPPIE's permissions and retry.")
            } catch (error: Exception) {
                if (currentScope.isActive) {
                    logWifiDirect("request failed: ${error.message}")
                    postFailure("Could not connect to ${service.name}. Please try again.")
                }
            }
        }
    }

    private suspend fun connectTcpWithRetry(host: String, port: Int): Socket? {
        repeat(15) { attempt ->
            if (scope?.isActive != true) return null
            val candidate = Socket()
            try {
                candidate.connect(InetSocketAddress(host, port), 3_000)
                return candidate
            } catch (error: IOException) {
                runCatching { candidate.close() }
                logWifiDirect("tcp connect attempt=${attempt + 1} failed: ${error.message}")
                delay(350)
            }
        }
        return null
    }

    override fun accept(id: String, events: NearbyTransport.Events) {
        val prompt = state()
        val peer = prompt.peer ?: activePeer
        val role = prompt.role ?: activeRole
        if (peer == null || role == null || peer.id != id) {
            events.acceptCompleted(id, AcceptOutcome.Failed, null)
            return
        }
        val link = WifiDirectLink(
            app = app,
            peer = peer,
            role = role,
            sendPacket = ::sendPacket,
            finishSession = {
                onMain {
                    if (activeEvents === events) events.exchangeCompleted(id)
                }
            },
            authenticated = {
                val current = state()
                current.generation == prompt.generation && current.phase == Phase.Connected && current.peer?.id == id
            }
        )
        currentLink.value = link
        localAccepted = true
        events.acceptCompleted(id, AcceptOutcome.Succeeded, null)
        scope?.launch {
            try {
                sendPacket(WifiDirectWire.PACKET_AUTH_ACCEPT, ByteArray(0), 0)
                maybeCompleteHandshake(id, events)
            } catch (_: Exception) {
                handleSocketTermination(events)
            }
        }
    }

    override fun reject(id: String, onComplete: (String?) -> Unit) {
        localDeclined = true
        scope?.launch {
            runCatching { sendPacket(WifiDirectWire.PACKET_AUTH_DECLINE, ByteArray(0), 0) }
            onMain { onComplete(null) }
        } ?: onComplete(null)
    }

    @SuppressLint("MissingPermission")
    override fun stopSearch(role: NearbyRole) {
        discoveryRefreshJob?.cancel()
        val p2p = p2pManager ?: return
        val ch = channel ?: return
        when (role) {
            NearbyRole.Advertiser -> runCatching { p2p.clearLocalServices(ch, null) }
            NearbyRole.Discoverer -> {
                runCatching { p2p.stopPeerDiscovery(ch, null) }
                runCatching { p2p.clearServiceRequests(ch, null) }
            }
        }
    }

    @SuppressLint("MissingPermission")
    override fun close() {
        val p2p = p2pManager
        val ch = channel
        resetState()
        if (p2p != null && ch != null) {
            runCatching { p2p.clearLocalServices(ch, null) }
            runCatching { p2p.clearServiceRequests(ch, null) }
            runCatching { p2p.stopPeerDiscovery(ch, null) }
            runCatching { p2p.cancelConnect(ch, null) }
            runCatching { p2p.removeGroup(ch, null) }
        }
        channel = null
    }

    private suspend fun sendPacket(type: Byte, payload: ByteArray, length: Int) {
        val out = output ?: throw IOException("Socket not open")
        writeMutex.withLock {
            withContext(Dispatchers.IO) {
                WifiDirectWire.writePacket(out, type, payload, length)
            }
        }
    }

    private fun readLoop(peerId: String, input: DataInputStream, events: NearbyTransport.Events) {
        try {
            while (scope?.isActive == true && activeEvents === events) {
                val (type, payload) = WifiDirectWire.readPacket(input)
                when (type) {
                    WifiDirectWire.PACKET_AUTH_ACCEPT -> {
                        remoteAccepted = true
                        maybeCompleteHandshake(peerId, events)
                    }
                    WifiDirectWire.PACKET_AUTH_DECLINE -> {
                        onMain {
                            if (activeEvents === events) events.rejected(peerId)
                        }
                        return
                    }
                    else -> {
                        (currentLink.value as? WifiDirectLink)?.onPacketReceived(type, payload)
                    }
                }
            }
        } catch (_: EOFException) {
            handleSocketTermination(events)
        } catch (_: IOException) {
            handleSocketTermination(events)
        }
    }

    private fun maybeCompleteHandshake(peerId: String, events: NearbyTransport.Events) {
        onMain {
            if (activeEvents === events && localAccepted && remoteAccepted && !connectionEstablished) {
                connectionEstablished = true
                events.result(peerId, null)
            }
        }
    }

    private fun handleSocketTermination(events: NearbyTransport.Events) {
        val peerId = activePeer?.id
        onMain {
            if (activeEvents !== events) return@onMain
            if (peerId == null) {
                events.failed("Could not establish Wi-Fi Direct connection.")
                return@onMain
            }
            if (localDeclined) {
                events.rejected(peerId)
                return@onMain
            }
            if (!connectionEstablished) {
                events.rejected(peerId)
                return@onMain
            }
            val receipt = (currentLink.value as? WifiDirectLink)?.finalReceipt
            if (receipt == null) {
                events.disconnected(peerId)
            } else {
                receipt.onDisconnect { delivered ->
                    if (delivered) events.exchangeCompleted(peerId) else events.disconnected(peerId)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun clearP2pState(p2p: WifiP2pManager, ch: WifiP2pManager.Channel) {
        awaitAction { l -> p2p.stopPeerDiscovery(ch, l) }
        awaitAction { l -> p2p.clearLocalServices(ch, l) }
        awaitAction { l -> p2p.clearServiceRequests(ch, l) }
        val existingGroup = awaitGroupInfo(p2p, ch)
        if (existingGroup != null) {
            awaitAction { l -> p2p.removeGroup(ch, l) }
            delay(250)
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun createP2pGroupWithRetry(p2p: WifiP2pManager, ch: WifiP2pManager.Channel): Boolean {
        if (awaitAction { l -> p2p.createGroup(ch, l) }) return true
        awaitAction { l -> p2p.removeGroup(ch, l) }
        delay(350)
        return awaitAction { l -> p2p.createGroup(ch, l) }
    }

    @SuppressLint("MissingPermission")
    private suspend fun awaitGroupInfo(p2p: WifiP2pManager, ch: WifiP2pManager.Channel): WifiP2pGroup? {
        repeat(6) {
            val result = CompletableDeferred<WifiP2pGroup?>()
            p2p.requestGroupInfo(ch) { group -> result.complete(group) }
            val group = withTimeoutOrNull(1_000) { result.await() }
            if (group != null) return group
            delay(200)
        }
        return null
    }

    @SuppressLint("MissingPermission")
    private fun requestConnectionInfo(p2p: WifiP2pManager, ch: WifiP2pManager.Channel) {
        p2p.requestConnectionInfo(ch) { info ->
            if (info?.groupFormed == true && info.groupOwnerAddress != null) {
                connectionInfoWaiter?.complete(info)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun awaitGroupFormed(
        p2p: WifiP2pManager,
        ch: WifiP2pManager.Channel,
        waiter: CompletableDeferred<WifiP2pInfo>
    ): WifiP2pInfo? {
        return withTimeoutOrNull(18_000) {
            // Also poll requestConnectionInfo periodically in case broadcast delivery lags.
            val poller = scope?.launch {
                while (isActive && !waiter.isCompleted) {
                    requestConnectionInfo(p2p, ch)
                    delay(500)
                }
            }
            try {
                waiter.await()
            } finally {
                poller?.cancel()
            }
        }
    }

    private suspend fun awaitAction(invoke: (WifiP2pManager.ActionListener) -> Unit): Boolean {
        val result = CompletableDeferred<Boolean>()
        try {
            invoke(object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    result.complete(true)
                }
                override fun onFailure(reason: Int) {
                    logWifiDirect("p2p action failed reason=$reason")
                    result.complete(false)
                }
            })
        } catch (_: SecurityException) {
            return false
        }
        return withTimeoutOrNull(4_000) { result.await() } ?: false
    }

    private fun registerP2pReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
        }
        ContextCompat.registerReceiver(app, p2pReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
        receiverRegistered = true
    }

    private fun unregisterP2pReceiver() {
        if (!receiverRegistered) return
        runCatching { app.unregisterReceiver(p2pReceiver) }
        receiverRegistered = false
    }

    private fun postFailure(message: String) {
        val events = activeEvents ?: return
        onMain {
            if (activeEvents === events) events.failed(message)
        }
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    private fun resetState() {
        activeEvents = null
        activeRole = null
        activePeer = null
        localAccepted = false
        remoteAccepted = false
        localDeclined = false
        connectionEstablished = false
        connectionInfoWaiter?.cancel()
        connectionInfoWaiter = null
        discoveryRefreshJob?.cancel()
        discoveryRefreshJob = null
        connectJob?.cancel()
        connectJob = null
        (currentLink.value as? WifiDirectLink)?.close()
        currentLink.value = null
        runCatching { output?.close() }
        output = null
        runCatching { socket?.close() }
        socket = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        scope?.let { it.coroutineContext[Job]?.cancel() }
        scope = null
        discovered.clear()
        unregisterP2pReceiver()
    }
}

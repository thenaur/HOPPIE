package com.example.hoppie.data.nearby

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

internal class HoppieNearbyTransport(
    context: Context,
    state: () -> SessionState,
    bluetoothState: () -> BluetoothRadioState
) : NearbyTransport {
    private val google = GoogleNearbyTransport(context, state, bluetoothState)
    private val wifiDirect = WifiDirectTransport(context, state)
    private val activeMode = MutableStateFlow(NearbyTransportMode.BluetoothNearby)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val link: StateFlow<TransferLink?> = combine(
        activeMode,
        google.link,
        wifiDirect.link
    ) { mode, googleLink, wifiLink ->
        when (mode) {
            NearbyTransportMode.BluetoothNearby -> googleLink
            NearbyTransportMode.WifiDirect -> wifiLink
        }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    private fun current(): NearbyTransport = when (activeMode.value) {
        NearbyTransportMode.BluetoothNearby -> google
        NearbyTransportMode.WifiDirect -> wifiDirect
    }

    override fun start(role: NearbyRole, mode: NearbyTransportMode, events: NearbyTransport.Events) {
        activeMode.value = mode
        current().start(role, mode, events)
    }

    override fun request(id: String, events: NearbyTransport.Events) {
        current().request(id, events)
    }

    override fun accept(id: String, events: NearbyTransport.Events) {
        current().accept(id, events)
    }

    override fun reject(id: String, onComplete: (String?) -> Unit) {
        current().reject(id, onComplete)
    }

    override fun stopSearch(role: NearbyRole) {
        current().stopSearch(role)
    }

    override fun close() {
        google.close()
        wifiDirect.close()
    }
}

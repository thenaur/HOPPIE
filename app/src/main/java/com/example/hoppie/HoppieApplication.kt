package com.example.hoppie

import android.app.Application
import com.example.hoppie.data.nearby.AndroidBluetoothController
import com.example.hoppie.data.nearby.BluetoothController
import com.example.hoppie.data.nearby.HoppieNearbyTransport
import com.example.hoppie.data.nearby.NearbySession

class HoppieApplication : Application() {
    internal val bluetooth: BluetoothController by lazy {
        AndroidBluetoothController(
            context = this,
            onDisabled = { nearby.onBluetoothDisabled() },
            onEnabled = { nearby.onBluetoothEnabled() }
        )
    }
    internal val transport: HoppieNearbyTransport by lazy {
        HoppieNearbyTransport(
            context = this,
            state = { nearby.state.value },
            bluetoothState = { bluetooth.currentState() }
        )
    }
    internal val nearby: NearbySession by lazy { NearbySession(transport) }

    override fun onCreate() {
        super.onCreate()
        bluetooth
    }
}

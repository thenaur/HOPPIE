package com.example.hoppie.data.nearby

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class BluetoothRadioState {
    Unsupported,
    Off,
    TurningOn,
    On,
    TurningOff
}

internal interface BluetoothController {
    val radioState: StateFlow<BluetoothRadioState>
    fun currentState(): BluetoothRadioState
}

internal fun mapBluetoothAdapterState(state: Int): BluetoothRadioState = when (state) {
    BluetoothAdapter.STATE_ON -> BluetoothRadioState.On
    BluetoothAdapter.STATE_TURNING_ON -> BluetoothRadioState.TurningOn
    BluetoothAdapter.STATE_TURNING_OFF -> BluetoothRadioState.TurningOff
    else -> BluetoothRadioState.Off
}

internal fun readBluetoothRadioState(context: Context): BluetoothRadioState {
    val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        ?: return BluetoothRadioState.Unsupported
    return try {
        mapBluetoothAdapterState(adapter.state)
    } catch (_: SecurityException) {
        BluetoothRadioState.Off
    }
}

internal class AndroidBluetoothController(
    context: Context,
    private val onDisabled: () -> Unit = {},
    private val onEnabled: () -> Unit = {}
) : BluetoothController {
    private val app = context.applicationContext
    private val mutableState = MutableStateFlow(readBluetoothRadioState(app))
    override val radioState: StateFlow<BluetoothRadioState> = mutableState.asStateFlow()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            val rawState = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
            val next = if (rawState == BluetoothAdapter.ERROR) {
                readBluetoothRadioState(app)
            } else {
                mapBluetoothAdapterState(rawState)
            }
            mutableState.value = next
            when (next) {
                BluetoothRadioState.TurningOff, BluetoothRadioState.Off -> onDisabled()
                BluetoothRadioState.On -> onEnabled()
                BluetoothRadioState.TurningOn, BluetoothRadioState.Unsupported -> Unit
            }
        }
    }

    init {
        ContextCompat.registerReceiver(
            app,
            receiver,
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_EXPORTED
        )
    }

    override fun currentState(): BluetoothRadioState = readBluetoothRadioState(app).also {
        mutableState.value = it
    }
}

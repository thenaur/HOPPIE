package com.example.hoppie.core.navigation

import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import com.example.hoppie.HoppieApplication
import com.example.hoppie.core.theme.HoppieBlue
import com.example.hoppie.core.theme.HoppieFileSize
import com.example.hoppie.core.theme.HoppiePurple
import com.example.hoppie.data.nearby.BluetoothController
import com.example.hoppie.data.nearby.BluetoothRadioState
import com.example.hoppie.data.nearby.NearbyRole
import com.example.hoppie.data.nearby.NearbySession
import com.example.hoppie.data.nearby.NearbyTransportMode
import com.example.hoppie.data.nearby.Phase
import com.example.hoppie.data.nearby.nearbyPermissions
import com.example.hoppie.data.nearby.wifiDirectPermissions
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

internal val LocalSuppressReopen = staticCompositionLocalOf<(Boolean) -> Unit> { {} }

private enum class ConsentStep {
    BluetoothConsentPrompt,
    BluetoothPermissions,
    WifiDirectPermissions,
    LaunchBluetoothDialog,
    BluetoothDialog,
    WaitRadioOn
}

@Composable
internal fun rememberNearbyStart(
    session: NearbySession,
    bluetooth: BluetoothController = (LocalContext.current.applicationContext as HoppieApplication).bluetooth,
    hasPermissions: (() -> Boolean)? = null,
    hasWifiPermissions: (() -> Boolean)? = hasPermissions,
    isCurrentDestination: () -> Boolean
): (NearbyRole) -> Unit {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val suppressReopen = LocalSuppressReopen.current
    var pendingRole by rememberSaveable { mutableStateOf<NearbyRole?>(null) }
    var step by rememberSaveable { mutableStateOf<ConsentStep?>(null) }
    val nearbyRequired = nearbyPermissions(Build.VERSION.SDK_INT)
    val wifiRequired = wifiDirectPermissions(Build.VERSION.SDK_INT)

    fun granted(permission: String) =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun allNearbyPermissionsGranted() = hasPermissions?.invoke() ?: nearbyRequired.all(::granted)
    fun allWifiPermissionsGranted() = hasWifiPermissions?.invoke() ?: wifiRequired.all(::granted)

    fun startIfReady(role: NearbyRole, mode: NearbyTransportMode) {
        pendingRole = null
        step = null
        val permitted = when (mode) {
            NearbyTransportMode.BluetoothNearby -> allNearbyPermissionsGranted()
            NearbyTransportMode.WifiDirect -> allWifiPermissionsGranted()
        }
        if (isCurrentDestination() && session.state.value.phase == Phase.Idle && permitted) {
            session.start(role, mode)
        }
    }

    val bluetoothLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val role = pendingRole
        val activeStep = step
        if (role == null || activeStep != ConsentStep.BluetoothDialog) return@rememberLauncherForActivityResult
        if (!isCurrentDestination() || !allNearbyPermissionsGranted()) {
            pendingRole = null
            step = null
            return@rememberLauncherForActivityResult
        }
        when (bluetooth.currentState()) {
            BluetoothRadioState.On -> startIfReady(role, NearbyTransportMode.BluetoothNearby)
            BluetoothRadioState.Unsupported -> {
                pendingRole = null
                step = null
                session.bluetoothUnavailable()
            }
            BluetoothRadioState.TurningOn -> {
                if (result.resultCode == Activity.RESULT_OK) {
                    step = ConsentStep.WaitRadioOn
                } else {
                    pendingRole = null
                    step = null
                    session.bluetoothRequired()
                }
            }
            BluetoothRadioState.Off, BluetoothRadioState.TurningOff -> {
                pendingRole = null
                step = null
                session.bluetoothRequired()
            }
        }
    }

    fun launchBluetoothConsent(role: NearbyRole) {
        pendingRole = role
        step = ConsentStep.BluetoothDialog
        suppressReopen(true)
        try {
            bluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        } catch (_: Exception) {
            suppressReopen(false)
            pendingRole = null
            step = null
            session.bluetoothRequired()
        }
    }

    val nearbyPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val role = pendingRole
        val activeStep = step
        if (role == null || activeStep != ConsentStep.BluetoothPermissions) return@rememberLauncherForActivityResult
        if (!isCurrentDestination()) {
            pendingRole = null
            step = null
            return@rememberLauncherForActivityResult
        }
        if (allNearbyPermissionsGranted()) {
            when (bluetooth.currentState()) {
                BluetoothRadioState.On -> startIfReady(role, NearbyTransportMode.BluetoothNearby)
                BluetoothRadioState.Unsupported -> {
                    pendingRole = null
                    step = null
                    session.bluetoothUnavailable()
                }
                BluetoothRadioState.TurningOn -> {
                    pendingRole = role
                    step = ConsentStep.WaitRadioOn
                }
                BluetoothRadioState.Off, BluetoothRadioState.TurningOff -> {
                    pendingRole = role
                    step = ConsentStep.LaunchBluetoothDialog
                }
            }
        } else {
            pendingRole = null
            step = null
            session.permissionDenied()
        }
    }

    val wifiPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val role = pendingRole
        val activeStep = step
        if (role == null || activeStep != ConsentStep.WifiDirectPermissions) return@rememberLauncherForActivityResult
        if (!isCurrentDestination()) {
            pendingRole = null
            step = null
            return@rememberLauncherForActivityResult
        }
        if (allWifiPermissionsGranted()) {
            startIfReady(role, NearbyTransportMode.WifiDirect)
        } else {
            pendingRole = null
            step = null
            session.permissionDenied()
        }
    }

    fun beginWithBluetooth(role: NearbyRole) {
        if (!isCurrentDestination() || session.state.value.phase != Phase.Idle) {
            pendingRole = null
            step = null
            return
        }
        if (!allNearbyPermissionsGranted()) {
            pendingRole = role
            step = ConsentStep.BluetoothPermissions
            suppressReopen(true)
            nearbyPermissionLauncher.launch(nearbyRequired.toTypedArray())
            return
        }
        when (bluetooth.currentState()) {
            BluetoothRadioState.On -> startIfReady(role, NearbyTransportMode.BluetoothNearby)
            BluetoothRadioState.Unsupported -> {
                pendingRole = null
                step = null
                session.bluetoothUnavailable()
            }
            BluetoothRadioState.TurningOn -> {
                pendingRole = role
                step = ConsentStep.WaitRadioOn
            }
            BluetoothRadioState.Off, BluetoothRadioState.TurningOff -> launchBluetoothConsent(role)
        }
    }

    fun beginWithoutBluetooth(role: NearbyRole) {
        if (!isCurrentDestination() || session.state.value.phase != Phase.Idle) {
            pendingRole = null
            step = null
            return
        }
        if (allWifiPermissionsGranted()) {
            startIfReady(role, NearbyTransportMode.WifiDirect)
        } else {
            pendingRole = role
            step = ConsentStep.WifiDirectPermissions
            suppressReopen(true)
            wifiPermissionLauncher.launch(wifiRequired.toTypedArray())
        }
    }

    LaunchedEffect(pendingRole, step) {
        val role = pendingRole ?: return@LaunchedEffect
        when (step) {
            ConsentStep.LaunchBluetoothDialog -> {
                lifecycleOwner.lifecycle.withResumed {
                    if (pendingRole == role && step == ConsentStep.LaunchBluetoothDialog) {
                        when (bluetooth.currentState()) {
                            BluetoothRadioState.On -> startIfReady(role, NearbyTransportMode.BluetoothNearby)
                            BluetoothRadioState.Unsupported -> {
                                pendingRole = null
                                step = null
                                session.bluetoothUnavailable()
                            }
                            BluetoothRadioState.TurningOn -> step = ConsentStep.WaitRadioOn
                            BluetoothRadioState.Off, BluetoothRadioState.TurningOff -> launchBluetoothConsent(role)
                        }
                    }
                }
            }
            ConsentStep.WaitRadioOn -> {
                val settled = withTimeoutOrNull(5.seconds) {
                    bluetooth.radioState.first { it != BluetoothRadioState.TurningOn }
                }
                val finalState = if (
                    settled == BluetoothRadioState.On ||
                    bluetooth.currentState() == BluetoothRadioState.On
                ) {
                    BluetoothRadioState.On
                } else {
                    settled ?: bluetooth.currentState()
                }
                if (pendingRole == role && step == ConsentStep.WaitRadioOn) {
                    if (finalState == BluetoothRadioState.On) {
                        if (allNearbyPermissionsGranted()) {
                            startIfReady(role, NearbyTransportMode.BluetoothNearby)
                        } else {
                            pendingRole = role
                            step = ConsentStep.BluetoothPermissions
                            suppressReopen(true)
                            nearbyPermissionLauncher.launch(nearbyRequired.toTypedArray())
                        }
                    } else {
                        pendingRole = null
                        step = null
                        if (isCurrentDestination()) session.bluetoothRequired()
                    }
                }
            }
            else -> Unit
        }
    }

    val activePromptRole = pendingRole
    if (activePromptRole != null && step == ConsentStep.BluetoothConsentPrompt) {
        val unsupported = bluetooth.currentState() == BluetoothRadioState.Unsupported
        BluetoothConsentDialog(
            bluetoothUnsupported = unsupported,
            onTurnOnBluetooth = { beginWithBluetooth(activePromptRole) },
            onContinueWifiDirect = { beginWithoutBluetooth(activePromptRole) },
            onNotNow = {
                pendingRole = null
                step = null
                if (unsupported) session.bluetoothUnavailable() else session.bluetoothRequired()
            }
        )
    }

    return { role ->
        if (isCurrentDestination() && session.state.value.phase == Phase.Idle && pendingRole == null) {
            when (bluetooth.currentState()) {
                BluetoothRadioState.On -> beginWithBluetooth(role)
                BluetoothRadioState.TurningOn -> {
                    pendingRole = role
                    step = ConsentStep.WaitRadioOn
                }
                BluetoothRadioState.Off,
                BluetoothRadioState.TurningOff,
                BluetoothRadioState.Unsupported -> {
                    pendingRole = role
                    step = ConsentStep.BluetoothConsentPrompt
                }
            }
        }
    }
}

@Composable
private fun BluetoothConsentDialog(
    bluetoothUnsupported: Boolean,
    onTurnOnBluetooth: () -> Unit,
    onContinueWifiDirect: () -> Unit,
    onNotNow: () -> Unit
) {
    Dialog(onDismissRequest = onNotNow) {
        Surface(
            modifier = Modifier.testTag("bluetooth_consent_dialog"),
            shape = RoundedCornerShape(16.dp),
            color = Color.White,
            contentColor = HoppiePurple,
            shadowElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = if (bluetoothUnsupported) "Bluetooth is unavailable" else "Bluetooth is currently off",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = HoppiePurple
                )
                Text(
                    text = if (bluetoothUnsupported) {
                        "Bluetooth is not supported on this device. You can still transfer files offline using Wi-Fi Direct."
                    } else {
                        "Turn on Bluetooth to find devices with Nearby Share, or continue offline without Bluetooth using Wi-Fi Direct."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = HoppieFileSize
                )
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!bluetoothUnsupported) {
                        Button(
                            onClick = onTurnOnBluetooth,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = HoppiePurple,
                                contentColor = Color.White
                            )
                        ) {
                            Text(
                                "Turn on Bluetooth",
                                style = MaterialTheme.typography.labelLarge,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                    Button(
                        onClick = onContinueWifiDirect,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = HoppieBlue.copy(alpha = 0.38f),
                            contentColor = HoppiePurple
                        )
                    ) {
                        Text(
                            "Continue without Bluetooth (Wi-Fi Direct)",
                            style = MaterialTheme.typography.labelLarge,
                            textAlign = TextAlign.Center
                        )
                    }
                    TextButton(
                        onClick = onNotNow,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "Not now",
                            style = MaterialTheme.typography.labelLarge,
                            color = HoppiePurple
                        )
                    }
                }
            }
        }
    }
}

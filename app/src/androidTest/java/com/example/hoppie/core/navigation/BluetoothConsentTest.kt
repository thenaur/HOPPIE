package com.example.hoppie.core.navigation

import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.hoppie.core.components.FileOfferDecision
import com.example.hoppie.core.components.OfferedFile
import com.example.hoppie.core.theme.HOPPIETheme
import com.example.hoppie.data.nearby.AcceptOutcome
import com.example.hoppie.data.nearby.BluetoothController
import com.example.hoppie.data.nearby.BluetoothRadioState
import com.example.hoppie.data.nearby.NearbyRole
import com.example.hoppie.data.nearby.NearbySession
import com.example.hoppie.data.nearby.NearbyTransport
import com.example.hoppie.data.nearby.NearbyTransportMode
import com.example.hoppie.data.nearby.Phase
import com.example.hoppie.features.receive.IncomingFileOffer
import com.example.hoppie.features.receive.IncomingFilesActions
import com.example.hoppie.features.receive.ReceiveScreen
import com.example.hoppie.features.receive.ReceiveViewModel
import com.example.hoppie.features.receive.StoredFile
import com.example.hoppie.features.send.FileTransferEvent
import com.example.hoppie.features.send.OutgoingFilesActions
import com.example.hoppie.features.send.SelectedFile
import com.example.hoppie.features.send.SendScreen
import com.example.hoppie.features.send.SendViewModel
import com.example.hoppie.features.send.TransferStatus
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.receiveAsFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BluetoothConsentTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun bluetoothOnStartsDiscoveryWithoutPrompting() {
        val transport = FakeNearbyTransport()
        val session = NearbySession(transport) {}
        val bluetooth = FakeBluetoothController(BluetoothRadioState.On)
        val registryOwner = FakeActivityResultRegistryOwner()

        compose.setContent {
            HOPPIETheme {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                    val nearbyState = session.state.collectAsStateWithLifecycle().value
                    val startNearby = rememberNearbyStart(
                        session = session,
                        bluetooth = bluetooth,
                        hasPermissions = { true },
                        isCurrentDestination = { true }
                    )
                    ReceiveScreen(
                        onBack = {},
                        nearby = nearbyState,
                        onScan = if (nearbyState.phase == Phase.Idle) {
                            { startNearby(NearbyRole.Discoverer) }
                        } else null,
                        onStop = session::stop,
                        onDismissNotice = session::clearNotice
                    )
                }
            }
        }

        compose.runOnIdle {
            assertTrue(registryOwner.launchedIntents.isEmpty())
            assertEquals(listOf(NearbyRole.Discoverer to NearbyTransportMode.BluetoothNearby), transport.starts)
            transport.events?.started()
        }
        compose.onNodeWithTag("bluetooth_consent_dialog").assertDoesNotExist()
        compose.onNodeWithText("Searching for devices...").assertIsDisplayed()
    }

    @Test
    fun bluetoothOffOnReceiveShowsExplicitConsentDialogAndNeverAutoEnables() {
        val transport = FakeNearbyTransport()
        val session = NearbySession(transport) {}
        val bluetooth = FakeBluetoothController(BluetoothRadioState.Off)
        val registryOwner = FakeActivityResultRegistryOwner().apply {
            nextBluetoothResultCode = Activity.RESULT_CANCELED
        }
        val suppressedValues = mutableListOf<Boolean>()

        compose.setContent {
            HOPPIETheme {
                CompositionLocalProvider(
                    LocalActivityResultRegistryOwner provides registryOwner,
                    LocalSuppressReopen provides { suppressedValues += it }
                ) {
                    val nearbyState = session.state.collectAsStateWithLifecycle().value
                    val startNearby = rememberNearbyStart(
                        session = session,
                        bluetooth = bluetooth,
                        hasPermissions = { true },
                        isCurrentDestination = { true }
                    )
                    ReceiveScreen(
                        onBack = {},
                        nearby = nearbyState,
                        onScan = if (nearbyState.phase == Phase.Idle) {
                            { startNearby(NearbyRole.Discoverer) }
                        } else null,
                        onStop = session::stop,
                        onDismissNotice = session::clearNotice
                    )
                }
            }
        }

        // Neither ACTION_REQUEST_ENABLE nor Nearby discovery is started before user explicitly chooses.
        compose.runOnIdle {
            assertTrue(registryOwner.launchedIntents.isEmpty())
            assertTrue(transport.starts.isEmpty())
            assertEquals(Phase.Idle, session.state.value.phase)
        }
        compose.onNodeWithTag("bluetooth_consent_dialog").assertIsDisplayed()
        compose.onNodeWithText("Turn on Bluetooth").assertIsDisplayed()
        compose.onNodeWithText("Continue without Bluetooth (Wi-Fi Direct)").assertIsDisplayed()
        compose.onNodeWithText("Not now").assertIsDisplayed()

        // Tapping "Not now" keeps Bluetooth off and stays on Receive screen.
        compose.onNodeWithText("Not now").performClick()
        compose.runOnIdle {
            assertTrue(registryOwner.launchedIntents.isEmpty())
            assertTrue(transport.starts.isEmpty())
        }
        compose.onNodeWithTag("hoppie_notice_info").assertIsDisplayed()
        compose.onNodeWithText("Bluetooth required").assertIsDisplayed()
        compose.onNodeWithText("Bluetooth is off").assertIsDisplayed()
        compose.onNodeWithText("Rescan").assertIsEnabled()

        // Tapping Rescan -> "Turn on Bluetooth" launches ACTION_REQUEST_ENABLE and declines safely if cancelled.
        compose.onNodeWithText("Rescan").performClick()
        compose.onNodeWithTag("bluetooth_consent_dialog").assertIsDisplayed()
        compose.onNodeWithText("Turn on Bluetooth").performClick()
        compose.runOnIdle {
            assertEquals(listOf(BluetoothAdapter.ACTION_REQUEST_ENABLE), registryOwner.launchedIntents.map { it.action })
            assertEquals(listOf(true), suppressedValues)
            assertTrue(transport.starts.isEmpty())
        }

        // Tapping Rescan -> "Turn on Bluetooth" and approving starts Bluetooth Nearby.
        registryOwner.nextBluetoothResultCode = Activity.RESULT_OK
        registryOwner.onBeforeBluetoothResult = { bluetooth.set(BluetoothRadioState.On) }
        compose.onNodeWithText("Rescan").performClick()
        compose.onNodeWithText("Turn on Bluetooth").performClick()

        compose.runOnIdle {
            assertEquals(2, registryOwner.launchedIntents.size)
            assertEquals(listOf(NearbyRole.Discoverer to NearbyTransportMode.BluetoothNearby), transport.starts)
            transport.events?.started()
        }
        compose.onNodeWithText("Searching for devices...").assertIsDisplayed()
    }

    @Test
    fun continueWithoutBluetoothStartsWifiDirectWithoutEnablingBluetooth() {
        val transport = FakeNearbyTransport()
        val session = NearbySession(transport) {}
        val bluetooth = FakeBluetoothController(BluetoothRadioState.Off)
        val registryOwner = FakeActivityResultRegistryOwner()

        compose.setContent {
            HOPPIETheme {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                    val nearbyState = session.state.collectAsStateWithLifecycle().value
                    val startNearby = rememberNearbyStart(
                        session = session,
                        bluetooth = bluetooth,
                        hasPermissions = { true },
                        isCurrentDestination = { true }
                    )
                    ReceiveScreen(
                        onBack = {},
                        nearby = nearbyState,
                        onScan = if (nearbyState.phase == Phase.Idle) {
                            { startNearby(NearbyRole.Discoverer) }
                        } else null,
                        onStop = session::stop,
                        onDismissNotice = session::clearNotice
                    )
                }
            }
        }

        compose.onNodeWithTag("bluetooth_consent_dialog").assertIsDisplayed()
        compose.onNodeWithText("Continue without Bluetooth (Wi-Fi Direct)").performClick()

        compose.runOnIdle {
            assertTrue(registryOwner.launchedIntents.isEmpty())
            assertEquals(listOf(NearbyRole.Discoverer to NearbyTransportMode.WifiDirect), transport.starts)
            transport.events?.started()
        }
        compose.onNodeWithText("Searching for devices...").assertIsDisplayed()
        compose.onNodeWithText("Looking for senders nearby via Wi-Fi Direct.").assertIsDisplayed()
    }

    @Test
    fun bluetoothOffOnSendShowsConsentDialogAndSupportsBothChoices() {
        val transport = FakeNearbyTransport()
        val session = NearbySession(transport) {}
        val bluetooth = FakeBluetoothController(BluetoothRadioState.Off)
        val registryOwner = FakeActivityResultRegistryOwner().apply {
            nextBluetoothResultCode = Activity.RESULT_CANCELED
        }
        val app = compose.activity.application
        val model = SendViewModel(app)
        val file = File(app.cacheDir, "bt-send-consent.txt").apply { writeText("Hello") }

        try {
            compose.runOnIdle { model.addFiles(listOf(Uri.fromFile(file))) }
            compose.waitUntil(5_000) { model.state.value.files.size == 1 }

            compose.setContent {
                HOPPIETheme {
                    CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                        val nearbyState = session.state.collectAsStateWithLifecycle().value
                        val startNearby = rememberNearbyStart(
                            session = session,
                            bluetooth = bluetooth,
                            hasPermissions = { true },
                            isCurrentDestination = { true }
                        )
                        SendScreen(
                            onBack = {},
                            model = model,
                            session = nearbyState.takeIf { it.role == NearbyRole.Advertiser },
                            onStopSharing = session::stop,
                            onAdvertise = if (nearbyState.phase == Phase.Idle) {
                                { startNearby(NearbyRole.Advertiser) }
                            } else null,
                            idleNotice = nearbyState.cardNotice.takeIf { nearbyState.phase == Phase.Idle },
                            onDismissNotice = session::clearNotice
                        )
                    }
                }
            }

            compose.onNodeWithText("Send").performClick()
            compose.runOnIdle {
                assertTrue(registryOwner.launchedIntents.isEmpty())
                assertTrue(transport.starts.isEmpty())
            }
            compose.onNodeWithTag("bluetooth_consent_dialog").assertIsDisplayed()
            compose.onNodeWithText("Continue without Bluetooth (Wi-Fi Direct)").performClick()

            compose.runOnIdle {
                assertTrue(registryOwner.launchedIntents.isEmpty())
                assertEquals(listOf(NearbyRole.Advertiser to NearbyTransportMode.WifiDirect), transport.starts)
                transport.events?.started()
            }
            compose.onNodeWithText("Sending Files").assertIsDisplayed()
        } finally {
            file.delete()
        }
    }

    @Test
    fun turningBluetoothOffDuringDiscoveryStopsSafelyWithoutAutoRePrompting() {
        val transport = FakeNearbyTransport()
        val session = NearbySession(transport) {}
        val bluetooth = FakeBluetoothController(BluetoothRadioState.On)
        val registryOwner = FakeActivityResultRegistryOwner()

        compose.setContent {
            HOPPIETheme {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                    val nearbyState = session.state.collectAsStateWithLifecycle().value
                    val startNearby = rememberNearbyStart(
                        session = session,
                        bluetooth = bluetooth,
                        hasPermissions = { true },
                        isCurrentDestination = { true }
                    )
                    ReceiveScreen(
                        onBack = {},
                        nearby = nearbyState,
                        onScan = if (nearbyState.phase == Phase.Idle) {
                            { startNearby(NearbyRole.Discoverer) }
                        } else null,
                        onStop = session::stop,
                        onDismissNotice = session::clearNotice
                    )
                }
            }
        }

        compose.runOnIdle { transport.events?.started() }
        compose.onNodeWithText("Searching for devices...").assertIsDisplayed()

        compose.runOnIdle {
            bluetooth.set(BluetoothRadioState.Off)
            session.onBluetoothDisabled()
        }

        compose.runOnIdle {
            assertEquals(1, transport.closes)
            assertEquals(Phase.Idle, session.state.value.phase)
            assertTrue(registryOwner.launchedIntents.isEmpty())
        }
        compose.onNodeWithText("Bluetooth turned off").assertIsDisplayed()
        compose.onNodeWithText("Bluetooth was turned off. Please enable Bluetooth to continue.").assertIsDisplayed()
        compose.onNodeWithText("Bluetooth is off").assertIsDisplayed()
        compose.onNodeWithText("Device search completed").assertDoesNotExist()
    }

    @Test
    fun turningBluetoothOffDuringTransferDoesNotReportSuccess() {
        val app = compose.activity.application
        val sender = SendViewModel(app)
        val receiver = ReceiveViewModel()
        val sendFile = File(app.cacheDir, "bt-mid-transfer.txt").apply { writeText("Payload data") }
        val sendChannel = Channel<FileTransferEvent>(Channel.UNLIMITED)
        val sendActions = object : OutgoingFilesActions {
            val manifest = mutableListOf<OfferedFile>()
            val decision = CompletableDeferred<FileOfferDecision>()
            override suspend fun offerFiles(endpointId: String, manifest: List<OfferedFile>): FileOfferDecision {
                this.manifest += manifest
                return decision.await()
            }
            override fun transfer(endpointId: String, files: Map<String, SelectedFile>): Flow<FileTransferEvent> = flow {
                emitAll(sendChannel.receiveAsFlow())
            }
            override suspend fun cancelTransfer(endpointId: String): Boolean = false
        }

        try {
            compose.runOnIdle { sender.addFiles(listOf(Uri.fromFile(sendFile))) }
            compose.waitUntil(5_000) { sender.state.value.files.size == 1 }

            compose.setContent {
                HOPPIETheme {
                    SendScreen(onBack = {}, model = sender)
                }
            }

            compose.runOnIdle { sender.offerConnectedFiles(1L, "peer-1", "Receiver") { sendActions } }
            compose.waitUntil(5_000) { sendActions.manifest.isNotEmpty() }
            compose.runOnIdle {
                sendActions.decision.complete(FileOfferDecision.Accepted(setOf(sendActions.manifest.single().id)))
            }
            compose.waitUntil(5_000) { sender.state.value.transfer?.active == true }

            val uri = sender.state.value.transfer!!.files.single().file.uri
            compose.runOnIdle { sendChannel.trySend(FileTransferEvent.BytesSent(uri, 6L)) }
            compose.onNodeWithText("Transferring 1 file").assertIsDisplayed()

            compose.runOnIdle { sendChannel.close(IllegalStateException("Bluetooth turned off")) }
            compose.waitUntil(5_000) { sender.state.value.transfer?.status == TransferStatus.Failed }

            compose.onNodeWithText("Failed to transfer files").assertIsDisplayed()
            compose.onNodeWithText("Transfer Complete!").assertDoesNotExist()

            val rxChannel = Channel<FileTransferEvent>(Channel.UNLIMITED)
            val rxActions = object : IncomingFilesActions {
                override suspend fun inspectDestination(offer: IncomingFileOffer): List<StoredFile> = emptyList()
                override suspend fun accept(offer: IncomingFileOffer, destinations: Map<String, String>) = flow {
                    emitAll(rxChannel.receiveAsFlow())
                }
                override suspend fun decline(offer: IncomingFileOffer) = Unit
                override suspend fun cancelTransfer(offer: IncomingFileOffer): Boolean = false
            }
            val offer = IncomingFileOffer(
                sessionId = "bt-rx-1",
                senderName = "Sender",
                files = listOf(OfferedFile("0", "bt-mid-transfer.txt", 12L, "text/plain", "a".repeat(64)))
            )
            compose.runOnIdle {
                assertTrue(receiver.onIncomingFileOffer(offer, rxActions))
                receiver.acceptFiles()
            }
            compose.waitUntil(5_000) { receiver.state.value.transfer?.active == true }
            compose.runOnIdle { rxChannel.close(IllegalStateException("Bluetooth turned off")) }
            compose.waitUntil(5_000) { receiver.state.value.transfer?.status == TransferStatus.Failed }
            assertNull(receiver.state.value.transfer?.files?.firstOrNull { it.verified })
        } finally {
            sendFile.delete()
        }
    }

    private class FakeBluetoothController(initial: BluetoothRadioState) : BluetoothController {
        private val mutable = MutableStateFlow(initial)
        override val radioState: StateFlow<BluetoothRadioState> = mutable.asStateFlow()
        override fun currentState(): BluetoothRadioState = mutable.value
        fun set(state: BluetoothRadioState) {
            mutable.value = state
        }
    }

    private class FakeNearbyTransport : NearbyTransport {
        var events: NearbyTransport.Events? = null
        val starts = mutableListOf<Pair<NearbyRole, NearbyTransportMode>>()
        var closes = 0

        override fun start(role: NearbyRole, mode: NearbyTransportMode, events: NearbyTransport.Events) {
            starts += role to mode
            this.events = events
        }

        override fun request(id: String, events: NearbyTransport.Events) = Unit
        override fun accept(id: String, events: NearbyTransport.Events) {
            events.acceptCompleted(id, AcceptOutcome.Succeeded, null)
        }
        override fun reject(id: String, onComplete: (String?) -> Unit) = onComplete(null)
        override fun stopSearch(role: NearbyRole) = Unit
        override fun close() {
            closes++
        }
    }

    private class FakeActivityResultRegistryOwner : ActivityResultRegistryOwner {
        val launchedIntents = mutableListOf<Intent>()
        var nextBluetoothResultCode = Activity.RESULT_CANCELED
        var onBeforeBluetoothResult: () -> Unit = {}

        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?
            ) {
                if (input is Intent) {
                    launchedIntents += input
                    onBeforeBluetoothResult()
                    dispatchResult(requestCode, nextBluetoothResultCode, null)
                }
            }
        }
    }
}

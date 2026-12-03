package com.example.hoppie.core.navigation

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.hoppie.HoppieApplication
import com.example.hoppie.core.components.BottomNavBar
import com.example.hoppie.core.components.HoppieNotice
import com.example.hoppie.core.utils.FilePreviewHelper
import com.example.hoppie.core.theme.HoppieScreenBackground
import com.example.hoppie.data.local.HoppieNotificationStore
import com.example.hoppie.data.local.NotificationCategory
import com.example.hoppie.data.local.ProfilePreferencesStore
import com.example.hoppie.data.nearby.NearbyRole
import com.example.hoppie.data.nearby.Phase
import com.example.hoppie.data.repository.FileRedistributionHook
import com.example.hoppie.di.LibraryContainer
import com.example.hoppie.features.home.HomeScreen
import com.example.hoppie.features.home.components.HomeHeader
import com.example.hoppie.features.library.LibraryScreen
import com.example.hoppie.features.notifications.NotificationsScreen
import com.example.hoppie.features.profile.ProfileScreen
import com.example.hoppie.features.receive.ReceiveScreen
import com.example.hoppie.features.receive.ReceiveViewModel
import com.example.hoppie.features.send.FileTransferState
import com.example.hoppie.features.send.SendScreen
import com.example.hoppie.features.send.SendViewModel
import com.example.hoppie.features.send.TransferStatus
import com.example.hoppie.features.send.isPayloadTransferActive
import com.example.hoppie.features.transfers.CompletedTransferHistory
import com.example.hoppie.features.transfers.TransfersContent
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map

@Composable
fun AppNavGraph(onSendVisibilityChanged: (Boolean) -> Unit) {
    val navController = rememberNavController()
    val context = LocalContext.current
    val app = context.applicationContext as HoppieApplication
    val suppressReopen = LocalSuppressReopen.current
    var askedNotificationPermission by rememberSaveable { mutableStateOf(false) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    LaunchedEffect(Unit) {
        if (!askedNotificationPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            askedNotificationPermission = true
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                suppressReopen(true)
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
    val notificationStore = remember(app) { HoppieNotificationStore.getInstance(app) }
    val initialUnreadCount = remember(notificationStore) {
        notificationStore.notifications.value.count { !it.isRead }
    }
    val unreadNotificationsCount = remember(notificationStore) {
        notificationStore.notifications.map { records -> records.count { !it.isRead } }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = initialUnreadCount)
    val nearby = app.nearby
    val link by app.transport.link.collectAsStateWithLifecycle()
    val reopenCoordinator: AppReopenCoordinator = viewModel()
    val sender: SendViewModel = viewModel()
    val completedHistory = remember(app) { CompletedTransferHistory(app) }
    val completedTransfers by remember(completedHistory) {
        completedHistory.observe()
    }.collectAsStateWithLifecycle(initialValue = null)
    val receiver: ReceiveViewModel = viewModel {
        ReceiveViewModel(
            shouldAutoSkipDuplicates = { ProfilePreferencesStore.readAutoSkipDuplicates(app) },
            record = { transfer, peer ->
                completedHistory.record(transfer, received = true, peerName = peer)
                recordTransferNotification(notificationStore, transfer, received = true, peerName = peer)
            }
        )
    }
    var ongoingFocusKey by remember { mutableIntStateOf(0) }
    LaunchedEffect(link) {
        val connection = link
        if (connection == null) {
            receiver.state.value.incoming?.let { receiver.onIncomingOfferEnded(it.offer.sessionId, "Disconnected.") }
        } else {
            connection.incoming.collect { offer ->
                if (offer != null) {
                    if (receiver.state.value.incoming?.offer?.sessionId != offer.sessionId &&
                        !receiver.onIncomingFileOffer(offer, connection)) {
                        connection.rejectBusy(offer)
                    }
                } else if (receiver.state.value.transfer == null) {
                    receiver.state.value.incoming?.let { receiver.onIncomingOfferEnded(it.offer.sessionId, "The file offer ended.") }
                }
            }
        }
    }
    val session by nearby.state.collectAsStateWithLifecycle()
    val sendingState by sender.state.collectAsStateWithLifecycle()
    val receivingState by receiver.state.collectAsStateWithLifecycle()
    val backStackEntry by navController.currentBackStackEntryAsState()
    var drawnEntry by remember { mutableStateOf<NavBackStackEntry?>(null) }
    val currentRoute = backStackEntry?.destination?.route ?: Screen.Home.route
    val isSend = currentRoute == Screen.Send.route
    val senderSession = session.takeIf { isSend && it.role == NearbyRole.Advertiser }
    val selected = MainDestination.entries.firstOrNull { it.screen.route == currentRoute }
    fun drawnMainDestination(): MainDestination? =
        MainDestination.entries.firstOrNull { it.screen.route == drawnEntry?.destination?.route }
    val libraryRepository = remember(app) { LibraryContainer.libraryRepository(app) }
    val receivedFiles by remember(libraryRepository) {
        libraryRepository.observeAllFiles()
    }.collectAsStateWithLifecycle(initialValue = emptyList())

    LaunchedEffect(libraryRepository, receiver) {
        libraryRepository.syncFromDeviceStorage()
        receiver.state
            .map { state -> state.transfer?.takeIf { !it.active && it.verifiedCount > 0 } }
            .distinctUntilChanged()
            .filterNotNull()
            .collect { libraryRepository.syncFromDeviceStorage() }
    }

    LaunchedEffect(isSend) { onSendVisibilityChanged(isSend) }

    LaunchedEffect(
        sendingState.transfer?.status,
        sendingState.transfer?.files?.size,
        receivingState.transfer?.status,
        receivingState.transfer?.files?.size
    ) {
        reopenCoordinator.syncTransferState(sendingState.transfer, receivingState.transfer)
    }

    LaunchedEffect(session.phase) {
        if (session.phase == Phase.Idle) {
            sender.stopWaitingForReceiver(sessionNotice = session.cardNotice, endedByPeer = true)
        }
    }

    LaunchedEffect(session.cardNotice) {
        session.cardNotice?.let { recordNoticeNotification(notificationStore, it) }
    }

    LaunchedEffect(sendingState.connectionNotice) {
        sendingState.connectionNotice?.let { recordNoticeNotification(notificationStore, it) }
    }

    LaunchedEffect(receivingState.cardNotice) {
        receivingState.cardNotice?.let { recordNoticeNotification(notificationStore, it) }
    }

    LaunchedEffect(sendingState.transfer?.status) {
        val transfer = sendingState.transfer
        if (transfer != null && !transfer.active) {
            recordTransferNotification(notificationStore, transfer, received = false, peerName = transfer.recipientName)
        }
    }

    fun selectMain(destination: MainDestination, savePoppedState: Boolean = true) {
        if (destination.screen.route == navController.currentDestination?.route) return
        if (destination == MainDestination.Home) {
            if (!navController.popBackStack(Screen.Home.route, inclusive = false)) {
                navController.navigate(Screen.Home.route) {
                    popUpTo(navController.graph.findStartDestination().id) { inclusive = true }
                    launchSingleTop = true
                }
            }
            return
        }
        navController.navigate(destination.screen.route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = savePoppedState }
            launchSingleTop = true
            restoreState = savePoppedState
        }
    }

    fun returnHome() {
        if (navController.currentDestination?.route == Screen.Home.route) return
        if (!navController.popBackStack(Screen.Home.route, inclusive = false)) {
            selectMain(MainDestination.Home, savePoppedState = false)
        }
    }

    fun openTransfersFromProgress() {
        ongoingFocusKey++
        selectMain(MainDestination.Transfers, savePoppedState = false)
    }

    val openNotifications: () -> Unit = remember(navController) {
        { navController.navigate(Screen.Notifications.route) { launchSingleTop = true } }
    }

    val readyForNavigation = backStackEntry != null
    val pendingAction = reopenCoordinator.pendingAction
    val actionSerial = reopenCoordinator.actionSerial
    LaunchedEffect(pendingAction, actionSerial, readyForNavigation) {
        if (pendingAction == ReopenAction.None || !readyForNavigation) return@LaunchedEffect
        reopenCoordinator.syncTransferState(sender.state.value.transfer, receiver.state.value.transfer)
        val hasActiveReturnTarget = reopenCoordinator.activeReturnTarget != null &&
            (sender.state.value.transfer.isPayloadTransferActive ||
                receiver.state.value.transfer.isPayloadTransferActive)
        if (pendingAction == ReopenAction.RestoreTransfersOngoing && hasActiveReturnTarget) {
            ongoingFocusKey++
            val activeRoute = navController.currentDestination?.route
            val fromProgress = activeRoute == Screen.Send.route || activeRoute == Screen.Receive.route
            selectMain(MainDestination.Transfers, savePoppedState = !fromProgress)
        } else {
            if (nearby.state.value.phase != Phase.Idle || nearby.state.value.notice != null || nearby.state.value.cardNotice != null) {
                nearby.stop()
                nearby.clearNotice()
            }
            sender.resetAbandonedSession()
            receiver.resetAbandonedSession()
            if (navController.currentDestination?.route != Screen.Home.route) {
                if (!navController.popBackStack(Screen.Home.route, inclusive = false)) {
                    selectMain(MainDestination.Home, savePoppedState = false)
                }
            }
        }
        reopenCoordinator.consumeAction(actionSerial)
    }

    LaunchedEffect(backStackEntry) {
        if (backStackEntry != null && selected != null &&
            !sender.state.value.transfer.isPayloadTransferActive &&
            !receiver.state.value.transfer.isPayloadTransferActive
        ) {
            sender.stopWaitingForReceiver()
            if (nearby.state.value.phase != Phase.Idle || nearby.state.value.notice != null || nearby.state.value.cardNotice != null) {
                nearby.stop()
            }
        }
    }

    val mainScreenInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    val sideInsets = mainScreenInsets.only(WindowInsetsSides.Horizontal)
    val density = LocalDensity.current
    val topInset = with(density) { mainScreenInsets.getTop(this).toDp() }
    val transferScreenInsets = WindowInsets.safeDrawing.only(
        WindowInsetsSides.Top + WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
    )
    val mainHeader = remember(mainScreenInsets, unreadNotificationsCount, openNotifications) {
        @Composable {
            Box(
                modifier = Modifier.fillMaxWidth().windowInsetsPadding(mainScreenInsets),
                contentAlignment = Alignment.TopCenter
            ) {
                HomeHeader(
                    unreadNotificationsCount = unreadNotificationsCount.value,
                    onNotifications = openNotifications,
                    modifier = Modifier.widthIn(max = 560.dp)
                        .padding(start = 16.dp, top = 6.dp, end = 16.dp)
                )
            }
        }
    }
    MainNavigationContainer(
        modifier = Modifier.fillMaxSize(),
        showMainChrome = { drawnMainDestination() != null },
        header = mainHeader,
        bottomBar = {
            BottomNavBar(drawnMainDestination() ?: MainDestination.Home, ::selectMain)
        }
    ) { headerHeight, bottomBarHeight ->
        val mainScreenInsetsModifier = Modifier
            .windowInsetsPadding(sideInsets)
            .padding(top = headerHeight, bottom = bottomBarHeight)
        val transferScreenInsetsModifier = Modifier.windowInsetsPadding(transferScreenInsets)

        @Composable
        fun destinationModifier(entry: NavBackStackEntry, contentInsets: Modifier): Modifier {
            val isActive = backStackEntry?.id == entry.id
            return Modifier
                .fillMaxSize()
                .onPlaced {
                    if (isActive && navController.currentBackStackEntry?.id == entry.id) drawnEntry = entry
                }
                .drawWithContent {
                    if (drawnEntry?.id == entry.id) drawContent()
                }
                .background(HoppieScreenBackground)
                .then(contentInsets)
        }
        NavHost(
            navController = navController,
            startDestination = Screen.Home.route,
            modifier = Modifier.fillMaxSize(),
            enterTransition = { EnterTransition.None },
            exitTransition = { ExitTransition.None },
            popEnterTransition = { EnterTransition.None },
            popExitTransition = { ExitTransition.None }
        ) {
            composable(Screen.Home.route) { entry ->
                Box(destinationModifier(entry, mainScreenInsetsModifier)) {
                    HomeScreen(
                        onSend = {
                            if (sender.state.value.transfer?.active == false) {
                                if (sender.state.value.transfer?.status == TransferStatus.Completed) {
                                    sender.finishCompletedTransfer()
                                } else {
                                    sender.closeTransfer()
                                }
                            }
                            navController.navigate(Screen.Send.route) { launchSingleTop = true }
                        },
                        onReceive = {
                            if (receiver.state.value.transfer?.active == false) {
                                receiver.closeTransfer()
                            }
                            navController.navigate(Screen.Receive.route) { launchSingleTop = true }
                        },
                        onSeeAll = { selectMain(MainDestination.Library) },
                        sharedHeaderHeight = (headerHeight - topInset).coerceAtLeast(0.dp),
                        receivedFiles = receivedFiles
                    )
                }
            }
            composable(Screen.Library.route) { entry ->
                Box(destinationModifier(entry, mainScreenInsetsModifier)) {
                    LibraryScreen(
                        onRedistributeFile = FileRedistributionHook { file ->
                            val uri = FilePreviewHelper.resolveShareableUri(app, file.filePath)
                            if (uri == null) {
                                Toast.makeText(
                                    context,
                                    "This file is no longer available on this device.",
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                if (sender.state.value.transfer?.active == false) {
                                    if (sender.state.value.transfer?.status == TransferStatus.Completed) {
                                        sender.finishCompletedTransfer()
                                    } else {
                                        sender.closeTransfer()
                                    }
                                }
                                sender.addFiles(listOf(uri))
                                navController.navigate(Screen.Send.route) { launchSingleTop = true }
                            }
                        }
                    )
                }
            }
            composable(Screen.Transfers.route) { entry ->
                Box(destinationModifier(entry, mainScreenInsetsModifier)) {
                    TransfersContent(
                        records = completedTransfers,
                        sending = sendingState.transfer,
                        receiving = receivingState.transfer,
                        focusOngoingKey = ongoingFocusKey
                    ) { received ->
                        val route = if (received) Screen.Receive.route else Screen.Send.route
                        navController.navigate(route) {
                            popUpTo(Screen.Transfers.route) { inclusive = true }
                            launchSingleTop = true
                        }
                    }
                }
            }
            composable(Screen.Profile.route) { entry ->
                Box(destinationModifier(entry, mainScreenInsetsModifier)) {
                    ProfileScreen()
                }
            }
            composable(Screen.Notifications.route) { entry ->
                Box(destinationModifier(entry, transferScreenInsetsModifier)) {
                    NotificationsScreen(onBack = { navController.popBackStack() })
                }
            }
            composable(Screen.Send.route) { entry ->
                val startNearby = rememberNearbyStart(nearby, app.bluetooth) { navController.currentBackStackEntry == entry }
                LaunchedEffect(senderSession?.generation, senderSession?.phase, link) {
                    val connected = nearby.state.value
                    val activeLink = app.transport.link.value
                    if (connected.phase == Phase.Idle) {
                        sender.stopWaitingForReceiver(sessionNotice = connected.cardNotice, endedByPeer = true)
                    }
                    if (connected == senderSession && connected.phase == Phase.Connected && activeLink != null) {
                        val peer = checkNotNull(connected.peer)
                        sender.offerConnectedFiles(connected.generation, peer.id, peer.name, activeLink::sender)
                    }
                }
                Box(destinationModifier(entry, transferScreenInsetsModifier)) {
                    SendScreen(
                        session = senderSession,
                        onStopSharing = {
                            sender.stopWaitingForReceiver()
                            if (nearby.state.value.role == NearbyRole.Advertiser) nearby.stop()
                        },
                        onDecision = nearby::decide,
                        model = sender,
                        onBack = { navController.popBackStack() },
                        onAdvertise = if (session.phase == Phase.Idle) {
                            { startNearby(NearbyRole.Advertiser) }
                        } else null,
                        onTransferDone = ::returnHome,
                        onOpenTransfers = ::openTransfersFromProgress,
                        idleNotice = session.cardNotice.takeIf { session.phase == Phase.Idle },
                        onDismissNotice = nearby::clearNotice
                    )
                }
            }
            composable(Screen.Receive.route) { entry ->
                val startNearby = rememberNearbyStart(nearby, app.bluetooth) { navController.currentBackStackEntry == entry }
                Box(destinationModifier(entry, transferScreenInsetsModifier)) {
                    ReceiveScreen(
                        model = receiver,
                        onTransferDone = ::returnHome,
                        onBack = { navController.popBackStack() },
                        nearby = session,
                        onScan = if (session.phase == Phase.Idle) {
                            { startNearby(NearbyRole.Discoverer) }
                        } else null,
                        onConnect = nearby::request,
                        onStop = nearby::stop,
                        onDecision = nearby::decide,
                        onOpenTransfers = ::openTransfersFromProgress,
                        onDismissNotice = nearby::clearNotice
                    )
                }
            }
        }
    }
}

@Composable
private fun MainNavigationContainer(
    modifier: Modifier = Modifier,
    showMainChrome: () -> Boolean,
    header: @Composable () -> Unit,
    bottomBar: @Composable () -> Unit,
    content: @Composable (headerHeight: Dp, bottomBarHeight: Dp) -> Unit
) {
    val density = LocalDensity.current
    val chromeDrawing = Modifier.drawWithContent {
        if (showMainChrome()) drawContent()
    }
    SubcomposeLayout(modifier) { constraints ->
        val headerPlaceables = subcompose("header") {
            Box(chromeDrawing, propagateMinConstraints = true) { header() }
        }.map {
            it.measure(constraints.copy(minHeight = 0))
        }
        val headerHeightPx = headerPlaceables.maxOfOrNull { it.height } ?: 0
        val headerHeightDp = with(density) { headerHeightPx.toDp() }
        val barPlaceables = subcompose("bottomBar") {
            Box(chromeDrawing, propagateMinConstraints = true) { bottomBar() }
        }.map {
            it.measure(constraints.copy(minWidth = 0, minHeight = 0))
        }
        val barHeightPx = barPlaceables.maxOfOrNull { it.height } ?: 0
        val barHeightDp = with(density) { barHeightPx.toDp() }
        val contentPlaceables = subcompose("content") {
            content(headerHeightDp, barHeightDp)
        }.map { it.measure(constraints) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            contentPlaceables.forEach { it.placeRelative(0, 0) }
            if (showMainChrome()) {
                headerPlaceables.forEach { it.placeRelative(0, 0) }
                barPlaceables.forEach { it.placeRelative(0, constraints.maxHeight - barHeightPx) }
            }
        }
    }
}

private fun recordNoticeNotification(store: HoppieNotificationStore, notice: HoppieNotice) {
    when (notice) {
        is HoppieNotice.FilesDeclined -> store.record(
            category = NotificationCategory.Declined,
            title = "Files declined",
            message = notice.message
        )
        is HoppieNotice.ConnectionDeclined -> store.record(
            category = NotificationCategory.Declined,
            title = "Connection declined",
            message = notice.message
        )
        is HoppieNotice.ConnectionLost -> store.record(
            category = NotificationCategory.ConnectionLost,
            title = "Connection Lost",
            message = notice.detail
        )
        is HoppieNotice.ConnectionFailed -> store.record(
            category = NotificationCategory.ConnectionFailed,
            title = "Connection failed",
            message = notice.message
        )
        is HoppieNotice.Info -> {
            val category = when {
                notice.title.contains("declined", ignoreCase = true) -> NotificationCategory.Declined
                notice.title.contains("cancelled", ignoreCase = true) ||
                    notice.title.contains("stopped", ignoreCase = true) -> NotificationCategory.StoppedSharing
                notice.title.contains("failed", ignoreCase = true) -> NotificationCategory.ConnectionFailed
                else -> NotificationCategory.Info
            }
            store.record(
                category = category,
                title = notice.title,
                message = notice.detail ?: notice.title
            )
        }
    }
}

private fun recordTransferNotification(
    store: HoppieNotificationStore,
    transfer: FileTransferState,
    received: Boolean,
    peerName: String?
) {
    val count = transfer.files.size
    val fileLabel = "$count file${if (count == 1) "" else "s"}"
    val peer = peerName?.takeIf { it.isNotBlank() } ?: "nearby device"
    when (transfer.status) {
        TransferStatus.Completed -> store.record(
            category = NotificationCategory.TransferCompleted,
            title = if (received) "Files received" else "Files sent",
            message = if (received) "Received $fileLabel from $peer." else "Sent $fileLabel to $peer."
        )
        TransferStatus.Cancelled -> store.record(
            category = NotificationCategory.StoppedSharing,
            title = "Transfer stopped",
            message = "Transfer of $fileLabel with $peer was cancelled."
        )
        TransferStatus.Failed -> store.record(
            category = NotificationCategory.ConnectionFailed,
            title = "Transfer failed",
            message = transfer.message ?: "Connection failed. Tap rescan when ready to send again."
        )
        TransferStatus.Preparing,
        TransferStatus.Transferring,
        TransferStatus.Verifying -> Unit
    }
}

package com.example.hoppie.features.home

import android.content.Context
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.hoppie.core.utils.FilePreviewHelper
import com.example.hoppie.data.local.entities.ReceivedFileEntity
import com.example.hoppie.data.repository.LibrarySortOption
import com.example.hoppie.di.LibraryContainer
import com.example.hoppie.features.home.components.HomeHeader
import com.example.hoppie.features.home.components.HomeMascot
import com.example.hoppie.features.home.components.RecentFilesSection
import com.example.hoppie.features.home.components.SendReceiveButtons
import com.example.hoppie.features.library.LibraryPreviewState
import com.example.hoppie.features.library.components.FilePreviewDialog
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(
    onSend: () -> Unit,
    onReceive: () -> Unit,
    onSeeAll: () -> Unit,
    unreadNotificationsCount: Int = 0,
    onOpenNotifications: () -> Unit = {}
) {
    val context = LocalContext.current
    val repository = remember(context) { LibraryContainer.libraryRepository(context) }
    val profilePrefs = remember(context) {
        context.applicationContext.getSharedPreferences("hoppie_profile_prefs", Context.MODE_PRIVATE)
    }
    val receivedFiles by remember(repository) {
        repository.observeFiles(searchQuery = "", category = null, sortOption = LibrarySortOption.Newest)
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val recentFiles = remember(receivedFiles) {
        receivedFiles.take(3).map { it.toRecentFile() }
    }
    val scope = rememberCoroutineScope()
    var previewState by remember { mutableStateOf<LibraryPreviewState?>(null) }

    LaunchedEffect(repository) {
        repository.syncFromDeviceStorage()
    }

    fun loadPreview(file: ReceivedFileEntity, pageIndex: Int = 0) {
        previewState = LibraryPreviewState(
            file = file,
            isLoading = true,
            result = null,
            currentPage = pageIndex
        )
        scope.launch {
            val cachePreviews = profilePrefs.getBoolean("auto_cache_previews", true)
            val result = FilePreviewHelper.loadPreview(
                context = context,
                filePathOrUri = file.filePath,
                fileName = file.fileName,
                sha256Hash = file.sha256Hash,
                pageIndex = pageIndex,
                cachePreview = cachePreviews
            )
            if (previewState?.file?.id == file.id) {
                previewState = LibraryPreviewState(
                    file = file,
                    isLoading = false,
                    result = result,
                    currentPage = pageIndex
                )
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val mascotHeight = (maxHeight * 0.42f).coerceIn(200.dp, 320.dp)
        val heroSpacing = (maxHeight * 0.045f).coerceIn(10.dp, 32.dp)
        Column(
            modifier = Modifier.widthIn(max = 560.dp).fillMaxSize()
                .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            HomeHeader(
                unreadNotificationsCount = unreadNotificationsCount,
                onNotifications = onOpenNotifications
            )
            Spacer(Modifier.height(heroSpacing))
            HomeMascot(Modifier.fillMaxWidth().height(mascotHeight))
            Spacer(Modifier.height(9.dp))
            SendReceiveButtons(onSend, onReceive, Modifier.widthIn(max = 380.dp).fillMaxWidth(0.80f))
            Spacer(Modifier.height(14.dp))
            RecentFilesSection(
                files = recentFiles,
                onSeeAll = onSeeAll,
                modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth(0.92f),
                onFileClick = { recent ->
                    recent.entity?.let { loadPreview(it, pageIndex = 0) }
                }
            )
            Spacer(Modifier.height(7.dp))
        }
    }

    previewState?.let { currentPreview ->
        FilePreviewDialog(
            state = currentPreview,
            onChangePdfPage = { page -> loadPreview(currentPreview.file, page) },
            onDismiss = { previewState = null }
        )
    }
}

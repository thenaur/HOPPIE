package com.example.hoppie.features.notifications

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.hoppie.data.local.HoppieNotificationRecord
import com.example.hoppie.data.local.HoppieNotificationStore
import com.example.hoppie.data.local.NotificationCategory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

enum class NotificationFilter(val label: String) {
    All("All"),
    Transfers("Transfers"),
    Alerts("Alerts")
}

data class NotificationsUiState(
    val items: List<HoppieNotificationRecord> = emptyList(),
    val selectedFilter: NotificationFilter = NotificationFilter.All,
    val unreadCount: Int = 0
)

class NotificationsViewModel(application: Application) : AndroidViewModel(application) {
    private val store = HoppieNotificationStore.getInstance(application)
    private val selectedFilter = MutableStateFlow(NotificationFilter.All)

    val uiState: StateFlow<NotificationsUiState> = combine(
        store.notifications,
        selectedFilter
    ) { allItems, filter ->
        val filtered = when (filter) {
            NotificationFilter.All -> allItems
            NotificationFilter.Transfers -> allItems.filter {
                it.category == NotificationCategory.TransferCompleted ||
                    it.category == NotificationCategory.Declined
            }
            NotificationFilter.Alerts -> allItems.filter {
                it.category == NotificationCategory.ConnectionLost ||
                    it.category == NotificationCategory.ConnectionFailed ||
                    it.category == NotificationCategory.StoppedSharing ||
                    it.category == NotificationCategory.Info
            }
        }
        NotificationsUiState(
            items = filtered,
            selectedFilter = filter,
            unreadCount = allItems.count { !it.isRead }
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = store.notifications.value.let { items ->
            NotificationsUiState(items = items, unreadCount = items.count { !it.isRead })
        }
    )

    fun onSelectFilter(filter: NotificationFilter) {
        selectedFilter.value = filter
    }

    fun onMarkRead(id: String) = store.markRead(id)

    fun onMarkAllRead() = store.markAllRead()

    fun onDismiss(id: String) = store.dismiss(id)

    fun onClearAll() = store.clearAll()
}

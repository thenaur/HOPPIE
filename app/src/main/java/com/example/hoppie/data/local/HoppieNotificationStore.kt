package com.example.hoppie.data.local

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

enum class NotificationCategory(val label: String) {
    TransferCompleted("Completed"),
    Declined("Declined"),
    StoppedSharing("Stopped"),
    ConnectionLost("Connection Lost"),
    ConnectionFailed("Connection Failed"),
    Info("Update")
}

data class HoppieNotificationRecord(
    val id: String = UUID.randomUUID().toString(),
    val category: NotificationCategory,
    val title: String,
    val message: String,
    val timestampMillis: Long = System.currentTimeMillis(),
    val isRead: Boolean = false
)

class HoppieNotificationStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _notifications = MutableStateFlow(loadAll())
    val notifications: StateFlow<List<HoppieNotificationRecord>> = _notifications.asStateFlow()

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == KEY_ITEMS) {
            _notifications.value = loadAll()
        }
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun record(
        category: NotificationCategory,
        title: String,
        message: String,
        timestampMillis: Long = System.currentTimeMillis()
    ) {
        val cleanTitle = title.trim()
        val cleanMessage = message.trim()
        if (cleanTitle.isEmpty() && cleanMessage.isEmpty()) return

        synchronized(this) {
            val current = loadAll()
            val duplicate = current.firstOrNull { existing ->
                existing.category == category &&
                    existing.title == cleanTitle &&
                    existing.message == cleanMessage &&
                    kotlin.math.abs(timestampMillis - existing.timestampMillis) <= DEDUP_WINDOW_MS
            }
            if (duplicate != null) return

            val entry = HoppieNotificationRecord(
                category = category,
                title = cleanTitle,
                message = cleanMessage,
                timestampMillis = timestampMillis,
                isRead = false
            )
            val updated = (listOf(entry) + current).take(MAX_RECORDS)
            persist(updated)
            HoppieSystemNotifier.notify(appContext, category, cleanTitle, cleanMessage)
        }
    }

    fun markRead(id: String) {
        synchronized(this) {
            val updated = loadAll().map { if (it.id == id) it.copy(isRead = true) else it }
            persist(updated)
        }
    }

    fun markAllRead() {
        synchronized(this) {
            val updated = loadAll().map { if (it.isRead) it else it.copy(isRead = true) }
            persist(updated)
        }
    }

    fun dismiss(id: String) {
        synchronized(this) {
            val updated = loadAll().filterNot { it.id == id }
            persist(updated)
        }
    }

    fun clearAll() {
        synchronized(this) {
            persist(emptyList())
        }
    }

    private fun persist(items: List<HoppieNotificationRecord>) {
        val array = JSONArray()
        items.forEach { item ->
            array.put(
                JSONObject()
                    .put("id", item.id)
                    .put("category", item.category.name)
                    .put("title", item.title)
                    .put("message", item.message)
                    .put("timestampMillis", item.timestampMillis)
                    .put("isRead", item.isRead)
            )
        }
        prefs.edit { putString(KEY_ITEMS, array.toString()) }
        _notifications.value = items
    }

    private fun loadAll(): List<HoppieNotificationRecord> {
        val raw = prefs.getString(KEY_ITEMS, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            List(array.length()) { index ->
                val obj = array.getJSONObject(index)
                val catName = obj.optString("category", NotificationCategory.Info.name)
                val category = NotificationCategory.entries.firstOrNull { it.name == catName }
                    ?: NotificationCategory.Info
                HoppieNotificationRecord(
                    id = obj.optString("id", UUID.randomUUID().toString()),
                    category = category,
                    title = obj.optString("title"),
                    message = obj.optString("message"),
                    timestampMillis = obj.optLong("timestampMillis", 0L),
                    isRead = obj.optBoolean("isRead", false)
                )
            }.sortedByDescending { it.timestampMillis }
        }.getOrDefault(emptyList())
    }

    companion object {
        private const val PREFS_NAME = "hoppie_notifications"
        private const val KEY_ITEMS = "records_json"
        private const val MAX_RECORDS = 100
        private const val DEDUP_WINDOW_MS = 2_500L

        @Volatile
        private var instance: HoppieNotificationStore? = null

        fun getInstance(context: Context): HoppieNotificationStore {
            return instance ?: synchronized(this) {
                instance ?: HoppieNotificationStore(context.applicationContext).also { instance = it }
            }
        }
    }
}

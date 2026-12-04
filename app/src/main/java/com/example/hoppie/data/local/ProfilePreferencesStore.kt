package com.example.hoppie.data.local

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Environment
import androidx.core.content.edit
import java.io.File
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ProfilePreferences(
    val deviceName: String = DEFAULT_DEVICE_NAME,
    val saveLocation: String = DEFAULT_SAVE_LOCATION,
    val autoSkipDuplicates: Boolean = true,
    val autoCachePreviews: Boolean = true
) {
    companion object {
        const val DEFAULT_DEVICE_NAME = "My Phone"
        const val DEFAULT_SAVE_LOCATION = "Downloads/Hoppie"
    }
}

data class SaveLocationSpec(
    val displayPath: String,
    val mediaStoreRelativePath: String,
    val useDocumentsCollection: Boolean,
    val subFolderPath: String
)

class ProfilePreferencesStore(context: Context) {
    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _preferences = MutableStateFlow(readCurrent())
    val preferences: StateFlow<ProfilePreferences> = _preferences.asStateFlow()

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        _preferences.value = readCurrent()
    }

    init {
        migrateLegacyKeysIfNeeded()
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    private fun migrateLegacyKeysIfNeeded() {
        val hasNewName = prefs.contains(KEY_DEVICE_NAME)
        val hasNewLocation = prefs.contains(KEY_SAVE_LOCATION)
        if (hasNewName && hasNewLocation) return
        prefs.edit {
            if (!hasNewName) {
                prefs.getString(LEGACY_KEY_DEVICE_NAME, null)
                    ?.takeIf { it.isNotBlank() }
                    ?.let { putString(KEY_DEVICE_NAME, it) }
            }
            if (!hasNewLocation) {
                prefs.getString(LEGACY_KEY_SAVE_LOCATION, null)
                    ?.takeIf { it.isNotBlank() }
                    ?.let { putString(KEY_SAVE_LOCATION, it) }
            }
        }
    }

    private fun readCurrent(): ProfilePreferences = ProfilePreferences(
        deviceName = readDeviceName(prefs),
        saveLocation = readSaveLocation(prefs),
        autoSkipDuplicates = prefs.getBoolean(KEY_AUTO_SKIP_DUPLICATES, true),
        autoCachePreviews = prefs.getBoolean(KEY_AUTO_CACHE_PREVIEWS, true)
    )

    fun updateDeviceName(name: String): Boolean {
        val cleaned = name.trim()
        if (cleaned.isEmpty()) return false
        prefs.edit {
            putString(KEY_DEVICE_NAME, cleaned)
            putString(LEGACY_KEY_DEVICE_NAME, cleaned)
        }
        _preferences.value = readCurrent()
        return true
    }

    fun updateSaveLocation(path: String): Boolean {
        val spec = resolveSaveLocationSpec(path)
        if (spec.displayPath.isBlank()) return false
        prefs.edit {
            putString(KEY_SAVE_LOCATION, spec.displayPath)
            putString(LEGACY_KEY_SAVE_LOCATION, spec.displayPath)
        }
        ensureSaveDirectoryExists(appContext, spec.displayPath)
        _preferences.value = readCurrent()
        return true
    }

    fun resetSaveLocation() {
        prefs.edit {
            putString(KEY_SAVE_LOCATION, ProfilePreferences.DEFAULT_SAVE_LOCATION)
            putString(LEGACY_KEY_SAVE_LOCATION, ProfilePreferences.DEFAULT_SAVE_LOCATION)
        }
        ensureSaveDirectoryExists(appContext, ProfilePreferences.DEFAULT_SAVE_LOCATION)
        _preferences.value = readCurrent()
    }

    fun setAutoSkipDuplicates(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_AUTO_SKIP_DUPLICATES, enabled) }
        _preferences.value = readCurrent()
    }

    fun setAutoCachePreviews(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_AUTO_CACHE_PREVIEWS, enabled) }
        _preferences.value = readCurrent()
    }

    companion object {
        const val PREFS_NAME = "hoppie_profile_prefs"
        const val KEY_DEVICE_NAME = "hoppie_device_name"
        const val KEY_SAVE_LOCATION = "hoppie_save_location"
        const val KEY_AUTO_SKIP_DUPLICATES = "auto_skip_duplicates"
        const val KEY_AUTO_CACHE_PREVIEWS = "auto_cache_previews"

        private const val LEGACY_KEY_DEVICE_NAME = "device_name"
        private const val LEGACY_KEY_SAVE_LOCATION = "save_location"

        fun readDeviceName(context: Context): String {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return readDeviceName(prefs)
        }

        private fun readDeviceName(prefs: SharedPreferences): String {
            val configured = prefs.getString(KEY_DEVICE_NAME, null)?.trim()?.takeIf { it.isNotEmpty() }
                ?: prefs.getString(LEGACY_KEY_DEVICE_NAME, null)?.trim()?.takeIf { it.isNotEmpty() }
            return configured ?: ProfilePreferences.DEFAULT_DEVICE_NAME
        }

        fun readSaveLocation(context: Context): String {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return readSaveLocation(prefs)
        }

        private fun readSaveLocation(prefs: SharedPreferences): String {
            val configured = prefs.getString(KEY_SAVE_LOCATION, null)?.trim()?.takeIf { it.isNotEmpty() }
                ?: prefs.getString(LEGACY_KEY_SAVE_LOCATION, null)?.trim()?.takeIf { it.isNotEmpty() }
            return configured ?: ProfilePreferences.DEFAULT_SAVE_LOCATION
        }

        fun readAutoSkipDuplicates(context: Context): Boolean {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return prefs.getBoolean(KEY_AUTO_SKIP_DUPLICATES, true)
        }

        private const val DIR_DOWNLOADS = "Download"
        private const val DIR_DOCUMENTS = "Documents"

        fun resolveSaveLocationSpec(rawPath: String): SaveLocationSpec {
            val normalizedSegments = rawPath
                .replace('\\', '/')
                .split('/')
                .map { it.trim() }
                .filter { it.isNotEmpty() && it != "." && it != ".." }

            if (normalizedSegments.isEmpty()) {
                return defaultSaveLocationSpec()
            }

            val firstLower = normalizedSegments.first().lowercase(Locale.ROOT)
            return when {
                firstLower == "downloads" || firstLower == "download" -> {
                    val rest = normalizedSegments.drop(1)
                    if (rest.isEmpty()) {
                        SaveLocationSpec(
                            displayPath = "Downloads",
                            mediaStoreRelativePath = "$DIR_DOWNLOADS/",
                            useDocumentsCollection = false,
                            subFolderPath = ""
                        )
                    } else if (rest.size == 1 && rest.first().equals("hoppie", ignoreCase = true)) {
                        defaultSaveLocationSpec()
                    } else {
                        val sub = rest.joinToString("/")
                        SaveLocationSpec(
                            displayPath = "Downloads/$sub",
                            mediaStoreRelativePath = "$DIR_DOWNLOADS/$sub/",
                            useDocumentsCollection = false,
                            subFolderPath = sub
                        )
                    }
                }

                firstLower == "documents" || firstLower == "document" -> {
                    val rest = normalizedSegments.drop(1)
                    val sub = rest.joinToString("/")
                    val relative = if (sub.isEmpty()) {
                        "$DIR_DOCUMENTS/"
                    } else {
                        "$DIR_DOCUMENTS/$sub/"
                    }
                    SaveLocationSpec(
                        displayPath = if (sub.isEmpty()) "Documents" else "Documents/$sub",
                        mediaStoreRelativePath = relative,
                        useDocumentsCollection = true,
                        subFolderPath = sub
                    )
                }

                else -> {
                    val sub = normalizedSegments.joinToString("/")
                    if (sub.equals("hoppie", ignoreCase = true)) {
                        defaultSaveLocationSpec()
                    } else {
                        SaveLocationSpec(
                            displayPath = "Downloads/$sub",
                            mediaStoreRelativePath = "$DIR_DOWNLOADS/$sub/",
                            useDocumentsCollection = false,
                            subFolderPath = sub
                        )
                    }
                }
            }
        }

        private fun defaultSaveLocationSpec() = SaveLocationSpec(
            displayPath = ProfilePreferences.DEFAULT_SAVE_LOCATION,
            mediaStoreRelativePath = "$DIR_DOWNLOADS/HOPPIE/",
            useDocumentsCollection = false,
            subFolderPath = "HOPPIE"
        )

        fun resolvePhysicalDirectory(context: Context, rawLocation: String = readSaveLocation(context)): File {
            val spec = resolveSaveLocationSpec(rawLocation)
            val envType = if (spec.useDocumentsCollection) {
                Environment.DIRECTORY_DOCUMENTS
            } else {
                Environment.DIRECTORY_DOWNLOADS
            }
            val publicBase = Environment.getExternalStoragePublicDirectory(envType)
            val publicTarget = if (spec.subFolderPath.isEmpty()) publicBase else File(publicBase, spec.subFolderPath)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                if (publicTarget.exists() || publicTarget.mkdirs()) {
                    if (publicTarget.canWrite()) return publicTarget
                }
            } else {
                runCatching { publicTarget.mkdirs() }
            }
            val appBase = context.applicationContext.getExternalFilesDir(envType) ?: context.applicationContext.filesDir
            return if (spec.subFolderPath.isEmpty()) appBase else File(appBase, spec.subFolderPath)
        }

        fun ensureSaveDirectoryExists(context: Context, rawLocation: String = readSaveLocation(context)): File? {
            return runCatching {
                val spec = resolveSaveLocationSpec(rawLocation)
                val envType = if (spec.useDocumentsCollection) {
                    Environment.DIRECTORY_DOCUMENTS
                } else {
                    Environment.DIRECTORY_DOWNLOADS
                }
                val publicBase = Environment.getExternalStoragePublicDirectory(envType)
                val publicTarget = if (spec.subFolderPath.isEmpty()) publicBase else File(publicBase, spec.subFolderPath)
                runCatching { publicTarget.mkdirs() }
                val fallback = resolvePhysicalDirectory(context, rawLocation)
                fallback.mkdirs()
                if (publicTarget.isDirectory) publicTarget else fallback
            }.getOrNull()
        }
    }
}

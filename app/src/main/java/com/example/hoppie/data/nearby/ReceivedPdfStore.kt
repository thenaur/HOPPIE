package com.example.hoppie.data.nearby

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.example.hoppie.core.components.OfferedFile
import com.example.hoppie.core.components.sha256
import com.example.hoppie.data.local.ProfilePreferencesStore
import com.example.hoppie.data.local.SaveLocationSpec
import com.example.hoppie.features.receive.StoredFile
import com.google.android.gms.nearby.connection.Payload
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal class ReceivedPdfStore(private val app: Context) {
    private val resolver get() = app.contentResolver

    private fun activeSpec(): SaveLocationSpec =
        ProfilePreferencesStore.resolveSaveLocationSpec(ProfilePreferencesStore.readSaveLocation(app))

    private fun mediaCollectionFor(spec: SaveLocationSpec): Uri =
        if (spec.useDocumentsCollection) {
            MediaStore.Files.getContentUri("external")
        } else {
            MediaStore.Downloads.EXTERNAL_CONTENT_URI
        }

    private fun legacyFolderFor(spec: SaveLocationSpec): File =
        ProfilePreferencesStore.resolvePhysicalDirectory(app, spec.displayPath)

    suspend fun inspect(files: List<OfferedFile>): List<StoredFile> = withContext(Dispatchers.IO) {
        val sizes = files.mapTo(mutableSetOf()) { it.sizeBytes }
        val spec = activeSpec()
        if (Build.VERSION.SDK_INT < 29) {
            val dir = legacyFolderFor(spec)
            return@withContext dir.listFiles().orEmpty().filter { it.isFile }.map {
                StoredFile(it.name, it.length(), if (it.length() in sizes) sha256(it::inputStream) else null)
            }
        }
        val collection = mediaCollectionFor(spec)
        val columns = arrayOf("_id", "_display_name", "_size")
        val targetPaths = buildSet {
            add(spec.mediaStoreRelativePath)
            if (spec.mediaStoreRelativePath.equals("${Environment.DIRECTORY_DOWNLOADS}/HOPPIE/", ignoreCase = true)) {
                add("${Environment.DIRECTORY_DOWNLOADS}/Hoppie/")
            }
        }.toList()
        val where = targetPaths.joinToString(" OR ") { "relative_path=?" }
        buildList {
            resolver.query(collection, columns, "($where) AND is_pending=0", targetPaths.toTypedArray(), null)?.use { rows ->
                while (rows.moveToNext()) {
                    val uri = ContentUris.withAppendedId(collection, rows.getLong(0))
                    val size = rows.getLong(2)
                    val hash = if (size in sizes) sha256 { checkNotNull(resolver.openInputStream(uri)) } else null
                    add(StoredFile(rows.getString(1), size, hash))
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    fun open(file: Payload.File): InputStream = if (Build.VERSION.SDK_INT >= 29) {
        checkNotNull(resolver.openInputStream(checkNotNull(file.asUri())))
    } else checkNotNull(file.asJavaFile()).inputStream()

    @Suppress("DEPRECATION")
    fun discardTemporary(payload: Payload) {
        val file = payload.asFile()
        try {
            if (Build.VERSION.SDK_INT >= 29) file?.asUri()?.let { resolver.delete(it, null, null) }
            else file?.asJavaFile()?.delete()
        } catch (_: SecurityException) {
            // Some providers allow reading the Nearby temporary URI but own its cleanup.
        } finally {
            payload.close()
        }
    }

    suspend fun save(fileInfo: OfferedFile, name: String, canPublish: () -> Boolean, open: () -> InputStream): Uri = withContext(Dispatchers.IO) {
        require(TransferFrame.safeName(name))
        val spec = activeSpec()
        ProfilePreferencesStore.ensureSaveDirectoryExists(app, spec.displayPath)
        if (Build.VERSION.SDK_INT >= 29) {
            val collection = mediaCollectionFor(spec)
            val values = ContentValues().apply {
                put("_display_name", name)
                put("mime_type", fileInfo.mimeType ?: "application/octet-stream")
                put("relative_path", spec.mediaStoreRelativePath)
                put("is_pending", 1)
            }
            val uri = checkNotNull(resolver.insert(collection, values))
            var published = false
            try {
                checkNotNull(resolver.openOutputStream(uri)).use { copyExact(open, it, fileInfo.sizeBytes) }
                check(sha256 { checkNotNull(resolver.openInputStream(uri)) } == fileInfo.sha256)
                currentCoroutineContext().ensureActive()
                check(canPublish())
                check(resolver.update(uri, ContentValues().apply { put("is_pending", 0) }, null, null) == 1)
                published = true
                uri
            } finally {
                if (!published) resolver.delete(uri, null, null)
            }
        } else {
            val targetDir = legacyFolderFor(spec)
            targetDir.mkdirs()
            val file = File(targetDir, name)
            check(file.createNewFile()) // Reserve exclusively before writing.
            var verified = false
            try {
                file.outputStream().use { copyExact(open, it, fileInfo.sizeBytes) }
                check(sha256(file::inputStream) == fileInfo.sha256)
                check(canPublish())
                val uri = runCatching {
                    FileProvider.getUriForFile(app, "${app.packageName}.received", file)
                }.getOrElse { Uri.fromFile(file) }
                verified = true
                uri
            } finally {
                if (!verified) file.delete()
            }
        }
    }

    private suspend fun copyExact(open: () -> InputStream, out: OutputStream, expected: Long) {
        open().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var count = 0L
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                count += n
                check(count <= expected)
                out.write(buffer, 0, n)
            }
            check(count == expected)
        }
    }
}

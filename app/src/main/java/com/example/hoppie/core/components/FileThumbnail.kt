package com.example.hoppie.core.components

import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.util.Size
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.hoppie.R
import com.example.hoppie.core.utils.FilePreviewHelper
import com.example.hoppie.core.utils.StorageFormatter
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val ThumbnailBorder = Color(0xFFE3EAF6)
private val ThumbnailSurface = Color(0xFFF5F8FD)

private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "tif", "tiff")

private object ThumbnailCache {
    private val cache = LruCache<String, Bitmap>(64)

    fun get(key: String): Bitmap? = cache.get(key)

    fun put(key: String, bitmap: Bitmap) {
        cache.put(key, bitmap)
    }
}

private val smallIconBitmaps = LruCache<Int, ImageBitmap>(6)

private fun smallIconBitmap(resources: Resources, @DrawableRes icon: Int, sampleSize: Int): ImageBitmap =
    smallIconBitmaps[icon] ?: checkNotNull(
        BitmapFactory.decodeResource(
            resources,
            icon,
            BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inScaled = false
            }
        )
    ).asImageBitmap().also { smallIconBitmaps.put(icon, it) }

internal suspend fun preloadNavigationIcons(resources: Resources) {
    withContext(Dispatchers.IO) {
        smallIconBitmap(resources, R.drawable.send_icon, 8)
        smallIconBitmap(resources, R.drawable.receive_icon, 8)
        smallIconBitmap(resources, R.drawable.home_icon, 8)
        smallIconBitmap(resources, R.drawable.library_icon, 8)
    }
}

@Composable
internal fun smallIconPainter(@DrawableRes icon: Int): Painter {
    val sampleSize = when (icon) {
        R.drawable.video_icon -> 4
        R.drawable.send_icon, R.drawable.receive_icon, R.drawable.home_icon,
        R.drawable.library_icon, R.drawable.settings_icon -> 8
        else -> return painterResource(icon)
    }
    val resources = LocalResources.current
    return remember(resources, icon) {
        BitmapPainter(smallIconBitmap(resources, icon, sampleSize))
    }
}

@Composable
internal fun FileThumbnail(
    category: FileCategory,
    fileName: String,
    modifier: Modifier = Modifier,
    uri: Uri? = null,
    filePathOrUri: String? = null,
    mimeType: String? = null,
    sha256: String? = null,
    size: Dp = 42.dp,
    cornerRadius: Dp = 10.dp,
    fallback: @Composable () -> Unit = {
        Image(
            painter = smallIconPainter(category.icon),
            contentDescription = null,
            modifier = Modifier.size(size),
            contentScale = ContentScale.Fit
        )
    }
) {
    val context = LocalContext.current
    val sizePx = with(LocalDensity.current) { size.roundToPx().coerceAtLeast(96) }
    val source = uri?.toString() ?: filePathOrUri?.takeIf { it.isNotBlank() }
    val cacheKey = "${source.orEmpty()}|${sha256.orEmpty()}|$fileName|$sizePx"

    val bitmap by produceState<Bitmap?>(initialValue = ThumbnailCache.get(cacheKey), key1 = cacheKey) {
        if (value != null) return@produceState
        val loaded = withContext(Dispatchers.IO) {
            loadThumbnailBitmap(
                context = context,
                uri = uri,
                filePathOrUri = filePathOrUri,
                fileName = fileName,
                mimeType = mimeType,
                category = category,
                sha256 = sha256,
                targetPx = sizePx
            )
        }
        if (loaded != null) {
            ThumbnailCache.put(cacheKey, loaded)
        }
        value = loaded
    }

    val shape = RoundedCornerShape(cornerRadius)
    val current = bitmap
    if (current != null) {
        Box(
            modifier = modifier
                .size(size)
                .clip(shape)
                .background(ThumbnailSurface, shape)
                .border(1.dp, ThumbnailBorder, shape),
            contentAlignment = Alignment.Center
        ) {
            Image(
                bitmap = current.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.size(size),
                contentScale = ContentScale.Crop
            )
        }
    } else {
        Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
            fallback()
        }
    }
}

private fun loadThumbnailBitmap(
    context: Context,
    uri: Uri?,
    filePathOrUri: String?,
    fileName: String,
    mimeType: String?,
    category: FileCategory,
    sha256: String?,
    targetPx: Int
): Bitmap? {
    val ext = fileName.substringAfterLast('.', "").lowercase()
    val isPdf = category == FileCategory.Pdf || ext == "pdf" || mimeType == "application/pdf"
    val isVideo = StorageFormatter.isVideo(fileName, mimeType)
    val isImage = category == FileCategory.Image || ext in IMAGE_EXTENSIONS || mimeType?.startsWith("image/") == true

    if (isPdf && !sha256.isNullOrBlank()) {
        val cachedPdf = File(FilePreviewHelper.previewCacheDir(context), "${sha256.take(16)}_p0.png")
        if (cachedPdf.isFile) {
            decodeSampledBitmap(targetPx) { cachedPdf.inputStream() }?.let { return it }
        }
    }

    val resolvedUri = uri ?: filePathOrUri?.takeIf { it.startsWith("content://") || it.startsWith("file://") }?.let(Uri::parse)
    val rawPath = filePathOrUri?.takeIf { it.isNotBlank() && !it.startsWith("content://") && !it.startsWith("file://") }

    if (resolvedUri == null && rawPath == null) return null

    return when {
        isVideo -> loadVideoThumbnail(context, resolvedUri, rawPath, targetPx)
        isImage -> loadImageThumbnail(context, resolvedUri, rawPath, targetPx)
        isPdf -> loadPdfThumbnail(context, resolvedUri, rawPath, targetPx)
        else -> null
    }
}

private fun loadImageThumbnail(
    context: Context,
    uri: Uri?,
    rawPath: String?,
    targetPx: Int
): Bitmap? {
    if (uri != null && uri.scheme == "content" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        runCatching {
            context.contentResolver.loadThumbnail(uri, Size(targetPx, targetPx), null)
        }.getOrNull()?.let { return it }
    }
    return decodeSampledBitmap(targetPx) { openStream(context, uri, rawPath) }
}

private fun loadVideoThumbnail(
    context: Context,
    uri: Uri?,
    rawPath: String?,
    targetPx: Int
): Bitmap? {
    if (uri != null && uri.scheme == "content" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        runCatching {
            context.contentResolver.loadThumbnail(uri, Size(targetPx, targetPx), null)
        }.getOrNull()?.let { return it }
    }
    val retriever = MediaMetadataRetriever()
    return try {
        when {
            uri != null -> retriever.setDataSource(context, uri)
            rawPath != null -> retriever.setDataSource(rawPath)
            else -> return null
        }
        val frame = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            retriever.getScaledFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, targetPx, targetPx)
        } else {
            @Suppress("DEPRECATION")
            retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        }
        frame
    } catch (_: Throwable) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}

private fun loadPdfThumbnail(
    context: Context,
    uri: Uri?,
    rawPath: String?,
    targetPx: Int
): Bitmap? {
    val descriptor = openFileDescriptor(context, uri, rawPath) ?: return null
    return try {
        descriptor.use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                if (renderer.pageCount <= 0) return null
                renderer.openPage(0).use { page ->
                    val pageWidth = page.width.coerceAtLeast(1)
                    val pageHeight = page.height.coerceAtLeast(1)
                    val scale = targetPx.toFloat() / minOf(pageWidth, pageHeight).toFloat()
                    val width = (pageWidth * scale).toInt().coerceIn(targetPx, targetPx * 3)
                    val height = (pageHeight * scale).toInt().coerceIn(targetPx, targetPx * 3)
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    Canvas(bitmap).drawColor(AndroidColor.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bitmap
                }
            }
        }
    } catch (_: Throwable) {
        null
    }
}

private fun decodeSampledBitmap(targetPx: Int, open: () -> InputStream?): Bitmap? {
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        while (bounds.outWidth / (sampleSize * 2) >= targetPx && bounds.outHeight / (sampleSize * 2) >= targetPx) {
            sampleSize *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        open()?.use { BitmapFactory.decodeStream(it, null, options) }
    } catch (_: Throwable) {
        null
    }
}

private fun openStream(context: Context, uri: Uri?, rawPath: String?): InputStream? {
    return runCatching {
        when {
            uri != null -> context.contentResolver.openInputStream(uri)
            rawPath != null -> File(rawPath).takeIf { it.isFile }?.inputStream()
            else -> null
        }
    }.getOrNull()
}

private fun openFileDescriptor(context: Context, uri: Uri?, rawPath: String?): ParcelFileDescriptor? {
    return runCatching {
        when {
            uri != null -> context.contentResolver.openFileDescriptor(uri, "r")
            rawPath != null -> File(rawPath).takeIf { it.isFile }?.let {
                ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            else -> null
        }
    }.getOrNull()
}

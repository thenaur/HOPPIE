package com.example.hoppie.features.home.components

import android.content.res.Resources
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.dp
import com.example.hoppie.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val HomeMascotMaxHeight = 320.dp

private val homeMascotBitmaps = LruCache<Int, ImageBitmap>(1)

private fun homeMascotBitmap(resources: Resources, density: Float): ImageBitmap {
    val sampleSize = if (HomeMascotMaxHeight.value * density <= 1000f) 2 else 1
    return homeMascotBitmaps[sampleSize] ?: checkNotNull(
        BitmapFactory.decodeResource(
            resources,
            R.drawable.hoppie_home,
            BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inScaled = false
            }
        )
    ).asImageBitmap().also { homeMascotBitmaps.put(sampleSize, it) }
}

internal suspend fun preloadHomeMascot(resources: Resources) {
    withContext(Dispatchers.IO) {
        homeMascotBitmap(resources, resources.displayMetrics.density)
    }
}

@Composable
internal fun HomeMascot(modifier: Modifier = Modifier) {
    val resources = LocalResources.current
    val density = LocalDensity.current.density
    val bitmap = remember(resources, density) { homeMascotBitmap(resources, density) }
    Image(
        painter = remember(bitmap) { BitmapPainter(bitmap) },
        contentDescription = "Hoppie, the mail-carrier bunny",
        contentScale = ContentScale.Fit,
        modifier = modifier
    )
}

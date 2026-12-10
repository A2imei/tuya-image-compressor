package cc.tpys

import android.content.Context
import android.graphics.ImageDecoder
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * List thumbnail.
 *
 * ImageDecoder is used instead of BitmapFactory because it applies the EXIF orientation automatically,
 * otherwise portrait photos would lie sideways in the list. setTargetSize only changes the decode target size,
 * so even a 108 megapixel image never loads whole into memory.
 */
@Composable
fun Thumbnail(item: Item, size: Dp = 46.dp, cacheKey: String = item.key) {
    val context = LocalContext.current
    var image by remember(cacheKey) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(cacheKey) {
        image = withContext(Dispatchers.IO) { decodeThumb(context, item, size, cacheKey) }
    }

    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(9.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center
    ) {
        image?.let {
            Image(
                bitmap = it,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

/**
 * Thumbnail memory cache.
 *
 * Composable state is dropped once a row scrolls off screen, and without a cache every return trips a new decode,
 * which makes long lists stutter. The cap is one eighth of the usable heap, and a 112 by 112
 * ARGB bitmap is about 49 KB, so a thousand entries fit and no manual cleanup is needed.
 */
internal object ThumbCache {
    private val maxKb = (Runtime.getRuntime().maxMemory() / 1024 / 8).toInt().coerceAtLeast(4096)

    val lru = object : LruCache<String, ImageBitmap>(maxKb) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            (value.width * value.height * 4 / 1024).coerceAtLeast(1)
    }
}

internal fun decodeThumb(
    context: Context,
    item: Item,
    size: Dp,
    keyHint: String = item.key
): ImageBitmap? = runCatching {
    val px = (size.value * context.resources.displayMetrics.density).toInt().coerceIn(48, 320)
    val cacheKey = "$keyHint@$px"
    ThumbCache.lru.get(cacheKey)?.let { return@runCatching it }

    val source = if (item.path != null) {
        ImageDecoder.createSource(File(item.path))
    } else {
        ImageDecoder.createSource(context.contentResolver, item.uri!!)
    }

    val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val w = info.size.width
        val h = info.size.height
        if (w > 0 && h > 0) {
            // The short edge fills the square, which with Crop leaves no black bars and never decodes above the source size
            val scale = (px.toFloat() / minOf(w, h)).coerceAtMost(1f)
            decoder.setTargetSize(
                (w * scale).toInt().coerceAtLeast(1),
                (h * scale).toInt().coerceAtLeast(1)
            )
        }
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }.asImageBitmap()

    ThumbCache.lru.put(cacheKey, bitmap)
    bitmap
}.getOrNull()

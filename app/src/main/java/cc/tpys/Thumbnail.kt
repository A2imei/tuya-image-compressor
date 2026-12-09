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
 * 列表缩略图。
 *
 * 用 ImageDecoder 而不是 BitmapFactory：它会按 EXIF 方向自动转正，
 * 否则竖拍照片在列表里全是横躺的。setTargetSize 只是改解码目标尺寸，
 * 108MP 的图也不会整张进内存。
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
 * 缩略图内存缓存。
 *
 * 列表滚出屏幕后 composable 被回收，没有缓存时每次滚回来都要重新解码，
 * 长列表上下滑会一顿一顿。按「可用堆的 1/8」设上限，一张 112×112 的
 * ARGB 约 49KB，通常能放上千张，也不需要手动清理。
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
            // 短边铺满正方形，配合 Crop 正好不留黑边，也不会把大图放大解码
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

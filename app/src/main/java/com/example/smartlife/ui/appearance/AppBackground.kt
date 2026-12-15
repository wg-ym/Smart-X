package com.example.smartlife.ui.appearance

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.smartlife.model.AppearanceSettings
import com.example.smartlife.ui.theme.WhaleCyan20
import com.example.smartlife.ui.theme.WhaleCyan80
import com.example.smartlife.ui.theme.isDarkSurface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 页面背景层：一张可选的本地图片 + 一层海水渐变兜底。
 *
 * 为什么背景放在整个页面的最外层而不是每张卡片里各画一次：
 * 玻璃卡片是半透明的，它「透过来的东西」必须是它背后真实的像素。
 * 只有在最外层铺一次背景图，卡片叠上去才像一块压在水面上的玻璃；
 * 每张卡片自己画背景图会变成一堆互相错位的小照片。
 *
 * 图片既可以是静态位图，也可以是动图（GIF）。两条路径互斥：
 * 动图交给 [AnimatedBackdrop]，静态图仍是老的 `Image` + 采样解码。
 *
 * @param appearance 读 backgroundImagePath / backgroundOpacity
 * @param scrim 盖在图片上的一层遮罩，默认用主题背景色轻微压一下。
 *   垫这一层是因为用户挑的照片可能很亮，纯白照片上白色字会看不见；
 *   默认只要 0.15，既能保住文字对比度又不至于把照片压灰。
 */
@Composable
fun AppBackground(
    appearance: AppearanceSettings,
    modifier: Modifier = Modifier,
    scrim: Color? = null,
    content: @Composable () -> Unit
) {
    val dark = MaterialTheme.colorScheme.isDarkSurface()
    // 无图时的「一片海」：暗色从深海往浅青微微上浮，亮色从浪花白过渡到浅青。
    val seaGradient = if (dark) {
        Brush.verticalGradient(listOf(DeepSeaBottom, WhaleCyan20.copy(alpha = 0.55f)))
    } else {
        Brush.verticalGradient(listOf(Color.White, WhaleCyan80.copy(alpha = 0.85f)))
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val density = LocalDensity.current
        // 按容器真实像素尺寸采样，而不是按图片原始分辨率。
        // 一张 4000×3000 的相机照片原样解出来是 48MB，中端机直接 OOM。
        val targetWidth = with(density) { maxWidth.roundToPx() }.coerceAtLeast(1)
        val targetHeight = with(density) { maxHeight.roundToPx() }.coerceAtLeast(1)
        val path = appearance.backgroundImagePath

        // 先问「它是不是动图」，答案出来之前两条路都不画（只露兜底渐变）。
        // 为什么不直接先走静态解码：GIF 的首帧可能有几十 MB，白解再丢掉是纯浪费。
        val animatedState = rememberAnimatedBackground(path, targetWidth, targetHeight)
        val animatedDrawable = (animatedState as? AnimatedBackgroundState.Animated)?.drawable
        // 只有确认不是动图才走静态采样路径：那条路径的降采样是防全景图 OOM 的，不能为了 GIF 拆掉。
        val staticImage =
            if (animatedState is AnimatedBackgroundState.NotAnimated) {
                rememberSampledBitmap(path, targetWidth, targetHeight)
            } else {
                null
            }

        // 兜底色永远先画：图片加载中、文件被删、解码失败都自然露出这片渐变，
        // 不需要额外的错误分支，也不会闪白屏。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(seaGradient)
        )

        val opacity = appearance.backgroundOpacity.coerceIn(0, 100) / 100f
        if (animatedDrawable != null) {
            AnimatedBackdrop(
                drawable = animatedDrawable,
                opacity = opacity,
                modifier = Modifier.fillMaxSize()
            )
        } else if (staticImage != null) {
            Image(
                bitmap = staticImage,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(opacity)
            )
        }

        // 动图和静图共用同一层遮罩与同一个不透明度语义：
        // 用户把不透明度拉到 20%，GIF 也必须是 20%，不能出现「设了透明还是全不透明」。
        if (animatedDrawable != null || staticImage != null) {
            val scrimColor = scrim ?: MaterialTheme.colorScheme.background.copy(alpha = 0.15f)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(scrimColor)
            )
        }

        content()
    }
}

/** 暗色海水渐变的收尾色，比品牌色更深一点，屏幕下方不会发灰。 */
private val DeepSeaBottom = Color(0xFF071A2B)

private const val TAG = "AppBackground"

/** GIF 魔术字节的长度（"GIF87a" / "GIF89a"）。 */
private const val GIF_HEADER_SIZE = 6

/**
 * 动图解码的像素预算相对屏幕像素的倍数。
 *
 * 为什么是「屏幕像素的 2 倍」这个量级：AnimatedImageDrawable 每一帧都是 ARGB_8888，
 * 一帧 2 倍屏幕像素在 1080×2400 的机器上约 20MB，而它内部至少要留两帧做显示与解码的交换。
 * 再往上加，动图背景就很容易在中端机上被系统杀掉。静态图那一侧的像素预算也是同一个量级。
 */
private const val ANIMATED_PIXEL_FACTOR = 2

/**
 * 背景图当前该走哪条渲染路径。
 *
 * 为什么要三态而不是「有没有动图」两态：判定要先读文件头，这是一次 IO。
 * 如果一上来就假定是静态图、同时开始静态解码，那么 GIF 会被白解一次首帧；
 * 如果一上来就假定是动图，普通照片会白等一次 IO 才出现。
 * 多一个 [Checking] 态，两边都只做该做的事，判定期间露出兜底渐变（本来就有的东西）。
 */
internal sealed interface AnimatedBackgroundState {
    /** 还在读文件头 / 还没解出来，这一帧什么都不画。 */
    object Checking : AnimatedBackgroundState

    /** 确认是动图，且已经解好可以直接画。 */
    data class Animated(val drawable: AnimatedImageDrawable) : AnimatedBackgroundState

    /** 不是动图，或者动图解不出来 —— 交给静态采样路径（它自己会对失败做降级）。 */
    object NotAnimated : AnimatedBackgroundState
}

/**
 * 判定并在 IO 线程解出动图。
 *
 * 判定分两层，因为两层都会骗人：
 * - 只看扩展名不行：选图逻辑保留的是原扩展名，用户可能把 .gif 改名成 .jpg，
 *   也可能是个没有任何扩展名的文件。
 * - 只看文件头也不行：「GIF89a」开头的也可能只有一帧（那就是一张静态图）。
 * 所以先用魔术字节筛掉绝大多数静态图（省掉一次完整解码），
 * 再由 ImageDecoder 解出来的 drawable 到底是不是 [AnimatedImageDrawable] 做最终判断。
 */
@Composable
private fun rememberAnimatedBackground(
    path: String?,
    targetWidth: Int,
    targetHeight: Int
): AnimatedBackgroundState {
    // 不用 produceState：它在 key 变化时会保留上一轮的值，换图那一瞬会继续画旧 GIF 的帧
    // （旧文件可能已经被选图逻辑覆盖或删掉了）。这里按 key 重建，换图先无条件回到 [Checking]，
    // 露出兜底渐变，再交出判定结果。
    val state = remember(path, targetWidth, targetHeight) {
        mutableStateOf<AnimatedBackgroundState>(AnimatedBackgroundState.Checking)
    }
    LaunchedEffect(path, targetWidth, targetHeight) {
        state.value = if (path.isNullOrBlank() || targetWidth <= 0 || targetHeight <= 0) {
            AnimatedBackgroundState.NotAnimated
        } else {
            // 读盘 + 解码都是 IO，几百毫秒起步，不能挂在首帧上。
            withContext(Dispatchers.IO) {
                if (!isGifFile(path)) {
                    AnimatedBackgroundState.NotAnimated
                } else {
                    val drawable = decodeAnimatedDrawable(path, targetWidth, targetHeight)
                    if (drawable != null) {
                        AnimatedBackgroundState.Animated(drawable)
                    } else {
                        AnimatedBackgroundState.NotAnimated
                    }
                }
            }
        }
    }
    return state.value
}

/**
 * 纯函数：只看开头几个字节判断是不是 GIF 容器。
 *
 * 抽成不碰文件系统的纯函数，是为了能在别处（比如选图时提示「这是动图」）单独调用或测试。
 * 注意它只能说「值得让 ImageDecoder 试一次」，单帧 GIF 同样会通过这里。
 */
internal fun isGifHeader(header: ByteArray): Boolean {
    if (header.size < GIF_HEADER_SIZE) return false
    val tag = String(header, 0, GIF_HEADER_SIZE, Charsets.US_ASCII)
    return tag == "GIF87a" || tag == "GIF89a"
}

/** 读文件头 6 个字节再看 [isGifHeader]；读不出来（文件没了、权限没了）就当不是动图。 */
internal fun isGifFile(path: String): Boolean {
    return try {
        FileInputStream(File(path)).use { input ->
            val header = ByteArray(GIF_HEADER_SIZE)
            var read = 0
            while (read < header.size) {
                val count = input.read(header, read, header.size - read)
                if (count <= 0) break
                read += count
            }
            // 不足 6 字节时数组尾部是 0，isGifHeader 自然返回 false。
            isGifHeader(header)
        }
    } catch (e: Exception) {
        false
    }
}

/**
 * 把动图解成会自己走的 [AnimatedImageDrawable]，不是动图 / 解不出来时返回 null。
 *
 * 为什么选 ImageDecoder 而不是 Movie：
 * Movie 从 API 28 起就废弃了，它把整段动画当成一次性可 seek 的数据、对超大 GIF 的内存表现很差；
 * ImageDecoder 是系统自己的解码器，支持按需解帧、支持 setTargetSize 直接解到目标尺寸，
 * 「内存可控 + 真的会动」这两点它都满足，且 minSdk 29 已经覆盖它（API 28+ 可用）。
 *
 * 失败一律返回 null，由调用方退回静态采样路径 —— 背景图坏了不该影响打开 App，
 * 也不该留下一片黑：静态路径同样失败时，最底下的海水渐变会自然露出来。
 */
internal fun decodeAnimatedDrawable(
    path: String,
    targetWidth: Int,
    targetHeight: Int
): AnimatedImageDrawable? {
    val file = File(path)
    if (!file.exists() || !file.canRead()) return null

    return try {
        val source = ImageDecoder.createSource(file)
        val drawable = ImageDecoder.decodeDrawable(source) { decoder, info, _ ->
            // 目标尺寸在「解码前」这一个回调里定，原因是动图的每一帧都常驻内存：
            // 4000×3000 的 GIF 按原尺寸解一帧就是 48MB，缩放必须发生在解码阶段，
            // 事后拿到 Bitmap 再缩已经付过内存了。
            // 原始尺寸直接取 info.size（GIF 头里的逻辑屏幕尺寸），不用再开一趟 BitmapFactory。
            val srcWidth = info.size.width
            val srcHeight = info.size.height
            if (srcWidth > 0 && srcHeight > 0) {
                val (dstWidth, dstHeight) =
                    animatedTargetSize(srcWidth, srcHeight, targetWidth, targetHeight)
                try {
                    decoder.setTargetSize(dstWidth, dstHeight)
                } catch (e: Exception) {
                    // 个别 ROM 对动图的目标尺寸支持不全，抛出来会连带整个解码失败。
                    // 退一步：宁可解出原尺寸的动图（内存大一点），也比背景直接消失好。
                    Log.w(
                        TAG,
                        "动图按目标尺寸 $dstWidth x $dstHeight 解码失败，退回原始尺寸：$path",
                        e
                    )
                }
            }
        }

        val animated = drawable as? AnimatedImageDrawable
        if (animated == null) {
            // ImageDecoder 对单帧 GIF 给的是静态 drawable，交给静态采样路径更省内存。
            null
        } else {
            val budget = animatedPixelBudget(targetWidth, targetHeight)
            val actualWidth = animated.intrinsicWidth
            val actualHeight = animated.intrinsicHeight
            if (actualWidth.toLong() * actualHeight.toLong() > budget) {
                // 目标尺寸被静默忽略时不会抛异常，只能事后记一笔，方便线上排查卡顿。
                Log.w(
                    TAG,
                    "动图实际解码尺寸 ${actualWidth}x$actualHeight 超出像素预算 $budget：$path"
                )
            }
            animated
        }
    } catch (e: OutOfMemoryError) {
        Log.w(TAG, "动图解码内存不足，退回静态背景：$path", e)
        null
    } catch (e: Exception) {
        Log.w(TAG, "动图解码失败，退回静态背景：$path", e)
        null
    }
}

/** 动图允许占用的像素数：屏幕像素乘以 [ANIMATED_PIXEL_FACTOR]。 */
private fun animatedPixelBudget(targetWidth: Int, targetHeight: Int): Long {
    val screenPixels = targetWidth.toLong() * targetHeight.toLong()
    return maxOf(1L, screenPixels) * ANIMATED_PIXEL_FACTOR
}

/**
 * 算动图的目标解码尺寸：等比缩放到「刚好盖住容器」，且不超过原图、不超过像素预算。
 *
 * 为什么必须等比：绘制侧用的是 Crop 语义，硬把目标尺寸设成容器尺寸会把动图压扁变形。
 * 为什么不放大到超过原图：屏幕比原图大时放大只会更糊，还白占内存。
 */
private fun animatedTargetSize(
    srcWidth: Int,
    srcHeight: Int,
    targetWidth: Int,
    targetHeight: Int
): Pair<Int, Int> {
    val coverScale = maxOf(
        targetWidth.toFloat() / srcWidth,
        targetHeight.toFloat() / srcHeight
    ).coerceAtMost(1f)

    var width = (srcWidth * coverScale).roundToInt().coerceAtLeast(1)
    var height = (srcHeight * coverScale).roundToInt().coerceAtLeast(1)

    // 极端长宽比的动图（竖屏全景之类）按上面算出来可能仍然很大，再按像素预算压一道。
    val budget = animatedPixelBudget(targetWidth, targetHeight)
    val pixels = width.toLong() * height.toLong()
    if (pixels > budget) {
        val shrink = sqrt(budget.toDouble() / pixels.toDouble())
        width = (width * shrink).roundToInt().coerceAtLeast(1)
        height = (height * shrink).roundToInt().coerceAtLeast(1)
    }
    return width to height
}

/**
 * 动图背景的实际绘制。
 *
 * 为什么不能直接用 `Image`：`Image` 只认 [ImageBitmap]，那是一张静态像素快照，
 * 动图只会显示成首帧。所以这里自己当 Drawable 的宿主：
 * - [Drawable.Callback.invalidateDrawable] 每来一次就让帧计数 +1；
 * - 帧计数在 [Canvas] 的绘制作用域里被读到，Compose 因此只重跑「绘制」这一段，
 *   不重组、不重新布局，和普通属性动画的成本差不多。
 *
 * 省电：`AnimatedImageDrawable` 自己不会跑，只有 [AnimatedImageDrawable.start] 之后
 * 才会有帧回调。所以它一旦不可见（页面离开、App 进后台、不透明度被拉到 0），
 * 我们就 `stop()`，不进绘制循环、也就不耗电；回到前台再 `start()`。
 */
@Composable
private fun AnimatedBackdrop(
    drawable: AnimatedImageDrawable,
    opacity: Float,
    modifier: Modifier = Modifier
) {
    val frameTick = remember(drawable) { mutableIntStateOf(0) }
    val handler = remember(drawable) { Handler(Looper.getMainLooper()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val shouldRun = opacity > 0f

    // 回调必须挂在主线程，且离开组合时解掉：回调里持有我们的状态对象，
    // 不清掉的话 drawable 会拖着一整个已废弃的组合一起泄漏。
    DisposableEffect(drawable, handler) {
        drawable.callback = object : Drawable.Callback {
            override fun invalidateDrawable(who: Drawable) {
                frameTick.intValue++
            }

            // 按时间投递/撤销：这是 View 里 Drawable.Callback 的标准实现方式。
            // 这里不能空着 —— 一旦某个版本的实现依赖 scheduleDrawable 排帧，空实现会让动画卡住。
            override fun scheduleDrawable(who: Drawable, what: Runnable, whenMs: Long) {
                handler.postAtTime(what, whenMs)
            }

            override fun unscheduleDrawable(who: Drawable, what: Runnable) {
                handler.removeCallbacks(what)
            }
        }
        onDispose {
            drawable.stop()
            drawable.callback = null
        }
    }

    // 可见性跟着生命周期走：onStop 之后即使还有残留回调也不会再有绘制，动画必须停。
    DisposableEffect(lifecycleOwner, drawable, shouldRun) {
        // 不透明度被拉到 0（或页面被判定为不需要动）时立刻停，不用等下一轮绘制。
        if (!shouldRun) drawable.stop()
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> if (shouldRun) drawable.start()
                Lifecycle.Event.ON_STOP -> drawable.stop()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        // 组合重建时生命周期可能已经是 STARTED，事件早已发生，所以要补一次 start。
        if (shouldRun && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            drawable.start()
        }
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Canvas(modifier = modifier.clipToBounds().alpha(opacity)) {
        // 读一下帧计数以订阅重绘：这是整条链路里唯一「让下一帧发生」的东西。
        frameTick.intValue
        // 全透明等于「不要背景」，连一次缩放计算都不做。
        if (opacity <= 0f) return@Canvas

        val frameWidth = drawable.intrinsicWidth
        val frameHeight = drawable.intrinsicHeight
        if (frameWidth <= 0 || frameHeight <= 0) return@Canvas

        // 和静态路径的 ContentScale.Crop 对齐：等比放大到盖满容器，多出来的居中裁掉。
        val scale = maxOf(size.width / frameWidth, size.height / frameHeight)
        val drawWidth = frameWidth * scale
        val drawHeight = frameHeight * scale
        val left = ((size.width - drawWidth) / 2f).roundToInt()
        val top = ((size.height - drawHeight) / 2f).roundToInt()
        drawable.setBounds(
            left,
            top,
            left + drawWidth.roundToInt(),
            top + drawHeight.roundToInt()
        )
        // 直接画到原生 canvas：Drawable.draw 需要 android.graphics.Canvas，
        // 它推进帧也是在 draw 里发生的（每画一次就前进到当前时间对应的那一帧）。
        //
        // 必须自己 save/restore 并把绘制范围夹在容器内：
        // Drawable.draw 用的是我们传进去的原生 canvas，它不会自动裁剪到 Compose 的
        // 布局边界。缩放后的 drawWidth/drawHeight 比容器大（ContentScale.Crop 的
        // 必然结果），一旦不裁剪，多出来的部分会画到兄弟节点甚至屏幕外，
        // 表现为「底部导航被一块多余的海水盖住」这类怪象。
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            val checkpoint = native.save()
            native.clipRect(0, 0, size.width.roundToInt(), size.height.roundToInt())
            try {
                drawable.draw(native)
            } finally {
                native.restoreToCount(checkpoint)
            }
        }
    }
}

/**
 * 按目标像素尺寸采样解码本地图片，失败返回 null。
 *
 * 两趟解码是标准做法：第一趟只读尺寸（[BitmapFactory.Options.inJustDecodeBounds]），
 * 算出 2 的幂次采样率，第二趟才真正分配内存。采样率只能是 2 的幂，
 * 这是 BitmapFactory 的约定，传别的值会被向下取整。
 *
 * 缓存键里带上目标尺寸：横竖屏切换后屏幕变大，需要按新尺寸重新解一次。
 *
 * 静图（PNG/JPEG/WebP）和动图失败降级都走这条路径，所以这里的降采样一道都不能省：
 * 全景照片按原分辨率解出来就是几十 MB，正是它把 OOM 挡住。
 */
@Composable
internal fun rememberSampledBitmap(
    path: String?,
    targetWidth: Int,
    targetHeight: Int
): ImageBitmap? {
    val bitmap = produceState<Bitmap?>(initialValue = null, path, targetWidth, targetHeight) {
        value = if (path.isNullOrBlank() || targetWidth <= 0 || targetHeight <= 0) {
            null
        } else {
            // 解码放到 IO 线程：几百毫秒的活不能卡在首帧上。
            withContext(Dispatchers.IO) { decodeSampled(path, targetWidth, targetHeight) }
        }
    }.value
    return bitmap?.asImageBitmap()
}

/** 真正读盘 + 解码的地方。任何异常都吞掉，背景图坏了不该影响打开 App。 */
internal fun decodeSampled(path: String, targetWidth: Int, targetHeight: Int): Bitmap? {
    return try {
        val file = File(path)
        if (!file.exists() || !file.canRead()) return null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val srcWidth = bounds.outWidth
        val srcHeight = bounds.outHeight
        if (srcWidth <= 0 || srcHeight <= 0) return null

        // 第一步：算出「解码后仍能盖住目标区域」范围内的最大采样率。
        // Crop 模式下真正生效的是较小的那个缩放比，取两个方向比值的较小值才不会
        // 把图片缩到比屏幕还小（那样只好放大，反而更糊）。
        val fitRatio = minOf(srcWidth / targetWidth, srcHeight / targetHeight)
        var sample = 1
        while (sample * 2 <= maxOf(1, fitRatio)) {
            sample *= 2
        }

        // 第二步：按像素预算再兜一道。极端长宽比的图（全景 8000×1000 之类）
        // 按上面算出来采样率还是 1，直接解会占十几 MB，这里强行降到目标像素的 2 倍以内。
        val maxPixels = targetWidth.toLong() * targetHeight.toLong() * 2
        while (
            sample < 64 &&
            (srcWidth.toLong() / sample) * (srcHeight.toLong() / sample) > maxPixels
        ) {
            sample *= 2
        }

        BitmapFactory.decodeFile(
            path,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                // 背景是铺满屏的大图，565 省一半内存，肉眼看不出色带。
                inPreferredConfig = Bitmap.Config.RGB_565
            }
        )
    } catch (e: OutOfMemoryError) {
        null
    } catch (e: Exception) {
        null
    }
}

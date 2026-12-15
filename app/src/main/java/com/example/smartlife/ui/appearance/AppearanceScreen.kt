package com.example.smartlife.ui.appearance

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.smartlife.model.AppearancePresets
import com.example.smartlife.model.AppearanceSettings
import com.example.smartlife.ui.components.SectionCard
import com.example.smartlife.ui.components.SwitchRow
import com.example.smartlife.ui.components.TitleBar
import com.example.smartlife.ui.theme.hslColor
import com.example.smartlife.ui.theme.toHsl
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 外观设置页。
 *
 * 这个界面是纯「受控组件」：显示什么完全由 [appearance] 决定，任何改动都通过
 * [AppearanceActions] 往外传，自己不碰 SharedPreferences / 仓储。
 * 唯一的例外是复制背景图落盘——那件事必须发生在这里，因为
 * 用户选出来的 content:// URI 只有本次会话有效，等事件传到上层时
 * 再去读可能已经被系统收回了。
 */
@Composable
fun AppearanceScreen(
    appearance: AppearanceSettings,
    actions: AppearanceActions,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // 复制图片是磁盘 + 解码操作，放在 IO 线程做，界面显示一行「处理中」。
    var importing by remember { mutableStateOf(false) }

    val pickImage = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        importing = true
        scope.launch {
            val path = copyBackgroundToPrivateStorage(context, uri)
            importing = false
            if (path == null) {
                Toast.makeText(context, "这张图片读不出来，换一张试试", Toast.LENGTH_SHORT).show()
            } else {
                actions.onAppearanceChange(appearance.copy(backgroundImagePath = path))
            }
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 0.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 外观页同样绕过了 Scaffold，标题必须自己让开状态栏。
        item { TitleBar(title = "外观", onBack = onBack, statusBarInset = true) }

        item {
            PresetSection(
                appearance = appearance,
                onPresetSelected = { presetId ->
                    actions.onAppearanceChange(
                        appearance.copy(presetId = presetId, accentColor = null)
                    )
                }
            )
        }

        item {
            CustomColorSection(
                appearance = appearance,
                onChange = actions.onAppearanceChange
            )
        }

        item {
            GlassSection(appearance = appearance, onChange = actions.onAppearanceChange)
        }

        item {
            BackgroundSection(
                appearance = appearance,
                importing = importing,
                onPick = {
                    // ImageOnly：明确只要图片，避免相册把视频也列出来。
                    pickImage.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onChange = actions.onAppearanceChange
            )
        }

        item {
            DarkModeSection(appearance = appearance, onChange = actions.onAppearanceChange)
        }

        item {
            // 两个回调一起打：onReset 负责清理已复制的图片文件这类副作用，
            // onAppearanceChange 保证即使接线方没实现 onReset，界面也确实回到默认值。
            OutlinedButton(
                onClick = {
                    actions.onReset()
                    actions.onAppearanceChange(AppearanceSettings())
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("恢复默认外观")
            }
        }
    }
}

/* ------------------------------------------------------------------ */
/* 主题预设                                                             */
/* ------------------------------------------------------------------ */

@Composable
private fun PresetSection(
    appearance: AppearanceSettings,
    onPresetSelected: (String) -> Unit
) {
    SectionCard(title = "主题预设") {
        val presets = AppearancePresets.ALL
        // 六块色板排两行三列：一行六个会把色块压到 40dp 以下，指头点不准。
        presets.chunked(3).forEach { rowPresets ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                rowPresets.forEach { preset ->
                    // 有自定义色时，预设不算选中——不然两块同时亮着会让人困惑。
                    val selected = appearance.accentColor == null &&
                        appearance.presetId == preset.id
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onPresetSelected(preset.id) }
                            .padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(Color(preset.accent))
                                .border(
                                    width = if (selected) 3.dp else 1.dp,
                                    // 选中用主题色描边，未选中用中性细边，靠粗细也能区分
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                                    },
                                    shape = CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (selected) {
                                // 项目没有图标库，用字符当勾。
                                Text(
                                    text = "✓",
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = preset.name,
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center,
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
                // 最后一行不满三个时补空占位，否则色块会被拉宽成不一样大。
                repeat(3 - rowPresets.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/* ------------------------------------------------------------------ */
/* 自定义主色                                                           */
/* ------------------------------------------------------------------ */

@Composable
private fun CustomColorSection(
    appearance: AppearanceSettings,
    onChange: (AppearanceSettings) -> Unit
) {
    SectionCard(title = "自定义主色") {
        val current = Color(appearance.effectiveAccent)
        val currentHsl = current.toHsl()

        // 滑块状态单独存一份，而不是每次都从主色反算：
        // HSL → RGB → HSL 往返有精度损失，直接反算会让手指按住时色相慢慢漂。
        var hue by remember { mutableFloatStateOf(currentHsl[0]) }
        var saturation by remember { mutableFloatStateOf(currentHsl[1] * 100f) }

        // 只有「换了预设」才把滑块拉回预设的颜色；用户拖滑块期间 presetId 不变，
        // 所以不会出现拖到一半被重置的情况。
        LaunchedEffect(appearance.presetId) {
            val hsl = Color(AppearancePresets.accentOf(appearance.presetId)).toHsl()
            hue = hsl[0]
            saturation = hsl[1] * 100f
        }

        // 亮度不交给用户调：两滑块已经够用，再放一个亮度很容易调出看不清的字。
        // 这里把亮度收敛在中间区间，保证无论色相怎么选，生成的强调色都还能压字。
        val lightness = currentHsl[2].coerceIn(0.36f, 0.60f)
        val preview = hslColor(hue, saturation / 100f, lightness)

        fun emit(newHue: Float, newSat: Float) {
            val color = hslColor(newHue, newSat / 100f, lightness)
            // 与预设色完全相同就不写 accentColor，这样预设那块还能保持选中态。
            val sameAsPreset = (color.toArgb().toLong() and 0xFFFFFFFFL) ==
                AppearancePresets.accentOf(appearance.presetId)
            onChange(
                appearance.copy(
                    accentColor = if (sameAsPreset) {
                        null
                    } else {
                        color.toArgb().toLong() and 0xFFFFFFFFL
                    }
                )
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "预览",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(12.dp))
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(preview)
                    .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.4f), CircleShape)
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = if (appearance.accentColor == null) "跟随预设" else "已自定义",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(Modifier.height(12.dp))

        SliderLabel(label = "色相", value = "第 " + hue.toInt().toString() + " 度")
        // 色带本身当滑块轨道看，用户能直接对上是哪一段颜色。
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            hslColor(0f, saturation / 100f, lightness),
                            hslColor(60f, saturation / 100f, lightness),
                            hslColor(120f, saturation / 100f, lightness),
                            hslColor(180f, saturation / 100f, lightness),
                            hslColor(240f, saturation / 100f, lightness),
                            hslColor(300f, saturation / 100f, lightness),
                            hslColor(360f, saturation / 100f, lightness)
                        )
                    )
                )
        )
        Slider(
            value = hue,
            onValueChange = {
                hue = it
                emit(it, saturation)
            },
            valueRange = 0f..360f
        )

        SliderLabel(label = "饱和度", value = percentText(saturation))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            hslColor(hue, 0f, lightness),
                            hslColor(hue, 1f, lightness)
                        )
                    )
                )
        )
        Slider(
            value = saturation,
            onValueChange = {
                saturation = it
                emit(hue, it)
            },
            valueRange = 0f..100f
        )
    }
}

/** 滑块上方「标签 —— 数值」的一行。数值靠右，扫视时不用来回找。 */
@Composable
private fun SliderLabel(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium
        )
    }
}

/* ------------------------------------------------------------------ */
/* 液态玻璃                                                             */
/* ------------------------------------------------------------------ */

@Composable
private fun GlassSection(
    appearance: AppearanceSettings,
    onChange: (AppearanceSettings) -> Unit
) {
    SectionCard(title = "液态玻璃") {
        SwitchRow(
            title = "液态玻璃卡片",
            subtitle = "关闭后回到纯实色卡片",
            checked = appearance.glassEnabled,
            onCheckedChange = { onChange(appearance.copy(glassEnabled = it)) }
        )
        HorizontalDivider(
            modifier = Modifier.padding(vertical = 4.dp),
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
        )
        SliderLabel(
            label = "玻璃不透明度",
            value = percentText(appearance.glassOpacity.toFloat())
        )
        Slider(
            value = appearance.glassOpacity.coerceIn(0, 100).toFloat(),
            onValueChange = {
                // 滑块给的是浮点，存的是整数百分比；四舍五入避免拖动时数值反复跳。
                onChange(appearance.copy(glassOpacity = it.toInt().coerceIn(0, 100)))
            },
            valueRange = 0f..100f,
            // 关掉玻璃时这一项没有意义，禁用比隐藏好——用户能看到它存在。
            enabled = appearance.glassEnabled
        )
        Text(
            text = "数值越低，背景图透出来越多；0% 全部透明，100% 完全不透。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/* ------------------------------------------------------------------ */
/* 背景图                                                               */
/* ------------------------------------------------------------------ */

@Composable
private fun BackgroundSection(
    appearance: AppearanceSettings,
    importing: Boolean,
    onPick: () -> Unit,
    onChange: (AppearanceSettings) -> Unit
) {
    val path = appearance.backgroundImagePath
    SectionCard(title = "背景图") {
        val thumbnail = rememberSampledBitmap(path, 480, 480)
        if (thumbnail != null) {
            Image(
                bitmap = thumbnail,
                contentDescription = "当前背景图",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .clip(RoundedCornerShape(12.dp))
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = fileNameOf(path),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            // 没有图（或文件已失效）时给一块占位，而不是让这一栏空着显得像坏了。
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(96.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "还没有背景图",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onPick, enabled = !importing) {
                Text(if (importing) "处理中…" else "选择图片")
            }
            if (path != null) {
                OutlinedButton(
                    onClick = { onChange(appearance.copy(backgroundImagePath = null)) }
                ) {
                    Text("移除图片")
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        SliderLabel(label = "背景不透明度", value = percentText(appearance.backgroundOpacity.toFloat()))
        Slider(
            value = appearance.backgroundOpacity.coerceIn(0, 100).toFloat(),
            onValueChange = {
                onChange(appearance.copy(backgroundOpacity = it.toInt().coerceIn(0, 100)))
            },
            valueRange = 0f..100f,
            enabled = path != null
        )
    }
}

/* ------------------------------------------------------------------ */
/* 暗色模式                                                             */
/* ------------------------------------------------------------------ */

@Composable
private fun DarkModeSection(
    appearance: AppearanceSettings,
    onChange: (AppearanceSettings) -> Unit
) {
    SectionCard(title = "明暗模式") {
        val options = listOf(
            AppearanceSettings.DARK_MODE_SYSTEM to "跟随系统",
            AppearanceSettings.DARK_MODE_LIGHT to "浅色",
            AppearanceSettings.DARK_MODE_DARK to "深色"
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (mode, label) ->
                val selected = appearance.darkMode == mode
                // 三个纯文字按钮：项目没有图标库，也不值得为这个画 Canvas。
                if (selected) {
                    Button(
                        onClick = { onChange(appearance.copy(darkMode = mode)) },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp)
                    ) {
                        Text(label, style = MaterialTheme.typography.bodyMedium)
                    }
                } else {
                    OutlinedButton(
                        onClick = { onChange(appearance.copy(darkMode = mode)) },
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp)
                    ) {
                        Text(label, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

/* ------------------------------------------------------------------ */
/* 工具                                                                 */
/* ------------------------------------------------------------------ */

/**
 * 百分比文字，手写拼接。
 *
 * 故意不用 String.format("%d%%")：那样会跟随系统 Locale，
 * 在阿拉伯语等区域数字会变成非拉丁形式，和界面其他数字对不上。
 */
private fun percentText(value: Float): String {
    val v = value.toInt().coerceIn(0, 100)
    return v.toString() + "%"
}

/** 只显示文件名。完整路径对用户没有意义，而且会撑爆一行。 */
private fun fileNameOf(path: String?): String =
    if (path.isNullOrBlank()) "" else File(path).name

/** 复制到私有目录时允许的最长边。再大对 2K 屏也是浪费内存和磁盘。 */
private const val MAX_BACKGROUND_EDGE = 2160

/**
 * 把用户选中的图片复制进 `filesDir/appearance/`，返回绝对路径。
 *
 * 为什么必须复制：PickVisualMedia 返回的 content:// URI 是「授权给本次读取」的，
 * 系统可能在进程重启后收回，直接把这个 URI 存进设置里，用户下次开 App
 * 背景图就消失了。复制成自己目录下的文件，路径就永远有效。
 *
 * 两条路径：
 * - 静态图（PNG/JPEG/WebP）：限尺寸后重压成 JPEG。一张 8MB 的原图既拖慢解码也占空间，
 *   而它最终只是铺在屏幕底层，留 [MAX_BACKGROUND_EDGE] 长边完全够。
 * - GIF：**原样复制字节，绝不重编码**。重编码会把动图压成一张静态 JPEG，
 *   用户选了动图却得到一个不会动的东西——这是最容易踩且最难自查的坑。
 *   动图的尺寸/内存控制交给解码侧（AppBackground 的 setTargetSize），
 *   因为动图必须在解码时按目标尺寸限制，复制阶段改尺寸反而会破坏帧数据。
 *
 * 失败返回 null，由调用方提示用户；这里不抛异常，不影响其他功能。
 */
private suspend fun copyBackgroundToPrivateStorage(context: Context, uri: Uri): String? =
    withContext(Dispatchers.IO) {
        var bitmap: Bitmap? = null
        try {
            val dir = File(context.filesDir, "appearance")
            if (!dir.exists() && !dir.mkdirs()) return@withContext null

            // 先读文件头判断是不是 GIF：只需要 6 个字节，代价可以忽略。
            val isGif = context.contentResolver.openInputStream(uri)?.use { input ->
                val header = ByteArray(6)
                val read = input.read(header)
                read == 6 && isGifHeader(header)
            } ?: false

            if (isGif) {
                // 先写临时文件再改名：中途被杀也不会留下半个残文件（动图尤其明显）。
                val gifTarget = File(dir, "background.gif")
                val gifTemp = File(dir, "background.gif.tmp")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    gifTemp.outputStream().use { out -> input.copyTo(out) }
                } ?: return@withContext null
                if (gifTarget.exists() && !gifTarget.delete()) return@withContext null
                if (!gifTemp.renameTo(gifTarget)) {
                    gifTemp.delete()
                    return@withContext null
                }
                // 顺手删掉旧的静态图，避免用户「换了动图但文件名还是 background.jpg」时困惑。
                File(dir, "background.jpg").delete()
                return@withContext gifTarget.absolutePath
            }

            // 第一趟只读尺寸。content:// 的流不能读第二次，所以每次都重新 open。
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            val srcWidth = bounds.outWidth
            val srcHeight = bounds.outHeight
            if (srcWidth <= 0 || srcHeight <= 0) return@withContext null

            var sample = 1
            while (srcWidth / (sample * 2) >= MAX_BACKGROUND_EDGE ||
                srcHeight / (sample * 2) >= MAX_BACKGROUND_EDGE
            ) {
                sample *= 2
            }

            bitmap = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(
                    it,
                    null,
                    BitmapFactory.Options().apply { inSampleSize = sample }
                )
            } ?: return@withContext null

            val decoded = bitmap
            val longest = maxOf(decoded.width, decoded.height)
            if (longest > MAX_BACKGROUND_EDGE) {
                // 采样率只能取 2 的幂，可能还差一点点，再用精确缩放兜一刀。
                val scale = MAX_BACKGROUND_EDGE.toFloat() / longest
                val scaled = Bitmap.createScaledBitmap(
                    decoded,
                    (decoded.width * scale).toInt().coerceAtLeast(1),
                    (decoded.height * scale).toInt().coerceAtLeast(1),
                    true
                )
                if (scaled !== decoded) {
                    decoded.recycle()
                    bitmap = scaled
                }
            }

            // 先写临时文件再改名：中途被杀也不会留下半张残图，
            // 用户看到的要么是旧背景，要么是新背景。
            val target = File(dir, "background.jpg")
            val temp = File(dir, "background.jpg.tmp")
            val ready = bitmap ?: return@withContext null
            temp.outputStream().use { out ->
                ready.compress(Bitmap.CompressFormat.JPEG, 90, out)
            }
            if (target.exists() && !target.delete()) return@withContext null
            if (!temp.renameTo(target)) {
                temp.delete()
                return@withContext null
            }
            target.absolutePath
        } catch (e: OutOfMemoryError) {
            null
        } catch (e: Exception) {
            null
        } finally {
            bitmap?.recycle()
        }
    }

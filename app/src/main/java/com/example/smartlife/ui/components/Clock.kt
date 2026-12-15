package com.example.smartlife.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import java.time.LocalDateTime
import kotlinx.coroutines.delay

/**
 * 只在整分钟边界刷新的时钟。
 *
 * 界面上「还有 X 分钟」这类倒计时不能用 LocalDateTime.now() 直接写在重组里，
 * 否则任何一次重组（滚动、点击）都会读到新时间但不保证刷新；
 * 这里用 produceState 每分钟醒一次，让 Compose 只在时间真正前进时才重组。
 */
@Composable
fun rememberNow(): LocalDateTime {
    val state = produceState(initialValue = LocalDateTime.now()) {
        while (true) {
            val now = LocalDateTime.now()
            value = now
            // 睡到下一分钟边界；至少 1 秒，避免极端情况下空转。
            val millisToNextMinute = 60_000L - (now.second * 1_000L + now.nano / 1_000_000L)
            delay(millisToNextMinute.coerceAtLeast(1_000L))
        }
    }
    return state.value
}

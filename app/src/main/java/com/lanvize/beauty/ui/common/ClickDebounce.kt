package com.lanvize.beauty.ui.common

import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role

/** Default click debounce interval (ms): repeated taps within this window are ignored to prevent double execution. */
const val DEFAULT_CLICK_DEBOUNCE_MS = 500L

/**
 * Wraps any [onClick] in a debounced callback: each call site tracks its own last trigger time,
 * and clicks within [debounceMs] of the previous one are dropped. Uses [SystemClock.elapsedRealtime] (monotonic clock).
 *
 * For cases where you cannot swap the Modifier directly (e.g. Material `Button`/`TextButton` onClick params).
 */
@Composable
fun rememberDebouncedClick(
    debounceMs: Long = DEFAULT_CLICK_DEBOUNCE_MS,
    onClick: () -> Unit,
): () -> Unit {
    val lastClickTime = remember { mutableLongStateOf(0L) }
    val latestOnClick by rememberUpdatedState(onClick)
    return remember(debounceMs) {
        {
            val now = SystemClock.elapsedRealtime()
            if (now - lastClickTime.longValue >= debounceMs) {
                lastClickTime.longValue = now
                latestOnClick()
            }
        }
    }
}

/**
 * Debounced [clickable]: same behavior as `Modifier.clickable`, but clicks go through [rememberDebouncedClick].
 */
@Composable
fun Modifier.debouncedClickable(
    debounceMs: Long = DEFAULT_CLICK_DEBOUNCE_MS,
    enabled: Boolean = true,
    onClickLabel: String? = null,
    role: Role? = null,
    onClick: () -> Unit,
): Modifier {
    val debounced = rememberDebouncedClick(debounceMs, onClick)
    return clickable(
        enabled = enabled,
        onClickLabel = onClickLabel,
        role = role,
        onClick = debounced,
    )
}

/**
 * No-ripple debounced click: removes the default ripple and keeps only the (debounced) click callback.
 */
@Composable
fun Modifier.noRippleDebouncedClickable(
    debounceMs: Long = DEFAULT_CLICK_DEBOUNCE_MS,
    enabled: Boolean = true,
    onClick: () -> Unit,
): Modifier {
    val interactionSource = remember { MutableInteractionSource() }
    val debounced = rememberDebouncedClick(debounceMs, onClick)
    return clickable(
        interactionSource = interactionSource,
        indication = null,
        enabled = enabled,
        onClick = debounced,
    )
}

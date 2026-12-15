package com.lanvize.beauty.ui.common

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lanvize.beauty.AppLanguage
import com.lanvize.beauty.R

/**
 * Top-right language pill with a dropdown list (Simplified Chinese / English).
 *
 * A selection is persisted as the manual override and wins over the system locale;
 * with no manual selection the app keeps following the system language.
 */
@Composable
fun LanguageSwitcher(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val activity = context.findActivity()
    var expanded by remember { mutableStateOf(false) }
    var manualTag by remember { mutableStateOf(AppLanguage.manualTag(context)) }
    val effective = manualTag?.let { if (it.startsWith("zh")) AppLanguage.ZH else AppLanguage.EN }
        ?: AppLanguage.effectiveLanguage(context)
    val switchCd = stringResource(R.string.language_switch_cd)

    Box(modifier = modifier) {
        Surface(
            onClick = { expanded = true },
            shape = CircleShape,
            color = Color.White.copy(alpha = 0.88f),
            shadowElevation = 2.dp,
            modifier = Modifier.semantics { contentDescription = switchCd },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Language,
                    contentDescription = null,
                    tint = Color(0xFF17171C),
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(
                        if (effective == AppLanguage.ZH) R.string.language_short_zh
                        else R.string.language_short_en
                    ),
                    color = Color(0xFF17171C),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            LanguageOption(
                label = stringResource(R.string.language_zh),
                selected = effective == AppLanguage.ZH,
                onClick = {
                    expanded = false
                    selectLanguage(activity, context, AppLanguage.ZH) { manualTag = it }
                },
            )
            LanguageOption(
                label = stringResource(R.string.language_en),
                selected = effective == AppLanguage.EN,
                onClick = {
                    expanded = false
                    selectLanguage(activity, context, AppLanguage.EN) { manualTag = it }
                },
            )
        }
    }
}

@Composable
private fun LanguageOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = {
            Text(
                text = label,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            )
        },
        trailingIcon = if (selected) {
            {
                Icon(
                    imageVector = Icons.Outlined.Check,
                    contentDescription = null,
                    tint = Color(0xFF7C5CFC),
                )
            }
        } else {
            null
        },
        onClick = onClick,
    )
}

/** Persist the manual selection; recreate the activity only when the rendered language actually changes. */
private fun selectLanguage(
    activity: Activity?,
    context: Context,
    tag: String,
    onManualTagChanged: (String) -> Unit,
) {
    val previousEffective = AppLanguage.effectiveLanguage(context)
    AppLanguage.setManualTag(context.applicationContext, tag)
    onManualTagChanged(tag)
    val newEffective = if (tag.startsWith("zh")) AppLanguage.ZH else AppLanguage.EN
    if (activity != null && previousEffective != newEffective) {
        // Recreate only after the dropdown has finished its dismiss animation;
        // recreating synchronously keeps the menu window on screen.
        Handler(Looper.getMainLooper()).postDelayed({
            if (!activity.isFinishing && !activity.isDestroyed) activity.recreate()
        }, MENU_DISMISS_DELAY_MS)
    }
}

/** Matches DropdownMenu's exit animation plus a frame of slack. */
private const val MENU_DISMISS_DELAY_MS = 200L

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

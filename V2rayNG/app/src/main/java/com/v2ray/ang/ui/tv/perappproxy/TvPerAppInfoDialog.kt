package com.v2ray.ang.ui.tv.perappproxy

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.v2ray.ang.R
import com.v2ray.ang.ui.tv.compose.dpadFocusOutline
import com.v2ray.ang.ui.tv.compose.requestFocusWhenReady
import kotlinx.coroutines.launch

@Composable
internal fun TvPerAppInfoDialog(onDismiss: () -> Unit) {
    val close = remember { FocusRequester() }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val scrollStep = with(LocalDensity.current) { 56.dp.toPx() }
    LaunchedEffect(close) { requestFocusWhenReady(close) }
    AlertDialog(
        onDismissRequest = onDismiss,
        text = {
            Text(
                stringResource(R.string.summary_pref_per_app_proxy),
                modifier = Modifier.fillMaxWidth().verticalScroll(scroll),
                style = MaterialTheme.typography.bodyLarge
            )
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.dpadFocusOutline(close, cornerRadius = 24.dp)) {
                Text(stringResource(R.string.action_close))
            }
        },
        modifier = Modifier.padding(horizontal = 48.dp, vertical = 24.dp).widthIn(max = 720.dp).fillMaxWidth()
            .onPreviewKeyEvent { event ->
                val direction = tvPerAppInfoScrollDirection(event.key, scroll.maxValue)
                if (direction != 0) {
                    if (event.type == KeyEventType.KeyDown && scroll.viewportSize > 0) {
                        val distance = minOf(scrollStep, scroll.viewportSize.toFloat()) * direction
                        scope.launch { scroll.scrollBy(distance) }
                    }
                } else if (event.type == KeyEventType.KeyUp) {
                    // Consume the release before restoring focus so it can't activate the opener.
                    onDismiss()
                }
                true
            },
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false)
    )
}

internal fun tvPerAppInfoScrollDirection(key: Key, maxScroll: Int): Int {
    // Before its first layout, ScrollState uses Int.MAX_VALUE for an unknown maximum.
    if (maxScroll == 0) return 0
    return when (key) {
        Key.DirectionUp -> -1
        Key.DirectionDown -> 1
        else -> 0
    }
}

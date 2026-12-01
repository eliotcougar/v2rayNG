package com.v2ray.ang.ui.tv.about

import android.content.Intent
import android.webkit.WebView
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.v2ray.ang.R
import com.v2ray.ang.ui.mobile.base.BaseComponentActivity
import com.v2ray.ang.ui.tv.compose.TvDialogButton
import com.v2ray.ang.ui.tv.compose.TvIconButton
import com.v2ray.ang.ui.tv.compose.dpadClickable
import com.v2ray.ang.ui.tv.compose.dpadFocusOutline
import com.v2ray.ang.ui.tv.compose.dpadLogicalHorizontalNavigation
import com.v2ray.ang.ui.tv.compose.dpadVerticalFocusNavigation
import com.v2ray.ang.ui.tv.compose.requestFocusWhenReady
import com.v2ray.ang.vm.AboutViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class TvAboutActivity : BaseComponentActivity() {
    private val viewModel: AboutViewModel by viewModels()

    @Composable
    override fun ScreenContent() {
        TvAboutScreen(viewModel, ::finish) { startActivity(Intent(this, TvTranslatorsActivity::class.java)) }
    }
}

private enum class AboutAction(val title: Int, val icon: Int) {
    Source(R.string.title_source_code, R.drawable.ic_source_code_24dp),
    Licenses(R.string.title_oss_license, R.drawable.license_24px),
    Translators(R.string.title_translators, R.drawable.ic_translate_24dp),
    Feedback(R.string.title_pref_feedback, R.drawable.ic_feedback_24dp),
    Telegram(R.string.title_tg_channel, R.drawable.ic_telegram_24dp),
    Privacy(R.string.title_privacy_policy, R.drawable.ic_privacy_24dp)
}

@Composable
private fun TvAboutScreen(viewModel: AboutViewModel, onBack: () -> Unit, onTranslators: () -> Unit) {
    val context = LocalContext.current
    val version by produceState("", viewModel) { value = withContext(Dispatchers.IO) { viewModel.versionText } }
    val back = remember { FocusRequester() }
    val rows = remember { AboutAction.entries.map { FocusRequester() } }
    var returnTo by remember { mutableStateOf(back) }
    var showLicenses by remember { mutableStateOf(false) }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(windowFocused, showLicenses) {
        if (windowFocused && !showLicenses) requestFocusWhenReady(returnTo, back)
    }

    TvInformationPage(stringResource(R.string.title_about), back, onBack, onDown = { rows.first().requestFocus() }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 48.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AboutAction.entries.forEachIndexed { index, action ->
                val target = rows[index]
                Row(Modifier.fillMaxWidth()
                    .dpadLogicalHorizontalNavigation(onMovePrevious = { back.requestFocus() }, onMoveNext = {})
                    .dpadVerticalFocusNavigation(onMoveUp = { (rows.getOrNull(index - 1) ?: back).requestFocus() },
                        onMoveDown = { rows.getOrNull(index + 1)?.requestFocus() ?: true })
                    .dpadFocusOutline(target).dpadClickable {
                        returnTo = target
                        when (action) {
                            AboutAction.Source -> viewModel.openSourceCodeUrl(context)
                            AboutAction.Licenses -> showLicenses = true
                            AboutAction.Translators -> onTranslators()
                            AboutAction.Feedback -> viewModel.openIssuesUrl(context)
                            AboutAction.Telegram -> viewModel.openTelegramChannelUrl(context)
                            AboutAction.Privacy -> viewModel.openPrivacyPolicyUrl(context)
                        }
                    }.padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(painterResource(action.icon), contentDescription = null)
                    Text(stringResource(action.title), style = MaterialTheme.typography.bodyLarge)
                }
            }
            Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(version, style = MaterialTheme.typography.bodySmall)
                Text(viewModel.appIdText, style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    if (showLicenses) TvLicenseDialog { showLicenses = false }
}

@Composable
private fun TvLicenseDialog(onDismiss: () -> Unit) {
    val close = remember { FocusRequester() }
    var webView by remember { mutableStateOf<WebView?>(null) }
    LaunchedEffect(close) { requestFocusWhenReady(close) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.title_oss_license)) },
        text = {
            AndroidView(
                factory = { context ->
                    WebView(context).apply {
                        isFocusable = true
                        loadUrl("file:///android_asset/open_source_licenses.html")
                        webView = this
                    }
                },
                modifier = Modifier.fillMaxWidth().height(300.dp),
                onRelease = WebView::destroy
            )
        },
        confirmButton = {
            TvDialogButton(stringResource(R.string.action_ok), onDismiss,
                Modifier.dpadVerticalFocusNavigation(onMoveUp = { webView?.requestFocus() ?: false }, onMoveDown = { true }),
                focusRequester = close)
        },
        containerColor = MaterialTheme.colorScheme.surface
    )
}

@Composable
internal fun TvInformationPage(
    title: String, back: FocusRequester, onBack: () -> Unit, onDown: () -> Boolean,
    content: @Composable (PaddingValues) -> Unit
) {
    Scaffold(topBar = {
        Row(Modifier.fillMaxWidth().padding(horizontal = 48.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            TvIconButton(painterResource(R.drawable.ic_tv_arrow_back_24dp), stringResource(R.string.action_back), onBack,
                Modifier.dpadVerticalFocusNavigation(onMoveUp = { true }, onMoveDown = onDown), back,
                contentDescription = stringResource(R.string.acc_back))
            Text(title, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.titleLarge)
        }
    }, content = content)
}

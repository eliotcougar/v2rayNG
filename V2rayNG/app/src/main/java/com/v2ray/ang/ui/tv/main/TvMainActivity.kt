package com.v2ray.ang.ui.tv.main

import android.content.Intent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import com.v2ray.ang.core.LauncherManager
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.ui.mobile.main.MainActivity
import com.v2ray.ang.ui.mobile.main.MainAction
import com.v2ray.ang.ui.mobile.main.MainActivity
import com.v2ray.ang.ui.mobile.main.component.MainDestination
import com.v2ray.ang.ui.tv.assets.TvUserAssetActivity
import com.v2ray.ang.ui.tv.perappproxy.TvPerAppProxyActivity
import com.v2ray.ang.ui.tv.server.TvOutboundEditorActivity
import com.v2ray.ang.ui.tv.server.TvGroupEditorActivity
import com.v2ray.ang.ui.mobile.server.ProfileEditorResult
import com.v2ray.ang.ui.tv.server.TvCustomEditorActivity
import com.v2ray.ang.ui.tv.scanner.TvQrScanContract
import com.v2ray.ang.ui.tv.settings.TvSettingsActivity
import com.v2ray.ang.ui.tv.subscription.TvSubSettingActivity
import com.v2ray.ang.ui.tv.backup.TvBackupActivity
import com.v2ray.ang.ui.tv.logcat.TvLogcatActivity
import com.v2ray.ang.ui.tv.updates.TvCheckUpdateActivity
import com.v2ray.ang.ui.tv.about.TvAboutActivity
import com.v2ray.ang.vm.MainViewModel
import com.v2ray.ang.ui.tv.routing.TvRoutingSettingActivity
import kotlin.math.roundToInt

/** Owns only the TV presentation; activity results and actions are shared with the phone. */
class TvMainActivity : MainActivity() {
    private val profileEditor = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val data = result.data ?: return@registerForActivityResult
        val action = data.getStringExtra(ProfileEditorResult.EXTRA_ACTION)
        if (action != ProfileEditorResult.ACTION_SAVED && action != ProfileEditorResult.ACTION_DELETED) return@registerForActivityResult
        val selectedProfileSaved = action == ProfileEditorResult.ACTION_SAVED &&
                data.getStringExtra(ProfileEditorResult.EXTRA_GUID) == mainViewModel.uiState.value.selectedGuid
        mainViewModel.onAction(MainAction.RefreshGroups)
        if (selectedProfileSaved || data.getBooleanExtra(ProfileEditorResult.EXTRA_RESTART_SERVICE, false)) {
            LauncherManager.restartService(this)
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private val qrScanner = registerForActivityResult(TvQrScanContract()) { text ->
        if (text != null) mainViewModel.onAction(MainAction.ImportBatchConfig(text))
    }

    override fun MainContent(mainViewModel: MainViewModel, onAction: (MainAction) -> Unit, onNavigate: (MainDestination) -> Unit) {
        val platform = LocalBringIntoViewSpec.current
        val scrollSpec = remember(platform) { PixelAlignedBringIntoViewSpec(platform) }
        CompositionLocalProvider(LocalBringIntoViewSpec provides scrollSpec) {
            TvMainScreen(mainViewModel, { action ->
                when {
                    action == MainAction.ImportQRcode -> qrScanner.launch(Unit)
                    !openProfileEditor(action) -> onAction(action)
                }
            }) { destination ->
                when (destination) {
                    MainDestination.Routing -> startActivity(Intent(this, TvRoutingSettingActivity::class.java))
                    MainDestination.Settings -> startActivity(Intent(this, TvSettingsActivity::class.java))
                    MainDestination.Subscriptions -> startActivity(Intent(this, TvSubSettingActivity::class.java))
                    MainDestination.UserAssets -> startActivity(Intent(this, TvUserAssetActivity::class.java))
                    MainDestination.PerAppProxy -> startActivity(Intent(this, TvPerAppProxyActivity::class.java))
                    MainDestination.BackupRestore -> startActivity(Intent(this, TvBackupActivity::class.java))
                    MainDestination.Logcat -> startActivity(Intent(this, TvLogcatActivity::class.java))
                    MainDestination.CheckUpdate -> startActivity(Intent(this, TvCheckUpdateActivity::class.java))
                    MainDestination.About -> startActivity(Intent(this, TvAboutActivity::class.java))
                    else -> onNavigate(destination)
                }
            }
        }
    }

    private fun openProfileEditor(action: MainAction): Boolean {
        val type = when (action) {
            is MainAction.ImportManually -> EConfigType.fromInt(action.type)
            is MainAction.EditServer -> action.profile.configType
            else -> return false
        } ?: return false
        val screen = when {
            type == EConfigType.POLICYGROUP || type == EConfigType.PROXYCHAIN -> TvGroupEditorActivity::class.java
            action is MainAction.EditServer && (type == EConfigType.CUSTOM || type == EConfigType.CUSTOM_OUTBOUND) -> TvCustomEditorActivity::class.java
            TvOutboundEditorActivity.supports(type) -> TvOutboundEditorActivity::class.java
            else -> return false
        }
        val state = mainViewModel.uiState.value
        profileEditor.launch(Intent(this, screen).apply {
            putExtra("createConfigType", type.value)
            putExtra("subscriptionId", state.selectedGroupId)
            putExtra("guid", (action as? MainAction.EditServer)?.guid)
            putExtra("isRunning", state.isRunning)
        })
        return true
    }
}

internal fun pixelAlignedScrollDistance(distance: Float): Float = distance.roundToInt().toFloat()

/**
 * Isolates [ExperimentalFoundationApi] while retaining the platform focus policy and rounding its
 * movement to lazy-list pixels, preventing one-pixel oscillation on Android TV. Reevaluate when
 * BringIntoViewSpec becomes stable; remove this adapter when the stable platform policy returns
 * pixel-aligned distances on the supported Compose and TV versions.
 */
@OptIn(ExperimentalFoundationApi::class)
private class PixelAlignedBringIntoViewSpec(
    private val delegate: BringIntoViewSpec
) : BringIntoViewSpec {
    override fun calculateScrollDistance(
        offset: Float,
        size: Float,
        containerSize: Float
    ): Float = pixelAlignedScrollDistance(
        delegate.calculateScrollDistance(offset = offset, size = size, containerSize = containerSize)
    )
}

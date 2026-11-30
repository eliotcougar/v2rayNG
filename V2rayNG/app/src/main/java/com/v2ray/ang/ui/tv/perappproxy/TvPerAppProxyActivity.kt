package com.v2ray.ang.ui.tv.perappproxy

import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.v2ray.ang.R
import com.v2ray.ang.ui.mobile.base.BaseComponentActivity
import com.v2ray.ang.ui.tv.apppicker.TvAppMenuAction
import com.v2ray.ang.ui.tv.apppicker.TvAppSelectionHeader
import com.v2ray.ang.ui.tv.apppicker.TvAppSelectionScreen
import com.v2ray.ang.ui.tv.compose.TvIconButton
import com.v2ray.ang.ui.tv.compose.dpadFocusOutline
import com.v2ray.ang.ui.tv.compose.requestFocusWhenReady
import com.v2ray.ang.vm.PerAppProxyViewModel

class TvPerAppProxyActivity : BaseComponentActivity() {
    private val viewModel: PerAppProxyViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel.loadApps()
    }

    @Composable
    override fun ScreenContent() {
        val apps by viewModel.displayedApps.collectAsStateWithLifecycle()
        val loading by viewModel.isLoading.collectAsStateWithLifecycle()
        val selection by viewModel.blacklist.collectAsStateWithLifecycle()
        val enabled by viewModel.perAppProxyEnabled.collectAsStateWithLifecycle()
        val bypass by viewModel.bypassApps.collectAsStateWithLifecycle()
        val menu = remember {
            listOf(
                TvAppMenuAction(R.string.menu_item_select_all, viewModel::selectAll),
                TvAppMenuAction(R.string.menu_item_invert_selection, viewModel::invertSelection),
                TvAppMenuAction(R.string.menu_item_select_proxy_app, viewModel::selectProxyAppAuto),
                TvAppMenuAction(R.string.menu_item_import_proxy_app, viewModel::importProxyApp),
                TvAppMenuAction(R.string.menu_item_export_proxy_app, viewModel::exportProxyApp)
            )
        }
        val controls = remember { PerAppControl.entries.associate { it.name to FocusRequester() } }
        val info = controls.getValue(PerAppControl.Info.name)
        var showInfo by rememberSaveable { mutableStateOf(false) }
        var returnToInfo by remember { mutableStateOf(false) }

        TvAppSelectionScreen(
            title = stringResource(R.string.per_app_proxy_settings),
            apps = apps,
            loading = loading,
            selection = selection,
            onBack = ::finish,
            onFilter = viewModel::filterApps,
            onToggle = viewModel::toggle,
            menuActions = menu,
            header = TvAppSelectionHeader(controls) { navigation ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val enable = PerAppControl.Enable.name
                    val bypassMode = PerAppControl.Bypass.name
                    TvPerAppSwitch(
                        stringResource(R.string.per_app_proxy_settings_enable), enabled, viewModel::setPerAppProxyEnabled,
                        controls.getValue(enable), Modifier.weight(1f).then(navigation(enable))
                    )
                    TvPerAppSwitch(
                        stringResource(R.string.switch_bypass_apps_mode), bypass, viewModel::setBypassAppsEnabled,
                        controls.getValue(bypassMode), Modifier.weight(1f).then(navigation(bypassMode))
                    )
                    TvIconButton(
                        painterResource(R.drawable.ic_about_24dp), stringResource(R.string.action_info), { showInfo = true },
                        modifier = navigation(PerAppControl.Info.name), focusRequester = info,
                        contentDescription = stringResource(R.string.acc_per_app_proxy_information)
                    )
                }
                HorizontalDivider()
            },
            dialogOpen = showInfo
        )
        if (showInfo) {
            TvPerAppInfoDialog {
                showInfo = false
                returnToInfo = true
            }
        }
        LaunchedEffect(returnToInfo) {
            if (returnToInfo) {
                requestFocusWhenReady(info)
                returnToInfo = false
            }
        }
    }
}

private enum class PerAppControl { Enable, Bypass, Info }

@Composable
private fun TvPerAppSwitch(
    label: String, checked: Boolean, onChange: (Boolean) -> Unit, focus: FocusRequester, modifier: Modifier
) {
    Row(
        modifier.heightIn(min = 48.dp).dpadFocusOutline(focus, cornerRadius = 16.dp)
            .toggleable(checked, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked, onCheckedChange = null, modifier = Modifier.scale(0.65f).clearAndSetSemantics {})
    }
}

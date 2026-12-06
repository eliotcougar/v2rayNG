package com.v2ray.ang.ui.mobile

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text

import android.content.Intent
import androidx.activity.viewModels
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.ui.mobile.base.BaseComponentActivity
import com.v2ray.ang.ui.mobile.compose.AppTopBar
import com.v2ray.ang.ui.mobile.compose.DeleteConfirmDialog
import com.v2ray.ang.ui.mobile.compose.ItemDivider
import com.v2ray.ang.ui.mobile.compose.NavigationBarsBottomPadding
import com.v2ray.ang.ui.mobile.compose.QRCodeDialog
import com.v2ray.ang.ui.mobile.compose.ReorderableListItem
import com.v2ray.ang.ui.mobile.compose.SelectListDialog
import com.v2ray.ang.ui.mobile.compose.SubscriptionUpdateDialog
import com.v2ray.ang.ui.mobile.compose.reorderAccessibilityActions
import com.v2ray.ang.ui.mobile.compose.rememberAccessibilityActionFeedback
import com.v2ray.ang.ui.mobile.compose.verticalScrollbar
import com.v2ray.ang.vm.SubscriptionsViewModel
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

private enum class SubscriptionShareAction(@StringRes val labelRes: Int) {
    QRCode(R.string.share_subscription_qrcode),
    Clipboard(R.string.share_subscription_clipboard)
}

private data class SubscriptionDeleteTarget(val guid: String, val name: String)

class SubSettingActivity : BaseComponentActivity() {
    private val viewModel: SubscriptionsViewModel by viewModels()

    @Composable
    override fun ScreenContent() {
        val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
        SubSettingScreen(
            viewModel = viewModel,
            isLoading = isLoading,
            onBackClick = { finish() },
            onAddClick = { startActivity(Intent(this, SubEditActivity::class.java)) },
            onSubUpdate = { subId -> viewModel.updateSubscriptionsOnly(subId) },
            onEditSub = { subId ->
                startActivity(Intent(this, SubEditActivity::class.java).putExtra("subId", subId))
            },
            onRemoveSub = { subId -> removeSub(subId) },
            onShareQRCode = viewModel::shareQRCode,
            onShareClipboard = { url -> viewModel.shareClipboard(url) }
        )
    }

    override fun onResume() {
        super.onResume()
        viewModel.reload()
    }

    private fun removeSub(subId: String) {
        viewModel.remove(subId)
    }
}

@Composable
fun SubSettingScreen(
    viewModel: SubscriptionsViewModel,
    isLoading: Boolean,
    onBackClick: () -> Unit,
    onAddClick: () -> Unit,
    onSubUpdate: (String?) -> Unit,
    onEditSub: (String) -> Unit,
    onRemoveSub: (String) -> Unit,
    onShareQRCode: (String) -> Unit,
    onShareClipboard: (String) -> Unit
) {
    val subscriptions by viewModel.subsFlow.collectAsStateWithLifecycle()
    var showMenu by remember { mutableStateOf(false) }
    var showUpdateDialog by rememberSaveable { mutableStateOf(false) }
    var removeTarget by remember { mutableStateOf<SubscriptionDeleteTarget?>(null) }
    val confirmRemove = MmkvManager.decodeSettingsBool(AppConfig.PREF_CONFIRM_REMOVE, false)

    var shareUrl by remember { mutableStateOf<String?>(null) }
    val qrCodeBitmap by viewModel.qrCode.collectAsStateWithLifecycle()

    val lazyListState = rememberLazyListState()
    val resources = LocalResources.current
    val actionFeedback = rememberAccessibilityActionFeedback()
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(viewModel, lifecycleOwner, resources, actionFeedback) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.autoUpdateChanges.collect { enabled ->
                actionFeedback(resources.getString(
                    if (enabled) R.string.acc_subscription_auto_update_enabled
                    else R.string.acc_subscription_auto_update_disabled
                ))
            }
        }
    }
    val reorderableState = rememberReorderableLazyListState(lazyListState) { from, to ->
        viewModel.move(from.index, to.index)
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            AppTopBar(
                title = stringResource(R.string.title_sub_setting),
                onBackClick = onBackClick,
                isLoading = isLoading,
                actions = {
                    IconButton(onClick = onAddClick) {
                        Icon(painterResource(R.drawable.ic_add_24dp), contentDescription = stringResource(R.string.acc_add_subscription))
                    }
                    Box {
                        IconButton(onClick = { showMenu = true }) {
                            Icon(
                                painterResource(R.drawable.ic_more_vert_24dp),
                                contentDescription = stringResource(R.string.acc_more)
                            )
                        }
                        DropdownMenu(
                            expanded = showMenu,
                            onDismissRequest = { showMenu = false },
                            containerColor = MaterialTheme.colorScheme.surface
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.title_sub_update)) },
                                onClick = {
                                    showMenu = false
                                    onSubUpdate(null)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.title_sub_update_more)) },
                                onClick = {
                                    showMenu = false
                                    showUpdateDialog = true
                                }
                            )
                        }
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            state = lazyListState,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScrollbar(lazyListState),
            contentPadding = NavigationBarsBottomPadding()
        ) {
            itemsIndexed(
                items = subscriptions,
                key = { _, item -> item.guid }
            ) { index, subCache ->
                val subscriptionName = subscriptionAccessibilityName(
                    subCache.subscription.remarks, subCache.subscription.url, stringResource(R.string.acc_unnamed_subscription)
                )
                val requestDelete = {
                    if (confirmRemove) {
                        removeTarget = SubscriptionDeleteTarget(
                            guid = subCache.guid,
                            name = subscriptionName
                        )
                    } else {
                        onRemoveSub(subCache.guid)
                    }
                }
                val requestUpdate = {
                    onSubUpdate(subCache.guid)
                }
                val itemActions = buildList {
                    add(CustomAccessibilityAction(
                        label = stringResource(R.string.acc_edit_named, subscriptionName),
                        action = { onEditSub(subCache.guid); true },
                    ))
                    add(CustomAccessibilityAction(
                        label = stringResource(R.string.acc_delete_named, subscriptionName),
                        action = { requestDelete(); true },
                    ))
                    if (subCache.subscription.url.isNotEmpty()) {
                        add(CustomAccessibilityAction(
                            label = stringResource(
                                if (subCache.subscription.autoUpdate) R.string.acc_disable_subscription_auto_update
                                else R.string.acc_enable_subscription_auto_update
                            ),
                            action = {
                                viewModel.setAutoUpdate(subCache.guid, !subCache.subscription.autoUpdate)
                            },
                        ))
                        add(CustomAccessibilityAction(
                            label = stringResource(R.string.title_sub_update),
                            action = { requestUpdate(); true },
                        ))
                        add(CustomAccessibilityAction(
                            label = stringResource(SubscriptionShareAction.QRCode.labelRes),
                            action = {
                                onShareQRCode(subCache.subscription.url)
                                true
                            },
                        ))
                        add(CustomAccessibilityAction(
                            label = stringResource(SubscriptionShareAction.Clipboard.labelRes),
                            action = {
                                onShareClipboard(subCache.subscription.url)
                                true
                            },
                        ))
                    }
                }
                val accessibilityActions = itemActions + reorderAccessibilityActions(
                    currentIndex = index,
                    itemCount = subscriptions.size,
                    onFeedback = {},
                    onMove = { command ->
                        viewModel.move(subCache.guid, command) { actionFeedback(resources.getString(R.string.acc_moved)) }
                    },
                )
                ReorderableItem(reorderableState, key = subCache.guid) { isDragging ->
                    ReorderableListItem(
                        scope = this,
                        isDragging = isDragging
                    ) {
                        SubscriptionRow(
                            subscription = subCache.subscription,
                            subscriptionName = subscriptionName,
                            actions = accessibilityActions,
                            onUpdate = { checked ->
                                viewModel.setEnabled(subCache.guid, checked)
                            },
                            onRefresh = requestUpdate,
                            onShare = { shareUrl = subCache.subscription.url },
                            onEdit = { onEditSub(subCache.guid) },
                            onDelete = requestDelete,
                        )
                    }
                    ItemDivider()
                }
            }
        }
    }

    val url = shareUrl
    if (url != null) {
        SelectListDialog(
            options = SubscriptionShareAction.entries,
            optionText = { stringResource(it.labelRes) },
            onSelected = { action ->
                shareUrl = null
                when (action) {
                    SubscriptionShareAction.QRCode -> onShareQRCode(url)
                    SubscriptionShareAction.Clipboard -> onShareClipboard(url)
                }
            },
            onDismiss = { shareUrl = null }
        )
    }

    // QR Code Dialog
    if (qrCodeBitmap != null) {
        QRCodeDialog(
            bitmap = qrCodeBitmap,
            onDismiss = viewModel::dismissQRCode
        )
    }

    if (showUpdateDialog) {
        SubscriptionUpdateDialog(
            onLoadingStateChanged = { viewModel.setLoading(it) },
            onUpdated = { viewModel.reload() },
            onDismiss = { showUpdateDialog = false }
        )
    }

    removeTarget?.let { target ->
        DeleteConfirmDialog(
            message = stringResource(R.string.confirm_delete_subscription_group),
            itemName = target.name,
            onConfirm = {
                removeTarget = null
                onRemoveSub(target.guid)
            },
            onDismiss = { removeTarget = null }
        )
    }

}

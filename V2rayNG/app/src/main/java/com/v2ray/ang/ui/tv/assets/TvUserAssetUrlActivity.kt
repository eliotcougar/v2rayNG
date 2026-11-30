package com.v2ray.ang.ui.tv.assets

import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.v2ray.ang.ui.mobile.base.BaseComponentActivity
import com.v2ray.ang.util.Utils
import com.v2ray.ang.vm.UserAssetUrlViewModel
import kotlinx.coroutines.launch
import java.io.File

class TvUserAssetUrlActivity : BaseComponentActivity() {
    private val viewModel: UserAssetUrlViewModel by viewModels()
    private val assetId by lazy { intent.getStringExtra(EXTRA_ASSET_ID).orEmpty() }
    private val extDir by lazy { File(Utils.userAssetPath(this)) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel.loadInitialAsset(assetId, intent.getStringExtra(EXTRA_SCANNED_URL))
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.viewModelEvent.collect { event ->
                    when (event) {
                        UserAssetUrlViewModel.UserAssetUrlViewModelEvent.SaveSuccess,
                        UserAssetUrlViewModel.UserAssetUrlViewModelEvent.DeleteSuccess -> finish()
                    }
                }
            }
        }
    }

    @Composable
    override fun ScreenContent() {
        val initial by viewModel.initialAsset.collectAsStateWithLifecycle()
        val source = initial
        if (source == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            return
        }
        TvUserAssetUrlScreen(source, assetId.isNotEmpty(), ::finish,
            onSave = { remarks, url -> viewModel.saveAssetUrl(assetId, remarks, url, extDir) },
            onDelete = { viewModel.deleteAssetUrl(assetId) })
    }

    companion object {
        internal const val EXTRA_ASSET_ID = "assetId"
        internal const val EXTRA_SCANNED_URL = "ASSET_URL_QRCODE"
    }
}

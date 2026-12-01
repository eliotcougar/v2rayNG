package com.v2ray.ang.ui.tv.scanner

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraManager
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.v2ray.ang.R
import com.v2ray.ang.extension.toast
import com.v2ray.ang.ui.mobile.ScannerUiState
import com.v2ray.ang.ui.mobile.base.BaseComponentActivity
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.vm.ScannerViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val ScanResultExtra = "SCAN_RESULT"

/** Keeps all TV callers on the TV scanner without changing the phone or shortcut contract. */
internal class TvQrScanContract : ActivityResultContract<Unit, String?>() {
    override fun createIntent(context: Context, input: Unit): Intent = Intent(context, TvScannerActivity::class.java)

    override fun parseResult(resultCode: Int, intent: Intent?): String? =
        if (resultCode == Activity.RESULT_OK) intent?.getStringExtra(ScanResultExtra) else null
}

class TvScannerActivity : BaseComponentActivity() {
    private val viewModel: ScannerViewModel by viewModels()
    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.startScan() else toast(R.string.toast_permission_denied)
    }
    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            viewModel.stopScan()
            viewModel.decodeQrCodeFromUri(uri, contentResolver)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.viewModelEvent.collect { event ->
                    if (event is ScannerViewModel.ScannerViewModelEvent.ScanResult) finishWithResult(event.text)
                }
            }
        }
    }

    @Composable
    override fun ScreenContent() {
        // Don't restore focus to the image fallback while camera detection is still pending.
        val detectedCamera by produceState<Boolean?>(null) { value = withContext(Dispatchers.IO) { hasConnectedCamera() } }
        val hasCamera = detectedCamera ?: return
        val scanState by viewModel.scanState.collectAsStateWithLifecycle()
        TvScannerScreen(
            hasCamera = hasCamera,
            scanning = hasCamera && scanState == ScannerUiState.ACTIVE,
            onBack = ::finish,
            onStart = ::startCameraScan,
            onStop = viewModel::stopScan,
            onPickImage = ::selectImage,
            onResult = ::finishWithResult,
            onCameraFailed = {
                viewModel.stopScan()
                toast(R.string.toast_failure)
            }
        )
    }

    private fun hasConnectedCamera(): Boolean {
        return try {
            getSystemService(CameraManager::class.java)?.cameraIdList.orEmpty().isNotEmpty()
        } catch (e: CameraAccessException) {
            LogUtil.e(message = "TV QR scanner: failed to enumerate cameras", throwable = e)
            false
        }
    }

    private fun startCameraScan() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            viewModel.startScan()
        } else {
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }

    private fun selectImage() {
        viewModel.stopScan()
        try {
            pickImage.launch("image/*")
        } catch (e: ActivityNotFoundException) {
            LogUtil.e(message = "TV QR scanner: no image picker", throwable = e)
            toast(R.string.toast_require_file_manager)
        }
    }

    private fun finishWithResult(text: String) {
        if (isFinishing) return
        setResult(RESULT_OK, Intent().putExtra(ScanResultExtra, text))
        finish()
    }
}

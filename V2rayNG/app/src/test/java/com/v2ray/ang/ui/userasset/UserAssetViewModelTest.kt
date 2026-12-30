package com.v2ray.ang.ui.userasset

import android.app.Application
import com.tencent.mmkv.MMKV
import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.UrlContentRequest
import com.v2ray.ang.dto.entities.AssetUrlCache
import com.v2ray.ang.dto.entities.AssetUrlItem
import com.v2ray.ang.handler.CoreFetchResult
import com.v2ray.ang.util.HttpUtil.DownloadResult
import com.v2ray.ang.vm.UserAssetViewModel
import com.v2ray.ang.vm.resolveAssetDownload
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockStatic
import java.io.File
import java.nio.file.Files

class UserAssetViewModelTest {
    // The constructor reads the saved geo source even when no assets are loaded.
    private val viewModel = mockStatic(MMKV::class.java).use { mmkv ->
        val settings = mock(MMKV::class.java)
        mmkv.`when`<MMKV> { MMKV.mmkvWithID("SETTING", MMKV.MULTI_PROCESS_MODE) }.thenReturn(settings)
        UserAssetViewModel(mock(Application::class.java))
    }

    @Test
    fun builtInIdentitySurvivesReloadAndSourceChange() {
        val first = viewModel.buildAssetList(null, "first/source")
        val reloaded = viewModel.buildAssetList(emptyList(), "second/source")

        assertEquals(3, first.size)
        assertEquals(first.size, first.map { it.guid }.distinct().size)
        assertEquals(first.map { it.guid }, reloaded.map { it.guid })
        assertTrue(reloaded.all { it.assetUrl.locked == true })
        assertEquals(
            AppConfig.GEOIP_ONLY_CN_PRIVATE_URL,
            reloaded.single { it.assetUrl.remarks == AppConfig.GEOIP_ONLY_CN_PRIVATE_DAT }.assetUrl.url,
        )
    }

    @Test
    fun savedAssetKeepsItsIdentityAndReplacesMatchingBuiltIn() {
        val saved = AssetUrlCache("saved-guid", AssetUrlItem(AppConfig.GEOSITE_DAT, "https://example.invalid/geosite.dat"))
        val custom = AssetUrlCache("custom-guid", AssetUrlItem("custom.dat", "file"))
        val builtIns = viewModel.buildAssetList(emptyList(), "source")
        val rows = viewModel.buildAssetList(listOf(saved, custom), "source")

        assertEquals(4, rows.size)
        assertEquals(saved, rows.single { it.assetUrl.remarks == saved.assetUrl.remarks })
        assertEquals(custom, rows.single { it.guid == custom.guid })
        assertEquals(
            builtIns.filter { it.assetUrl.remarks != AppConfig.GEOSITE_DAT }.map { it.guid },
            rows.filter { it.assetUrl.locked == true }.map { it.guid },
        )
    }

    @Test
    fun replaceAssetFileMovesTempFileIntoPlace() {
        val dir = Files.createTempDirectory("v2rayng-asset-").toFile()
        try {
            val temp = File(dir, "asset_temp").apply { writeText("new") }
            val target = File(dir, "asset")

            assertTrue(viewModel.replaceAssetFile(temp, target))
            assertEquals("new", target.readText())
            assertFalse(temp.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun replaceAssetFileReportsFailureAndRemovesTempFile() {
        val dir = Files.createTempDirectory("v2rayng-asset-").toFile()
        try {
            val temp = File(dir, "asset_temp").apply { writeText("new") }
            val target = File(File(dir, "missing"), "asset")

            assertFalse(viewModel.replaceAssetFile(temp, target))
            assertFalse(temp.exists())
            assertFalse(target.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun downloadGeoFilesUpdatesDownloadingItemStateAndResets() {
        val dir = Files.createTempDirectory("v2rayng-asset-test-").toFile()
        try {
            val progressItems = mutableListOf<String>()
            val downloadingStates = mutableListOf<String?>()
            runBlocking {
                viewModel.downloadGeoFiles(dir, 0) { remarks ->
                    progressItems.add(remarks)
                    downloadingStates.add(viewModel.uiState.value.downloadingItem)
                }
            }
            assertEquals(viewModel.uiState.value.assets.map { it.assetUrl.remarks }, progressItems)
            assertEquals(progressItems, downloadingStates)
            assertEquals(null, viewModel.uiState.value.downloadingItem)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun nativeAssetResultsDoNotRetryDirectly() {
        val requests = listOf(UrlContentRequest("https://example.invalid/geoip.dat"))
        for ((response, expected) in listOf(
            CoreFetchResult.NotFound to DownloadResult.NotFound,
            CoreFetchResult.Failed to DownloadResult.Failure,
            CoreFetchResult.Success(Unit) to DownloadResult.Success,
        )) {
            assertEquals(expected, resolveAssetDownload(response, requests) { error("unexpected direct retry") })
        }
    }

    @Test
    fun inactiveCoreKeepsHttpFallbackOrderAndMissingAssetStatus() {
        val direct = UrlContentRequest("https://example.invalid/geoip.dat")
        val requests = listOf(direct.copy(httpPort = 8080), direct)
        val attempts = mutableListOf<Int>()
        val result = resolveAssetDownload(CoreFetchResult.NotApplicable, requests) {
            attempts.add(it.httpPort)
            if (it.httpPort == 0) DownloadResult.Failure else DownloadResult.NotFound
        }
        assertEquals(DownloadResult.NotFound, result)
        assertEquals(listOf(8080, 0), attempts)
        assertEquals(DownloadResult.Success, resolveAssetDownload(CoreFetchResult.Unavailable, requests) {
            assertEquals(direct, it)
            DownloadResult.Success
        })
    }
}

package com.v2ray.ang.handler

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.os.ResultReceiver
import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.CoreUrlDownloadRequest
import com.v2ray.ang.dto.UrlContentRequest
import com.v2ray.ang.helper.MessageHelper
import com.v2ray.ang.util.HttpUtil
import com.v2ray.ang.util.JsonUtil
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runInterruptible
import okhttp3.Headers
import okio.buffer
import okio.source
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

internal sealed interface CoreFetchResult<out T> {
    data class Success<T>(val value: T) : CoreFetchResult<T>
    data object NotApplicable : CoreFetchResult<Nothing>
    data object Unavailable : CoreFetchResult<Nothing>
    data object NotFound : CoreFetchResult<Nothing>
    data object Failed : CoreFetchResult<Nothing>
}

internal object CoreDownloadManager {
    const val RESULT_FAILED = Activity.RESULT_FIRST_USER
    const val RESULT_NOT_FOUND = Activity.RESULT_FIRST_USER + 1

    private const val CACHE_DIRECTORY = "core_url_downloads"
    private const val COMPLETION_GRACE_MILLIS = 5_000L
    private const val STALE_FILE_AGE_MILLIS = 60 * 60 * 1_000L
    private const val MAX_TEXT_RESPONSE_BYTES = 4L * 1024 * 1024

    private data class Response(val file: File, val headers: Headers)

    fun fetchText(
        context: Context,
        request: UrlContentRequest,
        includeDefaultUserAgent: Boolean,
        onResponseHeaders: ((Headers) -> Unit)? = null,
    ): CoreFetchResult<String> = when (val result = fetch(context, request, includeDefaultUserAgent)) {
        is CoreFetchResult.Success -> {
            try {
                val content = readTextResponse(result.value.file)
                onResponseHeaders?.invoke(result.value.headers)
                CoreFetchResult.Success(content)
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "Failed to read core URL response", e)
                CoreFetchResult.Failed
            } finally {
                result.value.file.delete()
            }
        }

        CoreFetchResult.NotApplicable -> CoreFetchResult.NotApplicable
        CoreFetchResult.Unavailable -> CoreFetchResult.Unavailable
        CoreFetchResult.NotFound -> CoreFetchResult.NotFound
        CoreFetchResult.Failed -> CoreFetchResult.Failed
    }

    suspend fun downloadToFile(
        context: Context,
        request: UrlContentRequest,
        targetFile: File,
    ): CoreFetchResult<Unit> {
        val owner = currentCoroutineContext()
        return runInterruptible(Dispatchers.IO) {
            val lease = CoreAssetDownloadLease { owner.isActive }
            storeAsset(fetch(context, request, includeDefaultUserAgent = false, lease), targetFile)
        }
    }

    private fun storeAsset(result: CoreFetchResult<Response>, targetFile: File): CoreFetchResult<Unit> = when (result) {
        is CoreFetchResult.Success -> {
            try {
                result.value.file.copyTo(targetFile, overwrite = true)
                CoreFetchResult.Success(Unit)
            } catch (e: Exception) {
                targetFile.delete()
                LogUtil.e(AppConfig.TAG, "Failed to store core URL response", e)
                CoreFetchResult.Failed
            } finally {
                result.value.file.delete()
            }
        }

        CoreFetchResult.NotApplicable -> CoreFetchResult.NotApplicable
        CoreFetchResult.Unavailable -> CoreFetchResult.Unavailable
        CoreFetchResult.NotFound -> CoreFetchResult.NotFound
        CoreFetchResult.Failed -> CoreFetchResult.Failed
    }

    internal fun targetFile(context: Context, requestId: String): File? {
        val id = runCatching { UUID.fromString(requestId).toString() }.getOrNull()
            ?.takeIf { it == requestId } ?: return null
        val directory = File(context.cacheDir, CACHE_DIRECTORY)
        directory.mkdirs()
        if (!directory.isDirectory) return null
        return File(directory, id)
    }

    private fun fetch(
        context: Context,
        request: UrlContentRequest,
        includeDefaultUserAgent: Boolean,
        assetLease: CoreAssetDownloadLease? = null,
    ): CoreFetchResult<Response> {
        if (!shouldUseCore()) return CoreFetchResult.NotApplicable
        val url = request.url ?: return CoreFetchResult.Failed
        val requestId = UUID.randomUUID().toString()
        val targetFile = targetFile(context, requestId) ?: return CoreFetchResult.Failed
        cleanupStaleFiles(targetFile.parentFile)

        val results = ArrayBlockingQueue<Pair<Int, Bundle?>>(1)
        val resultReceiver = object : ResultReceiver(null) {
            override fun onReceiveResult(code: Int, resultData: Bundle?) {
                results.offer(code to resultData)
            }
        }
        val coreRequest = CoreUrlDownloadRequest(
            requestId = requestId,
            url = url,
            headersJson = JsonUtil.toJson(
                HttpUtil.buildRequestHeaders(request, includeDefaultUserAgent)
            ),
            timeoutMillis = request.timeout.toLong(),
        )
        MessageHelper.sendCoreUrlDownloadRequest(context, coreRequest, resultReceiver, assetLease) { accepted ->
            if (!accepted) results.offer(Activity.RESULT_CANCELED to null)
        }

        val result = try {
            val responseWindow = request.timeout.toLong().coerceAtLeast(1_000L) + COMPLETION_GRACE_MILLIS
            if (assetLease == null) {
                results.poll(responseWindow, TimeUnit.MILLISECONDS)
            } else {
                // Only the daemon can judge network progress. Here we check whether it
                // is still running the request, including while it is waiting for bytes.
                var response = results.poll(1, TimeUnit.SECONDS)
                while (response == null && assetLease.wasContactedWithin(responseWindow)) {
                    response = results.poll(1, TimeUnit.SECONDS)
                }
                response
            }
        } catch (e: InterruptedException) {
            if (assetLease != null) {
                targetFile.delete()
                throw e
            }
            Thread.currentThread().interrupt()
            null
        } finally {
            assetLease?.close()
        }
        if (result == null) {
            targetFile.delete()
            return CoreFetchResult.Failed
        }

        return when (result.first) {
            Activity.RESULT_OK -> if (targetFile.isFile) {
                try {
                    val headers = parseResponseHeaders(result.second?.getString(CoreUrlDownloadRequest.RESULT_HEADERS))
                    CoreFetchResult.Success(Response(targetFile, headers))
                } catch (e: Exception) {
                    targetFile.delete()
                    LogUtil.e(AppConfig.TAG, "Failed to read core URL response headers", e)
                    CoreFetchResult.Failed
                }
            } else {
                CoreFetchResult.Failed
            }

            RESULT_NOT_FOUND -> CoreFetchResult.NotFound
            Activity.RESULT_CANCELED -> CoreFetchResult.Unavailable
            else -> CoreFetchResult.Failed
        }
    }

    private fun shouldUseCore(): Boolean = SettingsManager.shouldUseCoreForAppRequests()

    internal fun readTextResponse(file: File): String = file.source().buffer().use { source ->
        // The native file API also serves large assets. Apply the text cap before decoding.
        if (source.request(MAX_TEXT_RESPONSE_BYTES + 1L)) {
            throw IOException("Core text response exceeds the 4 MiB limit")
        }
        source.readUtf8()
    }

    internal fun parseResponseHeaders(headersJson: String?): Headers {
        val headers = Headers.Builder()
        JsonUtil.parseString(headersJson)?.entrySet()?.forEach { (name, values) ->
            values.asJsonArray.forEach { value -> headers.addUnsafeNonAscii(name, value.asString) }
        }
        return headers.build()
    }

    private fun cleanupStaleFiles(directory: File?) {
        val staleBefore = System.currentTimeMillis() - STALE_FILE_AGE_MILLIS
        directory?.listFiles()?.forEach { file ->
            if (file.lastModified() < staleBefore) file.delete()
        }
    }
}

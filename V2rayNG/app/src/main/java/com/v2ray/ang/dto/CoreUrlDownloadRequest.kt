package com.v2ray.ang.dto

import java.io.Serializable

data class CoreUrlDownloadRequest(
    val requestId: String,
    val url: String,
    val headersJson: String,
    val timeoutMillis: Long,
) : Serializable {
    companion object {
        const val EXTRA_RESULT_RECEIVER = "core_url_result_receiver"
        const val EXTRA_ASSET_LEASE = "core_url_asset_lease"
        const val RESULT_HEADERS = "core_url_response_headers"
    }
}

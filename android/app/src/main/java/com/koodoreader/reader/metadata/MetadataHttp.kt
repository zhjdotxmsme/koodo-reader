package com.koodoreader.reader.metadata

import com.koodoreader.feature.translate.HttpRequest
import com.koodoreader.feature.translate.HttpTransport
import com.koodoreader.reader.AppLog
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

internal suspend fun httpGetText(
    transport: HttpTransport,
    url: String,
    headers: Map<String, String> = emptyMap(),
): String? {
    val response = try {
        transport.execute(
            HttpRequest(method = "GET", url = url, headers = headers),
        )
    } catch (t: Throwable) {
        // 传输层异常（超时/DNS/连接失败）此前完全静默，手机端网络问题无从定位
        AppLog.w(
            "BookMetadata",
            "GET ${runCatching { URL(url).host }.getOrDefault("?")} failed: " +
                "${t.javaClass.simpleName}: ${t.message.orEmpty().take(120)}",
        )
        return null
    }
    if (!response.isSuccess) {
        AppLog.w(
            "BookMetadata",
            "GET ${runCatching { URL(url).host }.getOrDefault("?")} -> HTTP ${response.statusCode}",
        )
        return null
    }
    return response.body
}

internal fun urlEncode(value: String): String =
    URLEncoder.encode(value, StandardCharsets.UTF_8)

internal const val METADATA_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14) KoodoReader/1.0"
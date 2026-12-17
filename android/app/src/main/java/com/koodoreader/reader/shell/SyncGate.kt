package com.koodoreader.reader.shell

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * 上传准入闸门（P1-5「仅 Wi-Fi 生效」）。
 *
 * 纯 Android API 封装：JVM 单测注入 [NetworkProbe] 假实现，真机走
 * `ConnectivityManager`。上传（push）前调用 [canUpload]；下载（pull）不消耗
 * 用户流量套餐的场景一般也受限流保护，但按规格只在**上传**侧拦截，
 * 保持拉取随时可用（读进度永远是只前进合并，代价小）。
 */
object SyncGate {

    /** 网络状态探针：真机实现走 ConnectivityManager，测试注入枚举值。 */
    enum class NetworkKind { WIFI, METERED, NONE }

    fun interface NetworkProbe {
        fun current(): NetworkKind
    }

    /** [wifiOnly] 开启时蜂窝/无网不允许发起上传；关闭时仅无网拦截。 */
    fun canUpload(settings: SyncSettings, network: NetworkKind): Boolean = when {
        network == NetworkKind.NONE -> false
        settings.wifiOnly && network != NetworkKind.WIFI -> false
        else -> true
    }

    /** 真机探针：`VALIDATED` + `NOT_METERED` 才算 Wi-Fi。 */
    fun defaultProbe(context: Context): NetworkProbe = NetworkProbe {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return@NetworkProbe NetworkKind.NONE
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            ?: return@NetworkProbe NetworkKind.NONE
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
            return@NetworkProbe NetworkKind.NONE
        }
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        ) {
            NetworkKind.WIFI
        } else {
            NetworkKind.METERED
        }
    }
}

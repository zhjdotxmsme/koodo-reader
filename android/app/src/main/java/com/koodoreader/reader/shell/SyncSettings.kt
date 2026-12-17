package com.koodoreader.reader.shell

/**
 * 自动同步策略层设置（P1-5）。
 *
 * 与 [SyncPrefs]（传输目标：本地目录/WebDAV/S3）并存：本类只回答
 * "什么时候同步、在什么网络下同步、上传前要不要混淆" 三个策略问题，
 * 传输目标仍由 [SyncPrefs] 承载。持久化走 [SyncPrefsCodec]（SharedPreferences
 * 键值对），键名固定，便于 JVM 测试用 map 直接 round-trip。
 *
 * 全局约束：同步对象 = 元数据/进度/笔记/书签/设置/统计；**书籍文件不上传**
 * ——该约束由 [SyncSnapshotBuilder.build] 的快照结构保证（快照只有 JSON 行，
 * 不含书籍文件），与开关组合无关。
 */
data class SyncSettings(
    /** 开启后：打开书拉取 / 关闭书上传 / 进度变化实时上传 / 间隔轮询。 */
    val autoSync: Boolean = false,
    /** 自动轮询间隔（分钟）；仅 [autoSync] 为真时参与调度。 */
    val intervalMinutes: Int = 15,
    /** 仅 Wi-Fi：蜂窝/无网时自动与手动上传均被拦截（下载不受限）。 */
    val wifiOnly: Boolean = true,
    /** 上传前混淆加密（SyncObfuscation）。 */
    val encryptBeforeUpload: Boolean = false,
) {
    /** 有效轮询间隔，向下钳制到 1 分钟，向上钳到 24 小时。 */
    val intervalMinutesSafe: Int
        get() = intervalMinutes.coerceIn(MIN_INTERVAL_MINUTES, MAX_INTERVAL_MINUTES)

    companion object {
        const val MIN_INTERVAL_MINUTES = 1
        const val MAX_INTERVAL_MINUTES = 24 * 60
        val DEFAULT = SyncSettings()
    }
}

/**
 * [SyncSettings] 的 wire codec —— 唯一知道存储键的地方，SharedPreferences 与
 * JVM 测试 map round-trip 结果一致（同 [ReaderFeatureCodec] 的理由）。
 */
object SyncSettingsCodec {

    const val KEY_AUTO_SYNC = "syncAuto"
    const val KEY_INTERVAL = "syncIntervalMinutes"
    const val KEY_WIFI_ONLY = "syncWifiOnly"
    const val KEY_ENCRYPT = "syncEncryptBeforeUpload"

    val KEYS: List<String> = listOf(KEY_AUTO_SYNC, KEY_INTERVAL, KEY_WIFI_ONLY, KEY_ENCRYPT)

    fun encode(settings: SyncSettings): Map<String, String> = linkedMapOf(
        KEY_AUTO_SYNC to settings.autoSync.toString(),
        KEY_INTERVAL to settings.intervalMinutes.toString(),
        KEY_WIFI_ONLY to settings.wifiOnly.toString(),
        KEY_ENCRYPT to settings.encryptBeforeUpload.toString(),
    )

    /** 缺失键回落默认值；非法数字/布尔值也回落，绝不抛异常。 */
    fun decode(values: Map<String, String>): SyncSettings = SyncSettings(
        autoSync = values[KEY_AUTO_SYNC]?.trim()?.lowercase() == "true",
        intervalMinutes = values[KEY_INTERVAL]?.trim()?.toIntOrNull()
            ?: SyncSettings.DEFAULT.intervalMinutes,
        wifiOnly = values[KEY_WIFI_ONLY]?.trim()?.lowercase() != "false",
        encryptBeforeUpload = values[KEY_ENCRYPT]?.trim()?.lowercase() == "true",
    )
}

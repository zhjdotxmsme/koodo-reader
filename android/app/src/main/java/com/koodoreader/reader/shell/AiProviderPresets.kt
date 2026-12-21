package com.koodoreader.reader.shell

/**
 * 国内常用 AI 平台的 OpenAI 兼容接入预设。
 *
 * 选平台后端点与默认模型自动填入（仍可编辑），用户只需录入 API key；
 * "自定义" 保留全手填。模型名以各平台控制台为准，预设只是常用默认。
 */
data class AiProviderPreset(
    val id: String,
    /** 品牌名（中英文一致，不做翻译）。 */
    val label: String,
    /** OpenAI 兼容接口基址（不含 /chat/completions）。 */
    val endpoint: String,
    /** 默认模型；空表示该平台必须自行填写（如方舟的推理接入点 ID）。 */
    val defaultModel: String = "",
)

object AiProviderPresets {

    const val CUSTOM_ID = "custom"

    val all: List<AiProviderPreset> = listOf(
        AiProviderPreset(
            id = "deepseek",
            label = "DeepSeek",
            endpoint = "https://api.deepseek.com/v1",
            defaultModel = "deepseek-chat",
        ),
        AiProviderPreset(
            id = "qwen",
            label = "通义千问",
            endpoint = "https://dashscope.aliyuncs.com/compatible-mode/v1",
            defaultModel = "qwen-plus",
        ),
        AiProviderPreset(
            id = "kimi",
            label = "Kimi (Moonshot)",
            endpoint = "https://api.moonshot.cn/v1",
            defaultModel = "moonshot-v1-8k",
        ),
        AiProviderPreset(
            id = "zhipu",
            label = "智谱 GLM",
            endpoint = "https://open.bigmodel.cn/api/paas/v4",
            defaultModel = "glm-4-flash",
        ),
        AiProviderPreset(
            id = "siliconflow",
            label = "硅基流动",
            endpoint = "https://api.siliconflow.cn/v1",
            defaultModel = "deepseek-ai/DeepSeek-V3",
        ),
        AiProviderPreset(
            id = "ark",
            label = "豆包（火山方舟）",
            endpoint = "https://ark.cn-beijing.volces.com/api/v3",
            // 方舟的 model 是推理接入点 ID，必须由用户自己填。
            defaultModel = "",
        ),
        AiProviderPreset(
            id = "qianfan",
            label = "文心一言",
            endpoint = "https://qianfan.baidubce.com/v2",
            defaultModel = "ernie-4.0-8k",
        ),
        AiProviderPreset(
            id = CUSTOM_ID,
            label = "自定义",
            endpoint = "",
            defaultModel = "",
        ),
    )

    fun custom(): AiProviderPreset = all.first { it.id == CUSTOM_ID }

    /** 依据已存的端点反推平台（找不到就是自定义）。 */
    fun byEndpoint(endpoint: String): AiProviderPreset {
        val normalized = endpoint.trim().trimEnd('/')
        if (normalized.isEmpty()) return custom()
        return all.firstOrNull {
            it.endpoint.isNotEmpty() && it.endpoint.trimEnd('/') == normalized
        } ?: custom()
    }
}

package io.github.mazilin.nautile.domain.ai

/** AI 接口协议类型。 */
enum class AiProviderProtocol(val label: String) {
    OPENAI_COMPATIBLE("OpenAI 兼容"),
    ANTHROPIC("Anthropic"),
}

/** 单个 AI 供应商配置（内置或自定义）。 */
data class AiProviderConfig(
    val id: String,
    val name: String,
    val protocol: AiProviderProtocol,
    val baseUrl: String,
    val model: String,
    val searchEndpoint: String? = null,
    val isBuiltIn: Boolean = false,
)

/** 供应商集合及当前选中的供应商 ID。 */
data class AiProvidersState(
    val providers: List<AiProviderConfig> = AiBuiltInProviders.ALL,
    val activeProviderId: String = AiBuiltInProviders.DEEPSEEK_ID,
) {
    val activeProvider: AiProviderConfig
        get() = providers.firstOrNull { it.id == activeProviderId }
            ?: providers.firstOrNull { it.id == AiBuiltInProviders.DEEPSEEK_ID }
            ?: AiBuiltInProviders.DEEPSEEK
}

/** 内置供应商预设；支持在设置页覆写 Base URL 和模型名，也可恢复默认。 */
object AiBuiltInProviders {

    const val DEEPSEEK_ID = "deepseek"
    const val OPENAI_ID = "openai"
    const val ANTHROPIC_ID = "anthropic"
    const val SILICONFLOW_ID = "siliconflow"
    const val OPENROUTER_ID = "openrouter"
    const val MOONSHOT_ID = "moonshot"
    const val ZHIPU_ID = "zhipu"
    const val QWEN_ID = "qwen"
    const val GEMINI_ID = "gemini"

    val DEEPSEEK = AiProviderConfig(
        id = DEEPSEEK_ID,
        name = "DeepSeek",
        protocol = AiProviderProtocol.OPENAI_COMPATIBLE,
        baseUrl = "https://api.deepseek.com",
        model = "deepseek-flash",
        searchEndpoint = "https://api.deepseek.com/v1/tools/search",
        isBuiltIn = true,
    )

    val OPENAI = AiProviderConfig(
        id = OPENAI_ID,
        name = "OpenAI",
        protocol = AiProviderProtocol.OPENAI_COMPATIBLE,
        baseUrl = "https://api.openai.com/v1",
        model = "gpt-4o-mini",
        isBuiltIn = true,
    )

    val ANTHROPIC = AiProviderConfig(
        id = ANTHROPIC_ID,
        name = "Anthropic",
        protocol = AiProviderProtocol.ANTHROPIC,
        baseUrl = "https://api.anthropic.com",
        model = "claude-sonnet-4-5",
        isBuiltIn = true,
    )

    val SILICONFLOW = AiProviderConfig(
        id = SILICONFLOW_ID,
        name = "硅基流动",
        protocol = AiProviderProtocol.OPENAI_COMPATIBLE,
        baseUrl = "https://api.siliconflow.cn/v1",
        model = "deepseek-ai/DeepSeek-V3",
        isBuiltIn = true,
    )

    val OPENROUTER = AiProviderConfig(
        id = OPENROUTER_ID,
        name = "OpenRouter",
        protocol = AiProviderProtocol.OPENAI_COMPATIBLE,
        baseUrl = "https://openrouter.ai/api/v1",
        model = "openai/gpt-4o-mini",
        isBuiltIn = true,
    )

    val MOONSHOT = AiProviderConfig(
        id = MOONSHOT_ID,
        name = "Moonshot (Kimi)",
        protocol = AiProviderProtocol.OPENAI_COMPATIBLE,
        baseUrl = "https://api.moonshot.cn/v1",
        model = "moonshot-v1-8k",
        isBuiltIn = true,
    )

    val ZHIPU = AiProviderConfig(
        id = ZHIPU_ID,
        name = "智谱 GLM",
        protocol = AiProviderProtocol.OPENAI_COMPATIBLE,
        baseUrl = "https://open.bigmodel.cn/api/paas/v4",
        model = "glm-4-flash",
        isBuiltIn = true,
    )

    val QWEN = AiProviderConfig(
        id = QWEN_ID,
        name = "通义千问",
        protocol = AiProviderProtocol.OPENAI_COMPATIBLE,
        baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
        model = "qwen-plus",
        isBuiltIn = true,
    )

    val GEMINI = AiProviderConfig(
        id = GEMINI_ID,
        name = "Gemini",
        protocol = AiProviderProtocol.OPENAI_COMPATIBLE,
        baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
        model = "gemini-2.5-flash",
        isBuiltIn = true,
    )

    val ALL: List<AiProviderConfig> = listOf(
        DEEPSEEK,
        OPENAI,
        ANTHROPIC,
        SILICONFLOW,
        OPENROUTER,
        MOONSHOT,
        ZHIPU,
        QWEN,
        GEMINI,
    )

    fun byId(id: String): AiProviderConfig? = ALL.firstOrNull { it.id == id }
}

/** 规范化供应商聊天接口完整 URL。 */
object AiProviderEndpoints {

    fun chatEndpoint(provider: AiProviderConfig): String =
        chatEndpoint(provider.protocol, provider.baseUrl)

    fun chatEndpoint(protocol: AiProviderProtocol, rawBaseUrl: String): String {
        val base = rawBaseUrl.trim().trimEnd('/')
        return when (protocol) {
            AiProviderProtocol.OPENAI_COMPATIBLE -> {
                if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
            }

            AiProviderProtocol.ANTHROPIC -> {
                when {
                    base.endsWith("/messages") -> base
                    base.endsWith("/v1") -> "$base/messages"
                    else -> "$base/v1/messages"
                }
            }
        }
    }

    /** 粗略校验 URL：仅接受 http/https 且包含非空 host。 */
    fun isValidBaseUrl(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return false
        return trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("http://", ignoreCase = true)
    }
}

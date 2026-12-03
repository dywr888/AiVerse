package com.aiverse.feature.agent.domain.tool.file

import android.content.Context
import com.aiverse.R
import com.aiverse.feature.agent.data.local.dao.LlmCallRecordDao
import com.aiverse.feature.agent.data.remote.anthropic.AnthropicApi
import com.aiverse.feature.agent.data.remote.gemini.GeminiApi
import com.aiverse.feature.agent.data.remote.openai.OpenAIApi
import com.aiverse.feature.agent.domain.provider.ProviderRequestConcurrencyLimiter
import com.aiverse.feature.agent.domain.session.SessionUseCase
import com.aiverse.feature.plugins.runtime.PluginProviderIds
import com.aiverse.feature.settings.data.remote.ModelMetadataService
import com.aiverse.feature.settings.data.repository.DefaultModelSettingsRepository
import com.aiverse.feature.settings.data.repository.GeneralSettingsRepository
import com.aiverse.feature.settings.data.repository.ProviderKeyRotator
import com.aiverse.feature.settings.data.repository.VisionModelSettingsRepository
import com.aiverse.feature.settings.domain.model.AIProviderConfig
import com.aiverse.feature.settings.domain.model.ModelMetadata
import com.aiverse.feature.settings.domain.model.ProviderKey
import com.aiverse.feature.settings.domain.model.ProviderType
import com.aiverse.feature.settings.domain.repository.AIProviderRepository
import com.aiverse.feature.workspace.domain.FileAccessProvider
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ViewImageTool 的 provider 解析：多 Key 配置可用、识图专用模型优先于聊天模型、
 * 插件 provider 缺失与配置异常给出具体错误文案，以及多 Key 才注入自动切 Key。
 */
class ViewImageToolProviderResolutionTest {

    private val fileAccess = mockk<FileAccessProvider>()
    private val visionSessionStore = mockk<VisionSessionStore>()
    private val aiProviderRepository = mockk<AIProviderRepository>()
    private val defaultModelSettingsRepository = mockk<DefaultModelSettingsRepository>()
    private val generalSettingsRepository = mockk<GeneralSettingsRepository>()
    private val visionModelSettingsRepository = mockk<VisionModelSettingsRepository>()
    private val modelMetadataService = mockk<ModelMetadataService>()
    private val sessionUseCase = mockk<SessionUseCase>()
    private val llmCallRecordDao = mockk<LlmCallRecordDao>()
    private val openAIApi = mockk<OpenAIApi>()
    private val anthropicApi = mockk<AnthropicApi>()
    private val geminiApi = mockk<GeminiApi>()
    private val requestConcurrencyLimiter = mockk<ProviderRequestConcurrencyLimiter>()
    private val appContext = mockk<Context>()
    private val keyRotator = ProviderKeyRotator()

    /** 资源 id → 便于断言的标签，模拟 Android Resources 的文案解析。 */
    private val labels = mapOf(
        R.string.plugin_provider_missing to "PLUGIN_MISSING",
        R.string.plugin_default_provider_missing to "PLUGIN_DEFAULT_MISSING",
        R.string.vision_provider_deleted to "PROVIDER_DELETED",
        R.string.vision_provider_disabled to "PROVIDER_DISABLED",
        R.string.vision_provider_no_key to "PROVIDER_NO_KEY",
        R.string.vision_no_provider to "NO_PROVIDER",
        R.string.vision_keys_cooling_down to "KEYS_COOLING_DOWN",
        R.string.vision_all_keys_failed to "ALL_KEYS_FAILED"
    )

    /** 带不带格式参数都按资源 id 返回标签，避免依赖真实 Android 资源。 */
    private fun stubStrings() {
        every { appContext.getString(any()) } answers { labelOf(firstArg<Int>()) }
        every { appContext.getString(any(), *anyVararg()) } answers { labelOf(firstArg<Int>()) }
    }

    private fun labelOf(resId: Int): String = labels[resId] ?: "res:$resId"

    private fun tool() = ViewImageTool(
        fileAccess = fileAccess,
        visionSessionStore = visionSessionStore,
        aiProviderRepository = aiProviderRepository,
        defaultModelSettingsRepository = defaultModelSettingsRepository,
        generalSettingsRepository = generalSettingsRepository,
        visionModelSettingsRepository = visionModelSettingsRepository,
        modelMetadataService = modelMetadataService,
        sessionUseCase = sessionUseCase,
        llmCallRecordDao = llmCallRecordDao,
        openAIApi = openAIApi,
        anthropicApi = anthropicApi,
        geminiApi = geminiApi,
        requestConcurrencyLimiter = requestConcurrencyLimiter,
        appContext = appContext,
        keyRotator = keyRotator
    )

    private fun providerConfig(
        id: String = "p1",
        name: String = "P1",
        apiKey: String = "single-key",
        apiKeys: List<ProviderKey> = emptyList(),
        multiKeyEnabled: Boolean = false,
        models: List<String> = listOf("chat-model"),
        defaultModel: String = "chat-model",
        selectedModel: String = "chat-model",
        isEnabled: Boolean = true,
        type: ProviderType = ProviderType.OPENAI
    ) = AIProviderConfig(
        id = id,
        name = name,
        type = type,
        apiKey = apiKey,
        baseUrl = "https://example.com",
        defaultModel = defaultModel,
        models = models,
        selectedModel = selectedModel,
        isEnabled = isEnabled,
        multiKeyEnabled = multiKeyEnabled,
        apiKeys = apiKeys
    )

    /** createStandaloneProvider 依赖的模型元数据与超时配置，与真实调用解耦。 */
    private fun stubStandaloneDeps() {
        coEvery { modelMetadataService.resolve(any(), any(), any()) } answers {
            ModelMetadata(id = thirdArg<String>(), contextTokens = 8192, outputTokens = 1024)
        }
        coEvery { generalSettingsRepository.firstByteTimeoutMs() } returns 10_000L
        coEvery { generalSettingsRepository.streamIdleTimeoutMs() } returns 5_000L
        coEvery { generalSettingsRepository.maxNetworkRetries() } returns 2
    }

    /** 无识图专用配置、无会话绑定，落到全局默认模型。 */
    private fun stubFollowChatDefault(config: AIProviderConfig) {
        coEvery { visionModelSettingsRepository.getVisionProviderId() } returns ""
        coEvery { visionModelSettingsRepository.getVisionModel() } returns ""
        coEvery { sessionUseCase.getSessionById(any()) } returns null
        coEvery { defaultModelSettingsRepository.getDefaultProviderId() } returns config.id
        coEvery { defaultModelSettingsRepository.getDefaultModel() } returns config.defaultModel
        coEvery { aiProviderRepository.getProviderById(config.id) } returns config
    }

    /** 多 Key 配置（apiKey 为空、apiKeys 两条、已启用）解析为可用，取轮换器的 Key。 */
    @Test
    fun resolveVisionProvider_multiKeyConfig_usesRotatedKey() = runTest {
        stubStrings()
        stubStandaloneDeps()
        val config = providerConfig(
            apiKey = "",
            apiKeys = listOf(ProviderKey("key-a"), ProviderKey("key-b")),
            multiKeyEnabled = true
        )
        stubFollowChatDefault(config)

        val provider = tool().resolveVisionProvider("session-1")

        assertEquals("key-a", provider.apiKey)
        assertEquals("p1", provider.providerId)
        assertEquals("chat-model", provider.model)
        assertNotNull(provider.keySwitcher)
    }

    /** 配了识图专用模型时，解析结果使用该专用模型而非当前聊天模型。 */
    @Test
    fun resolveVisionProvider_dedicatedModelWinsOverChatModel() = runTest {
        stubStrings()
        stubStandaloneDeps()
        val chat = providerConfig(id = "chat-p", apiKey = "chat-key")
        stubFollowChatDefault(chat)
        val dedicated = providerConfig(
            id = "vision-p",
            name = "Vision",
            apiKey = "vision-key",
            models = listOf("vision-special"),
            defaultModel = "vision-special",
            selectedModel = "vision-special"
        )
        coEvery { visionModelSettingsRepository.getVisionProviderId() } returns dedicated.id
        coEvery { visionModelSettingsRepository.getVisionModel() } returns "vision-special"
        coEvery { aiProviderRepository.getProviderById(dedicated.id) } returns dedicated

        val provider = tool().resolveVisionProvider("session-1")

        assertEquals("vision-p", provider.providerId)
        assertEquals("vision-special", provider.model)
        assertEquals("vision-key", provider.apiKey)
    }

    /** 识图专用模型指向已缺失的插件 provider：抛插件缺失文案。 */
    @Test
    fun resolveVisionProvider_missingPluginProvider_throwsPluginMessage() = runTest {
        stubStrings()
        val pluginId = PluginProviderIds.idOf("plug", "p1")
        coEvery { visionModelSettingsRepository.getVisionProviderId() } returns pluginId
        coEvery { visionModelSettingsRepository.getVisionModel() } returns "m1"
        coEvery { aiProviderRepository.getProviderById(pluginId) } returns null

        val error = runCatching { tool().resolveVisionProvider("session-1") }.exceptionOrNull()

        assertTrue(error is IllegalStateException)
        assertEquals("PLUGIN_MISSING", error?.message)
    }

    /** 识图专用模型指向已删除的普通 provider：抛供应商已删除文案。 */
    @Test
    fun resolveVisionProvider_deletedProvider_throwsDeletedMessage() = runTest {
        stubStrings()
        coEvery { visionModelSettingsRepository.getVisionProviderId() } returns "gone"
        coEvery { visionModelSettingsRepository.getVisionModel() } returns "m1"
        coEvery { aiProviderRepository.getProviderById("gone") } returns null

        val error = runCatching { tool().resolveVisionProvider("session-1") }.exceptionOrNull()

        assertEquals("PROVIDER_DELETED", error?.message)
    }

    /** 专用 provider 被停用：抛停用文案。 */
    @Test
    fun resolveVisionProvider_disabledProvider_throwsDisabledMessage() = runTest {
        stubStrings()
        val config = providerConfig(id = "vp", isEnabled = false)
        coEvery { visionModelSettingsRepository.getVisionProviderId() } returns config.id
        coEvery { visionModelSettingsRepository.getVisionModel() } returns "m1"
        coEvery { aiProviderRepository.getProviderById(config.id) } returns config

        val error = runCatching { tool().resolveVisionProvider("session-1") }.exceptionOrNull()

        assertEquals("PROVIDER_DISABLED", error?.message)
    }

    /** 专用 provider 未填 Key：抛无 Key 文案。 */
    @Test
    fun resolveVisionProvider_noKey_throwsNoKeyMessage() = runTest {
        stubStrings()
        val config = providerConfig(id = "vp", apiKey = "")
        coEvery { visionModelSettingsRepository.getVisionProviderId() } returns config.id
        coEvery { visionModelSettingsRepository.getVisionModel() } returns "m1"
        coEvery { aiProviderRepository.getProviderById(config.id) } returns config

        val error = runCatching { tool().resolveVisionProvider("session-1") }.exceptionOrNull()

        assertEquals("PROVIDER_NO_KEY", error?.message)
    }

    /** 无专用模型且没有任何可用聊天 provider：抛未配置供应商文案。 */
    @Test
    fun resolveVisionProvider_noProvider_throwsNoProviderMessage() = runTest {
        stubStrings()
        coEvery { visionModelSettingsRepository.getVisionProviderId() } returns ""
        coEvery { visionModelSettingsRepository.getVisionModel() } returns ""
        coEvery { sessionUseCase.getSessionById(any()) } returns null
        coEvery { defaultModelSettingsRepository.getDefaultProviderId() } returns ""
        coEvery { defaultModelSettingsRepository.getDefaultModel() } returns ""

        val error = runCatching { tool().resolveVisionProvider("session-1") }.exceptionOrNull()

        assertEquals("NO_PROVIDER", error?.message)
    }

    /** 多 Key 才注入自动切 Key；单 Key 不注入，避免把最后一个可用 Key 锁死。 */
    @Test
    fun createStandaloneProvider_singleKey_hasNoKeySwitcher() = runTest {
        stubStrings()
        stubStandaloneDeps()
        val config = providerConfig(apiKey = "only-key")
        stubFollowChatDefault(config)

        val provider = tool().resolveVisionProvider("session-1")

        assertEquals("only-key", provider.apiKey)
        assertNull(provider.keySwitcher)
    }
}

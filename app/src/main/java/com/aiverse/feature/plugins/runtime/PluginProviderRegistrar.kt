package com.aiverse.feature.plugins.runtime

import com.aiverse.core.util.FileLogger
import com.aiverse.feature.plugins.domain.PluginManager
import com.aiverse.feature.settings.domain.model.AIProviderConfig
import com.aiverse.feature.settings.domain.model.ProviderType
import com.aiverse.feature.settings.domain.repository.AIProviderRepository
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 把启用插件声明的提供商注册成普通提供商记录，插件停用或卸载时删除。
 *
 * 注册后的条目与用户自建提供商完全同权：可改名、改地址、改 Key、拉取与选择模型。
 * 因此只在缺失时插入，不覆盖已有条目，避免把使用者的修改回滚成清单默认值。
 *
 * 由 AiCode（`com.aicode.feature.plugin.runtime.PluginProviderRegistrar`）移植，
 * 对接 AiVerse 的 [AIProviderRepository]；AiVerse 已有该通道（含 [PluginProviderIds] 命名规则），
 * 不再走「核心+降级」的 METHOD_UNSUPPORTED。
 */
@Singleton
class PluginProviderRegistrar @Inject constructor(
    private val pluginManager: PluginManager,
    private val providerRepository: AIProviderRepository
) {

    private val started = AtomicBoolean(false)

    /**
     * 应用级启动：监听 plugins 流，全量校正各插件的提供商注册。启动时自愈（重启后条目不丢），
     * 启停/重装由流驱动，不依赖插件页 ViewModel 协程存活（避免页面退出被取消导致只删不插，#474）。
     */
    fun start(scope: CoroutineScope) {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            withContext(Dispatchers.IO) { pluginManager.ensureLoaded() }
            pluginManager.plugins.collect { plugins ->
                plugins.forEach { plugin ->
                    runCatching {
                        if (plugin.isActive) sync(plugin.id) else removeAll(plugin.id)
                    }.onFailure { FileLogger.e(TAG, "校正插件提供商失败: ${plugin.id}", it) }
                }
            }
        }
    }

    /** 与插件当前清单对齐：新增缺失的提供商，移除不再声明的提供商。 */
    suspend fun sync(pluginId: String) {
        pluginManager.ensureLoaded()
        val plugin = pluginManager.plugins.value.firstOrNull { it.id == pluginId }
        // 插件尚未就绪（未安装 / 未启用 / 清单或内容缺失）：拿不到可靠清单，保留已有条目，
        // 不能按空清单把已注册提供商当成 stale 删掉（#474）。
        if (plugin == null || !plugin.isActive) return
        val providers = plugin.content?.providers.orEmpty()
        val existing = pluginProviderIds(pluginId)
        val wanted = providers.map { PluginProviderIds.idOf(pluginId, it.localId) }.toSet()

        val stale = existing.filterNot { it in wanted }
        if (stale.isNotEmpty()) providerRepository.deleteProviders(stale)

        val languageTag = Locale.getDefault().toLanguageTag()
        providers
            .filter { PluginProviderIds.idOf(pluginId, it.localId) !in existing }
            .forEach { provider ->
                providerRepository.saveProvider(
                    AIProviderConfig(
                        id = PluginProviderIds.idOf(pluginId, provider.localId),
                        name = provider.name.resolve(languageTag),
                        type = ProviderType.OPENAI,
                        apiKey = PLACEHOLDER_API_KEY,
                        baseUrl = provider.baseUrl,
                        defaultModel = "",
                        customHeaders = mapOf(SESSION_HEADER_NAME to SESSION_HEADER_VALUE)
                    )
                )
            }
    }

    /** 插件停用或卸载：移除它注册的全部提供商记录。 */
    suspend fun removeAll(pluginId: String) {
        val ids = pluginProviderIds(pluginId)
        if (ids.isNotEmpty()) providerRepository.deleteProviders(ids)
    }

    private suspend fun pluginProviderIds(pluginId: String): List<String> =
        providerRepository.getAllProviders().first()
            .map { it.id }
            .filter { PluginProviderIds.pluginIdOf(it) == pluginId }

    companion object {
        private const val TAG = "PluginProviderRegistrar"

        /** 插件服务自行处理上游凭据；占位值只用于通过宿主适配器的 Key 检查。 */
        const val PLACEHOLDER_API_KEY = "plugin"

        /** 插件本地网关据此识别宿主当前会话；值由 provider 适配器发请求前替换。 */
        const val SESSION_HEADER_NAME = "X-AiCode-Session-Id"
        const val SESSION_HEADER_VALUE = "{{SESSION_ID}}"
    }
}

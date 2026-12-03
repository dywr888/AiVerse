package com.aiverse.feature.plugins.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import com.aiverse.R
import com.aiverse.core.theme.LocalUIDensityTokens
import com.aiverse.core.theme.Radius
import com.aiverse.core.theme.Spacing
import com.aiverse.core.theme.semanticColors
import com.aiverse.core.ui.AdaptiveModalBottomSheet
import com.aiverse.core.ui.AppTextField
import com.aiverse.core.ui.dialogTextFieldColors
import com.aiverse.feature.plugins.data.index.PluginIndexSource
import com.aiverse.feature.plugins.data.index.PluginSourceError
import com.aiverse.feature.settings.presentation.component.McpPill
import com.aiverse.feature.settings.presentation.component.SettingsDivider
import com.aiverse.feature.settings.presentation.component.SettingsGroup
import compose.icons.FeatherIcons
import compose.icons.feathericons.Globe
import compose.icons.feathericons.Trash2

/**
 * 「第三方插件源」管理弹层：顶部输入框 + 添加按钮，下方按顺序列出官方索引与自定义来源，
 * 自定义来源可在行尾删除（删除前弹二次确认），官方索引固定保留且不可删除。
 *
 * 版式与 [PluginSettingsSheet] 同源：AdaptiveModalBottomSheet + 可滚动列 + imePadding，
 * 列表行沿用插件页既有的「图标托盘 + 标题 / 地址」密度基线。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PluginSourceSheet(
    sources: List<PluginIndexSource>,
    error: PluginSourceError?,
    onAddSource: (String) -> Unit,
    onRemoveSource: (String) -> Unit,
    onClearError: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState()
    var input by rememberSaveable { mutableStateOf("") }
    // 刚提交的地址：等来源列表回流后判断是否真的加进去了，成功才清空输入，失败保留让用户改。
    var pendingUrl by rememberSaveable { mutableStateOf<String?>(null) }
    // 待确认删除的来源：先弹确认框，确认后才真正移除。
    var pendingDelete by remember { mutableStateOf<PluginIndexSource?>(null) }

    LaunchedEffect(sources, error) {
        val target = pendingUrl ?: return@LaunchedEffect
        when {
            // 失败：错误文案交给输入框下方的 supportingText 展示。
            error != null -> pendingUrl = null
            // 成功：新地址已经进列表，清空输入框等下一次输入。
            sources.any { it.indexUrl == target } -> {
                input = ""
                pendingUrl = null
            }
        }
    }

    AdaptiveModalBottomSheet(
        onDismissRequest = {
            onClearError()
            onDismiss()
        },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = Spacing.lg)
                .padding(bottom = Spacing.xl)
        ) {
            Text(
                text = stringResource(R.string.plugins_source_manage_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(vertical = Spacing.md)
            )
            val inputInvalid = error == PluginSourceError.INVALID_URL || error == PluginSourceError.DUPLICATE
            val errorText = when (error) {
                PluginSourceError.INVALID_URL -> stringResource(R.string.plugins_source_invalid)
                PluginSourceError.DUPLICATE -> stringResource(R.string.plugins_source_duplicate)
                PluginSourceError.OFFICIAL_IMMUTABLE -> stringResource(R.string.plugins_source_official_locked)
                null -> null
            }
            AppTextField(
                value = input,
                onValueChange = { text ->
                    input = text
                    // 用户开始改地址就撤掉上一次的错误提示，避免旧错误一直挂在输入框下面。
                    if (error != null) onClearError()
                },
                label = stringResource(R.string.plugins_source_add_label),
                placeholder = "https://example.com/index.json",
                supportingText = {
                    Text(errorText ?: stringResource(R.string.plugins_source_add_hint))
                },
                isError = inputInvalid,
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        val text = input.trim()
                        if (text.isNotEmpty()) {
                            onClearError()
                            pendingUrl = text
                            onAddSource(text)
                        }
                    }
                ),
                colors = dialogTextFieldColors()
            )
            Spacer(modifier = Modifier.height(Spacing.md))
            Button(
                onClick = {
                    val text = input.trim()
                    if (text.isEmpty()) return@Button
                    onClearError()
                    pendingUrl = text
                    onAddSource(text)
                },
                enabled = input.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.plugins_source_add))
            }
            Spacer(modifier = Modifier.height(Spacing.lg))

            SettingsGroup {
                sources.forEachIndexed { index, source ->
                    if (index > 0) SettingsDivider()
                    SourceRow(
                        source = source,
                        onRequestDelete = if (source.official) null else ({ pendingDelete = source })
                    )
                }
            }

            // 空态：只剩官方索引时补一句引导，避免用户以为列表加载失败。
            if (sources.none { !it.official }) {
                Text(
                    text = stringResource(R.string.plugins_source_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = Spacing.xs, end = Spacing.xs, top = Spacing.sm)
                )
            }
        }
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.plugins_source_delete_confirm_title)) },
            text = { Text(stringResource(R.string.plugins_source_delete_confirm_message, target.name)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    onRemoveSource(target.indexUrl)
                }) {
                    Text(
                        text = stringResource(R.string.common_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
}

/**
 * 单个来源行：图标托盘 + 名称 / 地址两行；官方来源行尾显示官方徽标，自定义来源行尾是删除按钮。
 *
 * 尺寸沿用插件页列表行基线（托盘 t.scale(40) + Radius.sm、图标 t.scale(22)、行内 Spacing.md / Spacing.sm），
 * 不新增硬编码 dp。
 */
@Composable
private fun SourceRow(
    source: PluginIndexSource,
    onRequestDelete: (() -> Unit)?
) {
    val t = LocalUIDensityTokens.current
    val lockedDescription = stringResource(R.string.plugins_source_official_locked)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = Spacing.lg,
                end = Spacing.sm,
                top = t.listCellPaddingVertical,
                bottom = t.listCellPaddingVertical
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(t.scale(40))
                .background(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(Radius.sm)
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = FeatherIcons.Globe,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(t.scale(22))
            )
        }
        Spacer(modifier = Modifier.width(Spacing.md))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = source.name,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = source.indexUrl,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(Spacing.sm))
        if (onRequestDelete == null) {
            // 官方索引固定保留：用徽标替代删除按钮，读屏描述说明它不可删除。
            McpPill(
                text = stringResource(R.string.plugins_source_official),
                textColor = MaterialTheme.semanticColors.onInfoContainer,
                backgroundColor = MaterialTheme.semanticColors.infoContainer,
                modifier = Modifier.semantics { contentDescription = lockedDescription }
            )
        } else {
            IconButton(onClick = onRequestDelete) {
                Icon(
                    imageVector = FeatherIcons.Trash2,
                    contentDescription = stringResource(R.string.common_delete),
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(t.scale(18))
                )
            }
        }
    }
}

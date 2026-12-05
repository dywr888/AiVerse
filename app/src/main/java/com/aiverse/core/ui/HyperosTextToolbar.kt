package com.aiverse.core.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.aiverse.R
import com.aiverse.core.theme.Spacing
import compose.icons.FeatherIcons
import compose.icons.feathericons.CheckSquare
import compose.icons.feathericons.Clipboard
import compose.icons.feathericons.Copy
import compose.icons.feathericons.Image
import compose.icons.feathericons.Scissors

/** 是否小米 / 红米 / POCO 系 ROM（HyperOS / MIUI）。 */
fun isXiaomiRom(): Boolean {
    val manufacturer = (Build.MANUFACTURER + " " + Build.BRAND).lowercase()
    return listOf("xiaomi", "redmi", "poco").any { it in manufacturer }
}

/**
 * HyperOS / MIUI 上替代平台 ActionMode 的纯 Compose 文本工具栏。
 *
 * 背景（issue #466）：Compose 新旧两套文本菜单底层都走 `View.startActionMode(TYPE_FLOATING)`，
 * miuix `FloatingActionMode` 构造 `ActionView` 时在该 ROM 上抛 `ClassCastException`，异常被
 * `DecorViewStubImpl` 吞掉后，弹出的 `PopupWindow` 没有 dismiss 路径，点空白也关不掉。
 *
 * 这里实现 [TextToolbar] 但不调用任何平台 ActionMode：接住 foundation 传来的复制 / 剪切 / 粘贴 /
 * 全选回调与选区矩形，改由 [HyperosTextContextMenu] 自绘浮层展示，全程不经手 miuix。
 */
class HyperosTextToolbar : TextToolbar {

    /** 菜单是否可见。 */
    var menuVisible by mutableStateOf(false)
        private set

    /** 选区在全局坐标系中的矩形，供菜单定位使用。 */
    var anchorRect by mutableStateOf(Rect.Zero)
        private set

    private var onCopy: (() -> Unit)? = null
    private var onCut: (() -> Unit)? = null
    private var onPaste: (() -> Unit)? = null
    private var onSelectAll: (() -> Unit)? = null

    override val status: TextToolbarStatus
        get() = if (menuVisible) TextToolbarStatus.Shown else TextToolbarStatus.Hidden

    override fun showMenu(
        rect: Rect,
        onCopyRequested: (() -> Unit)?,
        onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?,
        onSelectAllRequested: (() -> Unit)?
    ) {
        anchorRect = rect
        onCopy = onCopyRequested
        onCut = onCutRequested
        onPaste = onPasteRequested
        onSelectAll = onSelectAllRequested
        menuVisible = true
    }

    override fun hide() {
        menuVisible = false
        onCopy = null
        onCut = null
        onPaste = null
        onSelectAll = null
    }

    internal fun copy() = onCopy?.invoke()
    internal fun cut() = onCut?.invoke()
    internal fun paste() = onPaste?.invoke()
    internal fun selectAll() = onSelectAll?.invoke()

    internal val canCopy: Boolean get() = onCopy != null
    internal val canCut: Boolean get() = onCut != null
    internal val canPaste: Boolean get() = onPaste != null
    internal val canSelectAll: Boolean get() = onSelectAll != null
}

/**
 * 自绘长按文本菜单。仅在 [HyperosTextToolbar.menuVisible] 时弹出，是普通 Compose 浮层，
 * 不创建平台 ActionMode / miuix 工具栏。
 *
 * @param pasteImageLabel 「粘贴图片」项文案；为 null 表示不展示该项。
 * @param onPasteImage 点击「粘贴图片」回调。
 */
@Composable
fun HyperosTextContextMenu(
    toolbar: HyperosTextToolbar,
    pasteImageLabel: String? = null,
    onPasteImage: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    if (!toolbar.menuVisible) return

    // 按选区矩形定位菜单：优先放在选区下方，下方放不下时翻到上方；水平贴齐选区左缘并夹住 parent 宽度。
    // anchorRect 与 anchorBounds 同为窗口坐标系，这里换算成相对 parent 的偏移后再交给 Popup。
    val anchor = toolbar.anchorRect
    val positionProvider = remember(anchor) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize
            ): IntOffset {
                val parentWidth = anchorBounds.width.coerceAtLeast(0)
                val maxX = (parentWidth - popupContentSize.width).coerceAtLeast(0)
                val x = (anchor.left - anchorBounds.left).toInt().coerceIn(0, maxX)
                val belowY = (anchor.bottom - anchorBounds.top).toInt()
                val aboveY = (anchor.top - anchorBounds.top).toInt() - popupContentSize.height
                val y = if (anchor.bottom + popupContentSize.height <= windowSize.height) belowY else aboveY
                return IntOffset(x, y.coerceAtLeast(0))
            }
        }
    }

    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismiss,
        // 不可聚焦：浮层不抢宿主窗口焦点，避免宿主失焦触发 foundation 反复 hide/show 菜单（#472 回环）。
        properties = PopupProperties(
            focusable = false,
            dismissOnClickOutside = false,
            dismissOnBackPress = false
        )
    ) {
        Column(
            modifier = Modifier
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
                .padding(vertical = 4.dp)
        ) {
            if (toolbar.canCopy) {
                MenuRow(FeatherIcons.Copy, stringResource(R.string.common_copy), toolbar::copy, onDismiss)
            }
            if (toolbar.canCut) {
                MenuRow(FeatherIcons.Scissors, stringResource(R.string.common_cut), toolbar::cut, onDismiss)
            }
            if (toolbar.canPaste) {
                MenuRow(FeatherIcons.Clipboard, stringResource(R.string.common_paste), toolbar::paste, onDismiss)
            }
            if (toolbar.canSelectAll) {
                MenuRow(FeatherIcons.CheckSquare, stringResource(R.string.file_browser_select_all), toolbar::selectAll, onDismiss)
            }
            if (pasteImageLabel != null && onPasteImage != null) {
                MenuRow(FeatherIcons.Image, pasteImageLabel, onPasteImage, onDismiss)
            }
        }
    }
}

@Composable
private fun MenuRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    onDismiss: () -> Unit
) {
    Row(
        modifier = Modifier
            .clickable {
                onDismiss()
                onClick()
            }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.width(16.dp)
        )
        Spacer(Modifier.width(Spacing.sm))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false
        )
    }
}

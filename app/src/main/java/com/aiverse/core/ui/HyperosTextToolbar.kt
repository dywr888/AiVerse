package com.aiverse.core.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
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

    // 直接用选区矩形（foundation 传入、窗口坐标系）定位：菜单是零尺寸占位，Popup 给出的
    // anchorBounds 不可靠，键盘收起时碰巧贴住输入框，键盘弹出 / 全屏窗口压缩后会飘位（#472）。
    val positionProvider = remember(toolbar.anchorRect) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize
            ): IntOffset {
                val anchor = toolbar.anchorRect
                val popupW = popupContentSize.width
                val popupH = popupContentSize.height

                // 水平：贴选区左缘，右缘不超出窗口、左缘不越界。
                val x = anchor.left.toInt()
                    .coerceIn(0, (windowSize.width - popupW).coerceAtLeast(0))

                // 垂直：优先放在选区上方，上方放不下再翻到下方。
                val aboveY = anchor.top.toInt() - popupH
                val belowY = anchor.bottom.toInt()
                val y = if (aboveY >= 0) aboveY else belowY
                    .coerceIn(0, (windowSize.height - popupH).coerceAtLeast(0))

                return IntOffset(x, y)
            }
        }
    }

    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismiss,
        // 不可聚焦：浮层不抢宿主窗口焦点，避免宿主失焦触发 foundation 反复 hide/show 菜单（#472 回环）。
        // 回环既已断开，这里放开点击外部关闭：点空白即收起菜单；返回键仍不拦截。
        properties = PopupProperties(
            focusable = false,
            dismissOnClickOutside = true,
            dismissOnBackPress = false
        )
    ) {
        Row(
            modifier = Modifier
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp))
                .padding(horizontal = 4.dp, vertical = 4.dp)
        ) {
            if (toolbar.canCut) {
                MenuRow(stringResource(R.string.common_cut), toolbar::cut, onDismiss)
            }
            if (toolbar.canCopy) {
                MenuRow(stringResource(R.string.common_copy), toolbar::copy, onDismiss)
            }
            if (toolbar.canPaste) {
                MenuRow(stringResource(R.string.common_paste), toolbar::paste, onDismiss)
            }
            if (toolbar.canSelectAll) {
                MenuRow(stringResource(R.string.file_browser_select_all), toolbar::selectAll, onDismiss)
            }
            if (pasteImageLabel != null && onPasteImage != null) {
                MenuRow(pasteImageLabel, onPasteImage, onDismiss)
            }
        }
    }
}

@Composable
private fun MenuRow(
    label: String,
    onClick: () -> Unit,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .clickable {
                // 先执行动作再关菜单：onDismiss -> hide() 会清空复制/剪切/粘贴/全选回调，
                // 若先 dismiss，动作回调已被置 null，等于空转（#472）。
                onClick()
                onDismiss()
            }
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false
        )
    }
}

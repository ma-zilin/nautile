package io.github.mazilin.nautile.ui.designsystem

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.mazilin.nautile.ui.theme.LocalNautileEventColors

/**
 * 纯 UI 时间轴色块渲染项（DS-04；日程与时间日志 100% 共用，零业务模型耦合）。
 *
 * @property id 唯一渲染键
 * @property item 原始业务对象（点击事件原样回传给调用方）
 * @property dayIndex 所在日列索引（0 until dates.size）
 * @property startMinute 当日起始分钟（0..1440）
 * @property endMinute 当日结束分钟（0..1440）
 * @property column 重叠分列索引（0 until totalColumns）
 * @property totalColumns 所在重叠簇总列数（>= 1）
 * @property title 主标题（日程标题或日志分类路径）
 * @property timeLabel 时间段文案（如 `08:00–09:30` 或 `08:30–计时中`）
 * @property subtitle 可选第三行信息（日程标签名 / 日志时长或运行中实时时长）
 * @property colorIndex 8 色槽索引（0..7，由 `LocalNautileEventColors` 自动规整）
 * @property contentDescription 可选无障碍朗读文案；为 null 时自动拼装完整标题、时间与副标题
 * @property testTag 可选测试标签（如 `schedule_event_1`、`log_block_1`）
 */
@Immutable
data class TimelineBlockRenderItem<T>(
    val id: Any,
    val item: T,
    val dayIndex: Int,
    val startMinute: Int,
    val endMinute: Int,
    val column: Int,
    val totalColumns: Int,
    val title: String,
    val timeLabel: String,
    val subtitle: String? = null,
    val colorIndex: Int,
    val contentDescription: String? = null,
    val testTag: String? = null,
)

/**
 * 统一时间轴色块卡片（DS-04；06_R7统一视觉与交互规格 §3.2，#15/#16/#22）。
 *
 * - 消费 `LocalNautileEventColors.current.slot(colorIndex)`，自动适配浅/深色 8 组色槽；
 * - 8dp 圆角（`MaterialTheme.shapes.small`）+ `BorderStroke(1.dp, slot.border)` 清晰外框；
 * - 左侧 3dp `slot.accent` 满高强调竖条，窄列（`< 52.dp`）自动隐藏以优先保障文字可读宽度；
 * - 内边距：`horizontal = 8.dp, vertical = 4.dp`（显示 3dp 竖条时起始偏移 10dp；compact 态 6/2dp）；
 * - 标题优先，完整时间有空间时独立显示；标签与时长留在完整描述中。
 */
@Composable
fun NautileTimelineBlock(
    title: String,
    timeLabel: String,
    colorIndex: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    contentDescription: String? = null,
    testTag: String? = null,
    nominalHeight: Dp? = null,
) {
    val slot = LocalNautileEventColors.current.slot(colorIndex)
    val secondaryColor = slot.onContainer.copy(alpha = SECONDARY_TEXT_ALPHA)
    val mergedDescription = contentDescription ?: buildString {
        append(title)
        if (timeLabel.isNotBlank()) {
            append("，")
            append(timeLabel)
        }
        if (!subtitle.isNullOrBlank()) {
            append("，")
            append(subtitle)
        }
    }

    Surface(
        modifier = modifier
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) {
                this.contentDescription = mergedDescription
                role = Role.Button
            }
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
        shape = MaterialTheme.shapes.small,
        color = slot.container,
        contentColor = slot.onContainer,
        border = BorderStroke(BLOCK_BORDER_WIDTH, slot.border),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val showAccentBar = maxWidth >= ACCENT_BAR_MIN_BLOCK_WIDTH
            val isWideBlock = maxWidth >= WIDE_BLOCK_WIDTH
            val titleStyle = MaterialTheme.typography.labelMedium
            val detailStyle = MaterialTheme.typography.labelSmall
            val measurer = rememberTextMeasurer()
            val density = LocalDensity.current
            // 常规字号的档位由真实时长决定，补足绘制高度不会多出一行信息。
            val tierHeight = if (density.fontScale <= 1f) nominalHeight ?: maxHeight else maxHeight
            val isStandard = tierHeight >= TIMELINE_STANDARD_HEIGHT_THRESHOLD
            val contentWidth = with(density) {
                constraints.maxWidth - (if (showAccentBar) STANDARD_START_WITH_ACCENT else STANDARD_HORIZONTAL_PADDING).roundToPx() -
                    STANDARD_HORIZONTAL_PADDING.roundToPx()
            }.coerceAtLeast(0)
            val contentHeight = with(density) {
                constraints.maxHeight - 2 * TIMELINE_STANDARD_VERTICAL_PADDING.roundToPx()
            }
            fun textHeight(text: String, style: TextStyle, lines: Int = 1): Int =
                measurer.measure(
                    text = text,
                    style = style,
                    maxLines = lines,
                    softWrap = lines > 1,
                    overflow = TextOverflow.Ellipsis,
                    constraints = Constraints(maxWidth = contentWidth),
                ).size.height

            val titleHeight = textHeight(title, titleStyle)
            val timeLayout = timeLabel.takeIf { it.isNotBlank() }?.let {
                measurer.measure(it, style = detailStyle, maxLines = 1, softWrap = false)
            }
            val timeHeight = timeLayout?.size?.height ?: 0
            val showTime = tierHeight >= TIMELINE_MEDIUM_HEIGHT_THRESHOLD && timeLayout != null &&
                timeLayout.size.width <= contentWidth && titleHeight + timeHeight <= contentHeight
            val subtitleStyle = detailStyle.copy(lineHeight = 14.sp)
            val denseContentHeight = with(density) {
                constraints.maxHeight - 2 * SUBTITLE_MIN_VERTICAL_PADDING.roundToPx()
            }
            val subtitleLayout = subtitle?.takeIf { showTime && isStandard && isWideBlock && it.isNotBlank() }
                ?.let { measurer.measure(it, style = subtitleStyle, maxLines = 1, softWrap = false) }
                ?.takeIf {
                    it.size.width <= contentWidth && titleHeight + timeHeight + it.size.height <= denseContentHeight
                }
            val occupiedDetailHeight = timeHeight + (subtitleLayout?.size?.height ?: 0)
            val verticalPadding = if (subtitleLayout != null && titleHeight + occupiedDetailHeight > contentHeight) {
                SUBTITLE_MIN_VERTICAL_PADDING
            } else {
                TIMELINE_STANDARD_VERTICAL_PADDING
            }
            val availableHeight = with(density) { constraints.maxHeight - 2 * verticalPadding.roundToPx() }
            val titleLines = if (showTime && isStandard && isWideBlock &&
                textHeight(title, titleStyle, lines = 2) + occupiedDetailHeight <= availableHeight
            ) 2 else 1

            if (showAccentBar) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .fillMaxHeight()
                        .width(ACCENT_BAR_WIDTH)
                        .background(slot.accent),
                )
            }

            if (!showTime) {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            start = (if (showAccentBar) COMPACT_START_WITH_ACCENT else COMPACT_HORIZONTAL_PADDING)
                                .coerceAtMost(maxWidth / 6),
                            end = COMPACT_HORIZONTAL_PADDING.coerceAtMost(maxWidth / 6),
                            top = TIMELINE_COMPACT_VERTICAL_PADDING,
                            bottom = TIMELINE_COMPACT_VERTICAL_PADDING,
                        ),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    val displayedTitle = fitCompactTitle(title, titleStyle, constraints.maxWidth, measurer)
                    Text(
                        text = displayedTitle,
                        style = titleStyle,
                        color = slot.onContainer,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.semantics { text = AnnotatedString(title) },
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            start = if (showAccentBar) STANDARD_START_WITH_ACCENT else STANDARD_HORIZONTAL_PADDING,
                            end = STANDARD_HORIZONTAL_PADDING,
                            top = verticalPadding,
                            bottom = verticalPadding,
                        ),
                ) {
                    Text(
                        text = title,
                        modifier = Modifier.width(IntrinsicSize.Max),
                        style = titleStyle,
                        color = slot.onContainer,
                        maxLines = titleLines,
                        softWrap = titleLines > 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = timeLabel,
                        modifier = Modifier.width(IntrinsicSize.Max),
                        style = detailStyle,
                        color = secondaryColor,
                        maxLines = 1,
                        softWrap = false,
                    )
                    if (subtitleLayout != null && subtitle != null) {
                        Text(
                            text = subtitle,
                            modifier = Modifier.width(IntrinsicSize.Max),
                            style = subtitleStyle,
                            color = secondaryColor,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

/** 先按实际列宽生成单行标题，避免 Android 把横向省略也标记为超过最大行数。 */
private fun fitCompactTitle(title: String, style: TextStyle, width: Int, measurer: TextMeasurer): String {
    val layout = measurer.measure(
        text = title,
        style = style,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        constraints = Constraints(maxWidth = width),
    )
    if (layout.lineCount == 0 || !layout.isLineEllipsized(0)) return title
    val visibleEnd = layout.getLineEnd(0, visibleEnd = true)
    return title.take(visibleEnd).trimEnd() + '…'
}

private const val SECONDARY_TEXT_ALPHA = 0.78f
private val BLOCK_BORDER_WIDTH = 1.dp
private val ACCENT_BAR_WIDTH = 3.dp
private val ACCENT_BAR_MIN_BLOCK_WIDTH = 52.dp
internal val WIDE_BLOCK_WIDTH = 140.dp
private val SUBTITLE_MIN_VERTICAL_PADDING = 1.dp
internal val TIMELINE_MEDIUM_HEIGHT_THRESHOLD = 30.dp
internal val TIMELINE_STANDARD_HEIGHT_THRESHOLD = 48.dp
private val STANDARD_HORIZONTAL_PADDING = 8.dp
private val STANDARD_START_WITH_ACCENT = 10.dp
internal val TIMELINE_STANDARD_VERTICAL_PADDING = 4.dp
private val COMPACT_HORIZONTAL_PADDING = 6.dp
private val COMPACT_START_WITH_ACCENT = 8.dp
internal val TIMELINE_COMPACT_VERTICAL_PADDING = 2.dp

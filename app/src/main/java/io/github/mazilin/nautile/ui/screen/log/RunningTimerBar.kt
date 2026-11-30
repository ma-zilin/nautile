package io.github.mazilin.nautile.ui.screen.log

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.mazilin.nautile.R
import io.github.mazilin.nautile.domain.model.TimeCategoryId
import io.github.mazilin.nautile.ui.theme.NautileMotion
import io.github.mazilin.nautile.ui.theme.NautileSpacing

@Composable
fun RunningTimerBarTransition(
    shown: Boolean,
    running: List<RunningTimerUi>,
    onTimerTap: (TimeCategoryId) -> Unit,
) {
    val visible = shown && running.isNotEmpty()
    var lastRunning by remember { mutableStateOf(running) }
    if (running.isNotEmpty()) SideEffect { lastRunning = running }
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(NautileMotion.ContainerExpand, expandFrom = Alignment.Bottom) +
            fadeIn(NautileMotion.StandardEffects),
        exit = shrinkVertically(NautileMotion.ContainerExpand, shrinkTowards = Alignment.Bottom) +
            fadeOut(NautileMotion.StandardEffects),
        label = "日志计时条",
    ) {
        RunningTimerBar(running.ifEmpty { lastRunning }, { if (visible) onTimerTap(it) })
    }
}

/**
 * 导航上方同宽计时条（05 §2.7/§3.4；AC-T-22/23）。
 *
 * - 与导航同宽，常规字号下 320dp 可容纳三个等宽计时格，其余横向滚动；
 * - 分类名可省略，时长独占一行；点按整格结束并保存；运行中不用无限动画（MOT-13）；
 * - 显隐由宿主控制：导航隐藏、键盘打开、覆盖层/全屏子页时整块隐藏，但不结束计时。
 */
@Composable
fun RunningTimerBar(
    running: List<RunningTimerUi>,
    onTimerTap: (TimeCategoryId) -> Unit,
    modifier: Modifier = Modifier,
) {
    val elapsedStyle = MaterialTheme.typography.labelMedium
    val density = LocalDensity.current
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("log_running_timer_bar"),
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        BoxWithConstraints(
            modifier = Modifier.heightIn(min = 48.dp).padding(horizontal = NautileSpacing.space2),
            contentAlignment = Alignment.Center,
        ) {
            val timerWidth = with(density) {
                // 以像素向下取整，避免三个等宽格各自取整后裁掉第三格末端。
                val gapPx = NautileSpacing.space2.roundToPx()
                val threeUpWidth = ((constraints.maxWidth - 2 * gapPx) / 3).toDp()
                // 大字号优先给时长留空间，超出首屏的计时格仍可横滑。
                val minimumWidth = elapsedStyle.fontSize.toDp() * 6 + NautileSpacing.space1 * 2
                maxOf(threeUpWidth, minimumWidth).coerceAtMost(maxWidth)
            }
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(NautileSpacing.space2),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(running, key = { it.logId.value }) { timer ->
                    val name = if (timer.parentName != null) {
                        "${timer.parentName} / ${timer.categoryName}"
                    } else {
                        timer.categoryName
                    }
                    val elapsed = formatElapsedText(timer.elapsed)
                    Column(
                        modifier = Modifier
                            .width(timerWidth)
                            .clip(MaterialTheme.shapes.small)
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .clickable { onTimerTap(timer.categoryId) }
                            .padding(NautileSpacing.space1)
                            // 合并子语义为“分类，已用，点按结束”，并保留整块点击动作（§1.3）。
                            .semantics(mergeDescendants = true) {
                                contentDescription = "$name，已用 $elapsed，点按结束"
                            }
                            .testTag("running_timer_${timer.categoryId.value}"),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(NautileSpacing.space1),
                        ) {
                            Text(
                                text = name,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                            // 结束图标的操作语义由整格提供。
                            Icon(
                                painter = painterResource(R.drawable.ic_stop),
                                modifier = Modifier.size(NautileSpacing.space4),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                        Text(
                            text = elapsed,
                            modifier = Modifier.width(IntrinsicSize.Max),
                            maxLines = 1,
                            softWrap = false,
                            style = elapsedStyle,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }
        }
    }
}

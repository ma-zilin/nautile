package io.github.mazilin.nautile.ui.designsystem

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animate
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import io.github.mazilin.nautile.R
import io.github.mazilin.nautile.ui.theme.NautileMotion
import io.github.mazilin.nautile.ui.theme.NautileSheetMetrics
import io.github.mazilin.nautile.ui.theme.NautileSpacing
import io.github.mazilin.nautile.ui.theme.NautileStates
import kotlin.math.abs
import kotlin.math.max
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * 面板下拉阈值与拖拽常量（MOT-08、SPC-08）。
 *
 * 阈值只在此处定义，三个面板与设计系统共用：
 * 位移 ≥ max(25% 面板高度, 96dp) 或速度 > 800dp/s 时提交关闭。
 * 不改动条目滑动 72dp、空白右滑 48dp、清单边界 64dp（MOT-11/NO-10）。
 */
internal object SheetDragMetrics {
    /** 位移阈值下限：96dp（MOT-08）。 */
    val MIN_THRESHOLD_DP = 96.dp

    /** 位移阈值 = 面板高度 × 25%。 */
    const val HEIGHT_FRACTION = 0.25f

    /** 速度提交阈值：800dp/s。 */
    const val VELOCITY_DP_PER_SEC = 800f

    val UPWARD_STRETCH_LIMIT = NautileSpacing.space3
    const val UPWARD_RESISTANCE = 0.20f
}

/**
 * 面板内文本输入区登记（CMP-46、T-088）。
 *
 * 记录输入框的聚焦状态与在根窗口中的边界，供下拉关闭判定排除“输入框聚焦”与
 * “手势起手在输入框内”两种情况，避免拖动光标/选择文本时误关面板。
 * 只存 UI 瞬时状态，不参与业务与持久化。
 */
@Stable
class SheetInputExclusion {

    private val focused = mutableStateMapOf<String, Boolean>()
    private val bounds = mutableStateMapOf<String, Rect>()

    /** 更新某输入框的聚焦状态；key 在同一面板内唯一。 */
    fun updateFocus(key: String, isFocused: Boolean) {
        focused[key] = isFocused
    }

    /** 更新某输入框在根窗口中的边界。 */
    fun updateBounds(key: String, rect: Rect) {
        bounds[key] = rect
    }

    /** 面板关闭时清空，避免下次打开沿用失效的焦点/边界。 */
    fun clear() {
        focused.clear()
        bounds.clear()
    }

    /** 是否有输入框处于聚焦状态。 */
    fun isActive(): Boolean = focused.values.any { it }

    /** 点（根窗口坐标）是否落在任一输入框内。 */
    fun contains(pointInRoot: Offset): Boolean =
        bounds.values.any { it.contains(pointInRoot) }
}

/** 把文本输入框登记到 [SheetInputExclusion]；直接贴在输入框外层 Modifier 上。 */
fun Modifier.sheetInputArea(exclusion: SheetInputExclusion, key: String): Modifier = this
    .onFocusChanged { exclusion.updateFocus(key, it.isFocused) }
    .onGloballyPositioned { exclusion.updateBounds(key, it.boundsInRoot()) }

/** 面板顶部 28dp 圆角、底角 0（SHP-02、CMP-17）；拖动与回弹中不做 shape morph（MOT-12）。 */
@Composable
internal fun nautileSheetShape(): Shape = MaterialTheme.shapes.extraLarge.copy(
    bottomStart = CornerSize(0.dp),
    bottomEnd = CornerSize(0.dp),
)

/**
 * 面板底部 inset 唯一消费点（SPC-08、CMP-17）。
 *
 * 取键盘与导航栏底部的较大者：键盘弹出时面板贴键盘，隐藏时留出导航栏；
 * 宿主不再额外加 inset，避免重复计算。左右 24dp、顶部 8dp、底部 24dp 由面板内容自行设置。
 *
 * 依赖宿主 Activity 使用 `windowSoftInputMode=adjustResize`：若为 adjustPan，
 * 窗口会被整体平移并与本 inset 叠加，出现双倍留白（G4 缺陷）。
 */
@Composable
internal fun nautileSheetBottomInsets(): WindowInsets =
    WindowInsets.ime.union(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))

/** 位移提交阈值（px）：max(25% 面板高度, 96dp)（MOT-08.3）。 */
internal fun SheetMotion.commitThresholdPx(density: Density): Float {
    val minThreshold = with(density) { SheetDragMetrics.MIN_THRESHOLD_DP.toPx() }
    return max(minThreshold, sheetHeightPx * SheetDragMetrics.HEIGHT_FRACTION)
}

/** 松手提交判定：位移超阈值或速度超 800dp/s（MOT-08.3）。 */
internal fun SheetMotion.shouldCommit(
    density: Density,
    displacementPx: Float,
    velocityPxPerSec: Float,
): Boolean {
    val velocityThreshold = with(density) {
        SheetDragMetrics.VELOCITY_DP_PER_SEC.dp.toPx()
    }
    return displacementPx >= commitThresholdPx(density) || velocityPxPerSec > velocityThreshold
}

/** 遮罩透明度随拖拽进度 1:1 联动（MOT-08.3）：位移越大越淡，最高 [NautileStates.SCRIM_ALPHA]。 */
internal fun SheetMotion.dragScrimFactor(): Float =
    if (sheetHeightPx <= 0f) {
        1f
    } else {
        (1f - dragOffsetPx / sheetHeightPx).coerceIn(0f, 1f)
    }

/**
 * 面板/详情共用的下拉手势（MOT-08、MOT-10、T-088）。
 *
 * - 拖动位移直接跟手，不经过动画；拖动开始即接管进行中的进入/回弹；
 * - 只在向下超过 touchSlop 后才接管；松手按 [SheetMotion.shouldCommit] 判定；
 * - [canStart] 为 false 时（如内容仍可滚动）让出，交由 nestedScroll/滚动处理；
 * - [isExcluded] 为 true 时整段手势不参与下拉（输入框聚焦或起点在输入框内）；
 * - 未提交用 [NautileMotion.BoundaryRebound]；提交关闭用 [NautileMotion.StandardEffects]
 *   （宿主阻止关闭时顺势回到原位并显示错误）。
 *
 * @param pass 祖先观察用 [PointerEventPass.Initial]；拖拽柄用 Main。
 */
internal fun Modifier.nautileSheetPullDown(
    motion: SheetMotion,
    visible: () -> Boolean,
    scope: CoroutineScope,
    onCommitClose: () -> Unit,
    pass: PointerEventPass = PointerEventPass.Main,
    canStart: () -> Boolean = { true },
    canStretch: () -> Boolean = { false },
    isExcluded: (Offset) -> Boolean = { false },
): Modifier = pointerInput(motion, pass) {
    val velocityTracker = VelocityTracker()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = pass)
        if (!visible() || isExcluded(down.position)) {
            return@awaitEachGesture
        }
        velocityTracker.resetTracking()
        velocityTracker.addPosition(down.uptimeMillis, down.position)
        var started = false
        var stretching = false
        var resolved = false
        var lastY = down.position.y
        var previousY = down.position.y
        var displacement = 0f
        while (true) {
            val event = awaitPointerEvent(pass)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            velocityTracker.addPosition(change.uptimeMillis, change.position)
            val totalDy = change.position.y - down.position.y
            if (!started && abs(totalDy) >= viewConfiguration.touchSlop) {
                stretching = totalDy < 0f && change.position.y < previousY &&
                    abs(totalDy) > abs(change.position.x - down.position.x) &&
                    motion.reveal.value >= 1f && canStretch()
                started = stretching || (totalDy > 0f && canStart())
                if (stretching) {
                    // 正文可能在本次手势中滚动过，仅从触底后的手指位移开始拉伸。
                    lastY = previousY
                } else if (started) {
                    // 拖动开始即接管进入动画，把当前隐藏量折算为拖拽位移，衔接处不跳变。
                    scope.launch { motion.takeOver() }
                }
            }
            if (started) {
                val dy = change.position.y - lastY
                lastY = change.position.y
                displacement += dy
                if (stretching) motion.stretchBy(dy, SheetDragMetrics.UPWARD_STRETCH_LIMIT.toPx())
                else motion.dragBy(dy)
                // 消费位移，避免同一手势再被点击/滚动识别为其它操作。
                change.consume()
            }
            previousY = change.position.y
            if (!change.pressed) {
                if (started) {
                    resolved = true
                    val velocityY = velocityTracker.calculateVelocity().y
                    if (stretching) {
                        motion.reboundStretch(scope)
                    } else if (motion.shouldCommit(this, displacement, velocityY)) {
                        onCommitClose()
                        motion.settle(scope, 0f, NautileMotion.StandardEffects)
                    } else {
                        motion.settle(scope, 0f, NautileMotion.BoundaryRebound)
                    }
                }
                break
            }
        }
        if (started && !resolved) {
            // 手势被系统取消等异常路径：未结算时回弹。
            if (stretching) motion.reboundStretch(scope)
            else if (motion.dragOffsetPx > 0f) motion.settle(scope, 0f, NautileMotion.BoundaryRebound)
        }
    }
}

/**
 * 底部面板结构（DS-05；设计 §7.5 CMP-15/16/17/19、SPC-08；05 §6.3 CMP-46；06 §1.2/§7.2）。
 *
 * 遮罩 32%、surfaceContainerLow 底、顶部 28dp 圆角（底角 0）、22dp 拖拽柄区；
 * 默认内容内边距左右 24dp、顶部 8dp、底部 24dp + 导航栏/IME inset（只在此处消费一次）。
 * 内容容器内置 `animateContentSize(NautileMotion.ContainerExpand)`，确保切 Tab、切换日期/时间子视图、
 * 展开子列表或显示内联错误时高度平滑过渡而不跳变（#21）。
 * 进入/退出/下拉/回弹按 MOT-08，退出动效结束后才回调 [onDismissed]。
 *
 * 下拉关闭同时覆盖拖拽柄与内容区：内容可滚动时到顶继续下拉由嵌套滚动接管；
 * 内容不可滚动时由祖先 Initial pass 观察起手；[pullDownInputExclusion] 排除输入框
 * 聚焦与起手在输入框内的手势（T-088），避免拖动光标/选择文本时误关面板。
 *
 * @param contentScrollState 内容区的滚动状态；内容不可滚动时传 null。
 * @param pullDownInputExclusion 面板内文本输入区登记；无输入框时传 null。
 * @param contentPadding 内容区自定义内边距（如切入日历子视图时可缩小水平边距防 360dp 挤压）。
 * @param pullDownEnabled 是否允许下拉关闭（如日期/时间子视图展开时传 false 防止误关）。
 * @param header 固定在正文上方的标题或标签栏。
 * @param footer 固定在正文下方的业务操作。
 * @param overlayContent 挂接于面板同级根容器上层的浮层插槽（如无遮罩属性菜单）。
 */
@Composable
fun NautileBottomSheet(
    visible: Boolean,
    onDismissRequest: () -> Unit,
    canDismiss: () -> Boolean,
    onDismissed: () -> Unit,
    modifier: Modifier = Modifier,
    contentModifier: Modifier = Modifier,
    contentScrollState: ScrollState? = null,
    pullDownInputExclusion: SheetInputExclusion? = null,
    contentPadding: PaddingValues = PaddingValues(
        start = NautileSpacing.space6,
        end = NautileSpacing.space6,
        top = NautileSpacing.space2,
        bottom = NautileSpacing.space6,
    ),
    pullDownEnabled: Boolean = true,
    overlayContent: @Composable BoxScope.() -> Unit = {},
    header: (@Composable ColumnScope.() -> Unit)? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val motion = rememberSheetMotion(visible = visible, onExitFinished = onDismissed)
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val currentOnDismissRequest by rememberUpdatedState(onDismissRequest)
    val currentCanDismiss by rememberUpdatedState(canDismiss)
    val currentVisible by rememberUpdatedState(visible)
    val currentExclusion by rememberUpdatedState(pullDownInputExclusion)
    val currentPullDownEnabled by rememberUpdatedState(pullDownEnabled)
    if (!motion.rendered) return

    val sheetShape = nautileSheetShape()

    var rootOrigin by remember { mutableStateOf(Offset.Zero) }
    var sheetBounds by remember { mutableStateOf<Rect?>(null) }
    var handleBounds by remember { mutableStateOf<Rect?>(null) }
    // 起手是否被输入/禁用排除：祖先 Initial pass 在按下时记录，供内容区嵌套滚动复用（T-088）。
    val pointerDownExcluded = remember { mutableStateOf(false) }
    // 起手是否在面板 Surface 外（遮罩区）：遮罩不在嵌套滚动子树内，始终交由祖先处理下拉。
    val pointerDownOutsideSheet = remember { mutableStateOf(false) }
    // 内容区到顶后的累计下拉位移，用于松手时判定提交或回弹。
    val contentPull = remember { mutableFloatStateOf(0f) }

    val contentConnection = remember(motion, contentScrollState, density) {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                // 内容先滚动；到顶继续下拉才累计并拖动面板（MOT-08.3）。
                if (!currentPullDownEnabled ||
                    currentExclusion?.isActive() == true ||
                    pointerDownExcluded.value ||
                    pointerDownOutsideSheet.value ||
                    source != NestedScrollSource.UserInput ||
                    available.y <= 0f ||
                    contentScrollState?.canScrollBackward == true
                ) {
                    return Offset.Zero
                }
                if (contentPull.floatValue == 0f) {
                    scope.launch { motion.takeOver() }
                }
                contentPull.floatValue += available.y
                if (currentVisible) motion.dragBy(available.y)
                return Offset(0f, available.y)
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (currentVisible &&
                    currentPullDownEnabled &&
                    !pointerDownExcluded.value &&
                    currentExclusion?.isActive() != true &&
                    contentPull.floatValue > 0f
                ) {
                    if (motion.shouldCommit(density, contentPull.floatValue, available.y)) {
                        currentOnDismissRequest()
                        motion.settle(scope, 0f, NautileMotion.StandardEffects)
                    } else {
                        motion.settle(scope, 0f, NautileMotion.BoundaryRebound)
                    }
                }
                contentPull.floatValue = 0f
                return Velocity.Zero
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { rootOrigin = it.positionInRoot() }
            // 祖先 Initial pass 观察起手：无滚动状态、内容不可滚动或起手位于遮罩区时由祖先拖拽，
            // 避免与可滚内容区的 nestedScroll 重复累加；拖拽柄由自身手势处理。
            .nautileSheetPullDown(
                motion = motion,
                visible = { currentVisible },
                scope = scope,
                onCommitClose = { currentOnDismissRequest() },
                pass = PointerEventPass.Initial,
                canStart = {
                    currentPullDownEnabled && (
                        contentScrollState == null ||
                            pointerDownOutsideSheet.value ||
                            (!contentScrollState.canScrollBackward && !contentScrollState.canScrollForward)
                        )
                },
                canStretch = {
                    !pointerDownOutsideSheet.value && contentScrollState?.canScrollForward != true
                },
                isExcluded = { point ->
                    val inRoot = point + rootOrigin
                    pointerDownOutsideSheet.value = sheetBounds?.contains(inRoot) != true
                    val inInput = currentExclusion?.let { it.isActive() || it.contains(inRoot) } == true
                    val onHandle = handleBounds?.contains(inRoot) == true
                    pointerDownExcluded.value = !currentPullDownEnabled || inInput || onHandle
                    inInput || onHandle
                },
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = motion.scrim.value * motion.dragScrimFactor() }
                .background(
                    MaterialTheme.colorScheme.scrim.copy(alpha = NautileStates.SCRIM_ALPHA),
                )
                // 遮罩点按关闭：按 touchSlop 严格隔离点按与拖动（T-088 / MOT-08），
                // 避免输入框聚焦或未达阈值拖动松手被误判为点按遮罩关闭面板。
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = true)
                        var dragged = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!dragged &&
                                (change.isConsumed ||
                                    (change.position - down.position).getDistance() >=
                                    viewConfiguration.touchSlop)
                            ) {
                                dragged = true
                            }
                            if (dragged) {
                                change.consume()
                            }
                            if (!change.pressed) {
                                // canDismiss=false 时（如无效字段）不关闭，也不播退出。
                                if (!dragged && currentVisible && currentCanDismiss()) {
                                    currentOnDismissRequest()
                                }
                                break
                            }
                        }
                    }
                },
        )
        Surface(
            modifier = modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .windowInsetsPadding(nautileSheetBottomInsets())
                .onGloballyPositioned { sheetBounds = it.boundsInRoot() }
                .onSizeChanged { motion.sheetHeightPx = it.height.toFloat() }
                .graphicsLayer {
                    // 面板从自身高度滑入/滑出；28dp 圆角固定，不做 shape morph（MOT-08、MOT-12）。
                    translationY = (1f - motion.reveal.value) * size.height + motion.dragOffsetPx
                    transformOrigin = TransformOrigin(0.5f, 1f)
                    if (size.height > 0f) scaleY = 1f + motion.stretchOffsetPx / size.height
                },
            shape = sheetShape,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(NautileSheetMetrics.HANDLE_AREA_DP)
                        .onGloballyPositioned { handleBounds = it.boundsInRoot() }
                        .nautileSheetPullDown(
                            motion = motion,
                            visible = { currentVisible },
                            scope = scope,
                            onCommitClose = { currentOnDismissRequest() },
                            canStart = { currentPullDownEnabled },
                            canStretch = { true },
                            isExcluded = { currentExclusion?.isActive() == true },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .width(NautileSheetMetrics.HANDLE_WIDTH_DP)
                            .height(NautileSheetMetrics.HANDLE_HEIGHT_DP)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.onSurfaceVariant),
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateContentSize(animationSpec = NautileMotion.ContainerExpand)
                        .padding(contentPadding),
                ) {
                    header?.invoke(this)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(if (contentScrollState != null) Modifier.weight(1f, fill = false) else Modifier)
                            .nestedScroll(contentConnection)
                            .then(contentModifier),
                        content = content,
                    )
                    footer?.invoke(this)
                }
            }
        }
        overlayContent()
    }
}

/**
 * 底部面板统一标题行（DS-05；06_R7统一视觉与交互规格 §1.2）。
 *
 * 标题使用 `titleMedium` + `heading()` 语义；可选左侧前导槽 [leading] 与右侧关闭按钮 [onClose]。
 */
@Composable
fun NautileSheetHeader(
    title: String,
    modifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null,
    closeContentDescription: String = "关闭",
    closeTestTag: String? = null,
    leading: (@Composable RowScope.() -> Unit)? = null,
    titleTestTag: String? = null,
    closeEnabled: Boolean = true,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = NautileSpacing.space12),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NautileSpacing.space1),
    ) {
        if (leading != null) {
            leading()
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() }
                .then(if (titleTestTag != null) Modifier.testTag(titleTestTag) else Modifier),
        )
        if (onClose != null) {
            NautileIconButton(
                iconRes = R.drawable.ic_close,
                contentDescription = closeContentDescription,
                onClick = onClose,
                enabled = closeEnabled,
                testTag = closeTestTag,
            )
        }
    }
}

/**
 * 底部面板统一底部操作行（DS-05；06_R7统一视觉与交互规格 §1.2、§4.4、§5.1）。
 *
 * 支持仅右侧按钮（`[取消][创建]` 或 `[删除日程]`）与双侧布局（左侧危险/辅助动作 + 右侧次/主操作）。
 */
@Composable
fun NautileSheetFooter(
    modifier: Modifier = Modifier,
    showDivider: Boolean = true,
    leading: (@Composable RowScope.() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        if (showDivider) {
            Spacer(modifier = Modifier.height(NautileSpacing.space4))
            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
            )
            Spacer(modifier = Modifier.height(NautileSpacing.space3))
        } else {
            Spacer(modifier = Modifier.height(NautileSpacing.space2))
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(NautileSpacing.space2),
        ) {
            if (leading != null) {
                leading()
            }
            Spacer(modifier = Modifier.weight(1f))
            trailing()
        }
    }
}

/**
 * 统一危险 / 普通二次确认弹窗（DS-05；06_R7统一视觉与交互规格 §0.1、§7.1 L3）。
 *
 * 危险操作（[destructive] = true）时确认按钮采用 `error` 色 `TextButton`，严禁占主按钮位；
 * 单按钮守卫提示（如“知道了”）可将 [dismissText] 传 null。
 */
@Composable
fun NautileConfirmDialog(
    visible: Boolean,
    title: String,
    message: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    dismissText: String? = "取消",
    destructive: Boolean = false,
    confirmTestTag: String? = null,
    dismissTestTag: String? = null,
    dialogTestTag: String? = null,
) {
    if (!visible) return
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier.then(
            if (dialogTestTag != null) Modifier.testTag(dialogTestTag) else Modifier,
        ),
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = if (confirmTestTag != null) Modifier.testTag(confirmTestTag) else Modifier,
            ) {
                Text(
                    text = confirmText,
                    color = if (destructive) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                )
            }
        },
        dismissButton = dismissText?.let { label ->
            {
                TextButton(
                    onClick = onDismiss,
                    modifier = if (dismissTestTag != null) {
                        Modifier.testTag(dismissTestTag)
                    } else {
                        Modifier
                    },
                ) {
                    Text(label)
                }
            }
        },
    )
}

/**
 * 面板/详情进出的共享状态机（MOT-08、MOT-10）。
 *
 * - [reveal] 1 = 完全打开、0 = 完全移出，进入/退出用 [NautileMotion.Expressive]；
 * - [scrim] 遮罩透明度比例，用 [NautileMotion.StandardEffects]；
 * - [dragOffsetPx] 手势期间的直接位移，跟随手指不经动画；松手才回弹/提交；
 * - [rendered] 退出动效结束后置 false，宿主据此移除节点。
 *
 * 状态放在 `remember` 中，动画只在 [visible] 变化时启动，不会因重组从头重播。
 */
@Stable
internal class SheetMotion internal constructor(
    val reveal: Animatable<Float, AnimationVector1D>,
    val scrim: Animatable<Float, AnimationVector1D>,
) {
    var dragOffsetPx by mutableFloatStateOf(0f)
    var stretchOffsetPx by mutableFloatStateOf(0f)
        private set
    private var stretchRebound: Job? = null
    var rendered by mutableStateOf(true)

    /** 面板自身高度（px），由面板 onSizeChanged 写入，不需要参与组合。 */
    var sheetHeightPx = 0f
    internal var settleJob: Job? = null

    /** 拖动开始即接管进行中的进入动画，把当前隐藏量折算成拖拽位移，衔接处不跳变。 */
    suspend fun takeOver() {
        settleJob?.cancel()
        settleJob = null
        resetStretch()
        reveal.stop()
        scrim.stop()
        if (sheetHeightPx > 0f && reveal.value < 1f) {
            dragOffsetPx = (1f - reveal.value) * sheetHeightPx
            reveal.snapTo(1f)
        }
        scrim.snapTo(1f)
    }

    /** 手势期间直接赋值：跟手 1:1，向下拉出、向上回推，均不经过动画。 */
    fun dragBy(dy: Float) {
        val max = if (sheetHeightPx > 0f) sheetHeightPx else Float.MAX_VALUE
        dragOffsetPx = (dragOffsetPx + dy).coerceIn(0f, max)
    }

    fun stretchBy(dy: Float, limitPx: Float) {
        stretchRebound?.cancel()
        stretchOffsetPx = (stretchOffsetPx - dy * SheetDragMetrics.UPWARD_RESISTANCE).coerceIn(0f, limitPx)
    }

    fun reboundStretch(scope: CoroutineScope) {
        stretchRebound?.cancel()
        stretchRebound = scope.launch {
            animate(stretchOffsetPx, 0f, animationSpec = NautileMotion.BoundaryRebound) { value, _ ->
                stretchOffsetPx = value
            }
            stretchOffsetPx = 0f
        }
    }

    fun resetStretch() {
        stretchRebound?.cancel()
        stretchOffsetPx = 0f
    }

    /** 松手后回弹：未超阈值用 BoundaryRebound；提交被无效字段阻止时用 StandardEffects。 */
    fun settle(scope: CoroutineScope, target: Float, spec: AnimationSpec<Float>) {
        settleJob?.cancel()
        settleJob = scope.launch {
            val start = dragOffsetPx
            animate(start, target, animationSpec = spec) { value, _ -> dragOffsetPx = value }
        }
    }
}

/**
 * 创建并驱动面板进出场动效（MOT-08）。
 *
 * 初次组合即播放入场；[visible] 变为 false 时先播退出，结束后置 [SheetMotion.rendered] = false
 * 并回调 [onExitFinished]；中途反向时从当前值重定向，不回到起点重播（MOT-10）。
 */
@Composable
internal fun rememberSheetMotion(
    visible: Boolean,
    onExitFinished: () -> Unit,
): SheetMotion {
    val motion = remember { SheetMotion(Animatable(0f), Animatable(0f)) }
    val latestOnExitFinished by rememberUpdatedState(onExitFinished)
    LaunchedEffect(visible) {
        motion.resetStretch()
        if (visible) {
            motion.rendered = true
            motion.dragOffsetPx = 0f
            coroutineScope {
                launch { motion.reveal.animateTo(1f, NautileMotion.Expressive) }
                launch { motion.scrim.animateTo(1f, NautileMotion.StandardEffects) }
            }
        } else {
            motion.settleJob?.cancel()
            motion.settleJob = null
            val height = motion.sheetHeightPx
            if (height > 0f && motion.dragOffsetPx > 0f) {
                // 拖动中提交关闭：把剩余拖拽位移折算为 reveal 起点，避免跳变。
                motion.reveal.snapTo(
                    (1f - motion.dragOffsetPx / height).coerceIn(0f, 1f),
                )
            }
            motion.dragOffsetPx = 0f
            coroutineScope {
                launch { motion.reveal.animateTo(0f, NautileMotion.Expressive) }
                launch { motion.scrim.animateTo(0f, NautileMotion.StandardEffects) }
            }
            motion.rendered = false
            latestOnExitFinished()
        }
    }
    return motion
}

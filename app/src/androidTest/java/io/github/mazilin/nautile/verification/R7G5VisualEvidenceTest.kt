package io.github.mazilin.nautile.verification

import android.content.ContentValues
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Environment
import android.provider.MediaStore
import android.view.WindowInsets
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.mazilin.nautile.MainActivity
import io.github.mazilin.nautile.NautileApp
import io.github.mazilin.nautile.domain.model.GtdPosition
import io.github.mazilin.nautile.domain.model.ScheduleEvent
import io.github.mazilin.nautile.domain.model.ScheduleId
import io.github.mazilin.nautile.domain.model.ScheduleSource
import io.github.mazilin.nautile.domain.model.ScheduleTag
import io.github.mazilin.nautile.domain.model.ScheduleTagId
import io.github.mazilin.nautile.domain.model.Task
import io.github.mazilin.nautile.domain.model.TaskId
import io.github.mazilin.nautile.domain.model.TimeCategoryId
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** 在真实 Activity 中采集截图。宿主设置实际系统主题与字号，测试只写入并移除自己的数据。 */
@RunWith(AndroidJUnit4::class)
class R7G5VisualEvidenceTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val instrument = InstrumentationRegistry.getInstrumentation()
    private val container get() = (instrument.targetContext.applicationContext as NautileApp).container
    private val arguments = InstrumentationRegistry.getArguments()
    private val profile = arguments.getString("r7g5Profile")
    private val evidenceRound = arguments.getString("r7g5Round", "r2")
    private val tasks = mutableListOf<TaskId>()
    private val events = mutableListOf<ScheduleId>()
    private val categories = mutableListOf<TimeCategoryId>()
    private val logs = mutableListOf<io.github.mazilin.nautile.domain.model.TimeLogId>()
    private var tag: ScheduleTagId? = null
    private lateinit var expectedRunningRange: String
    private lateinit var expectedScheduleRange: String

    private fun seed() = runBlocking {
        val now = container.clock.now()
        val day = now.atZone(ZoneId.systemDefault()).toLocalDate()
        tasks += container.taskRepository.insert(Task(TaskId(0), "整理阅读笔记和下一步研究计划", position = GtdPosition.INBOX,
            dueDate = day, createdAt = now, updatedAt = now))
        val fixtureTag = container.scheduleRepository.insertTag(ScheduleTag(ScheduleTagId(0), "取证工作", null, 9), now)
        tag = fixtureTag
        val titles = listOf("项目讨论", "短时复盘", "课程阅读")
        val starts = listOf(now.minusSeconds(3_600), now.minusSeconds(600), now.minusSeconds(300))
        val lengths = listOf(3_000L, 300L, 2_700L)
        val timeFormatter = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())
        val firstStart = starts.first()
        expectedScheduleRange = "${timeFormatter.format(firstStart)}–${timeFormatter.format(firstStart.plusSeconds(lengths.first()))}"
        titles.forEachIndexed { index, title ->
            events += container.scheduleRepository.insert(ScheduleEvent(
                id = ScheduleId(0), title = title, note = null, startAt = starts[index], endAt = starts[index].plusSeconds(lengths[index]),
                source = ScheduleSource.MANUAL, tagId = fixtureTag, seriesId = null, originalStartAt = null,
                createdAt = now, updatedAt = now, colorIndex = index,
            ))
        }
        val study = LogG4.seedCategory(container.timeCategoryRepository, "取证学习", now)
        categories += study
        val notes = LogG4.seedCategory(container.timeCategoryRepository, "阅读笔记", now, study)
        categories += notes
        val work = LogG4.seedCategory(container.timeCategoryRepository, "取证计时", now)
        categories += work
        logs += LogG4.seedLog(container.timeLogRepository, notes, now.minusSeconds(3_600), now.minusSeconds(900))
        val runningStart = now.minusSeconds(2_100)
        val startedAt = DateTimeFormatter.ofPattern("HH:mm").format(runningStart.atZone(ZoneId.systemDefault()))
        expectedRunningRange = "$startedAt–计时中"
        logs += LogG4.seedLog(container.timeLogRepository, work, runningStart, null)
    }

    @After
    fun removeFixtures() = runBlocking {
        logs.forEach { container.timeLogRepository.delete(it) }
        categories.asReversed().forEach { container.timeCategoryRepository.deleteIfUnused(it) }
        events.forEach { container.scheduleRepository.delete(it) }
        tag?.let { container.scheduleRepository.deleteTagAndDetachEvents(it, container.clock.now()) }
        tasks.forEach { container.taskRepository.delete(it) }
    }

    private fun visible(tag: String) {
        compose.waitUntil(15_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().size == 1 }
        compose.onNodeWithTag(tag).assertIsDisplayed()
    }

    private fun click(tag: String) {
        visible(tag)
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun assertHoursFitOnOneLine(prefix: String) {
        val displayed = (0..23).map { hour ->
            val label = "%02d:00".format(java.util.Locale.ROOT, hour)
            label to compose.onNode(
                hasText(label) and hasAnyAncestor(hasTestTag("${prefix}_hour_row_$hour")),
                useUnmergedTree = true,
            )
        }.filter { (_, node) -> node.isDisplayed() }
        assertTrue("$prefix 可见整点不足，无法验证 200% 字号", displayed.size >= 3)
        displayed.forEach { (label, node) ->
            val results = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            val layout = results.single()
            assertEquals("$prefix $label 必须单行显示", 1, layout.lineCount)
            assertTrue("$prefix $label 必须完整显示", !layout.hasVisualOverflow && !layout.isLineEllipsized(0))
        }
    }

    private fun assertShortEventSeparatesFromNext(view: String) {
        val shortTag = "schedule_event_${events[1].value}"
        val nextTag = "schedule_event_${events[2].value}"
        visible(shortTag)
        visible(nextTag)
        val short = compose.onNodeWithTag(shortTag).getUnclippedBoundsInRoot()
        val next = compose.onNodeWithTag(nextTag).getUnclippedBoundsInRoot()
        assertTrue("$view 短事件的显示区域不得被相邻事件覆盖。短块=$short，相邻块=$next",
            short.right <= next.left || next.right <= short.left || short.bottom <= next.top || next.bottom <= short.top)
        val title = compose.onNode(hasText("短时复盘") and hasAnyAncestor(hasTestTag(shortTag)), useUnmergedTree = true)
        title.assertIsDisplayed()
        val results = mutableListOf<TextLayoutResult>()
        title.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val layout = results.single()
        assertEquals("$view 短事件标题必须单行显示", 1, layout.lineCount)
        assertTrue("$view 短事件标题不能在行高方向裁切", !layout.didOverflowHeight && layout.getLineBottom(0) <= layout.size.height)
        if (view == "日") assertTrue("日视图应完整显示短事件标题", !layout.isLineEllipsized(0))
    }

    /** 检查正确色块内实际渲染的整行，避免只命中合并后供无障碍朗读的文本。 */
    private fun assertBlockTextFullyVisible(blockTag: String, expected: String) {
        visible(blockTag)
        val textNode = compose.onNode(
            hasText(expected) and hasAnyAncestor(hasTestTag(blockTag)),
            useUnmergedTree = true,
        )
        textNode.assertIsDisplayed()
        val blockBounds = compose.onNodeWithTag(blockTag).getUnclippedBoundsInRoot()
        val textBounds = textNode.getUnclippedBoundsInRoot()
        assertTrue(
            "$blockTag 的「$expected」必须位于色块内。文字=$textBounds，色块=$blockBounds",
            textBounds.left >= blockBounds.left && textBounds.right <= blockBounds.right &&
                textBounds.top >= blockBounds.top && textBounds.bottom <= blockBounds.bottom,
        )
        val results = mutableListOf<TextLayoutResult>()
        textNode.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val layout = results.single()
        assertEquals("$blockTag 的实际绘制文本", expected, layout.layoutInput.text.text)
        assertEquals("$blockTag 的「$expected」必须单行显示", 1, layout.lineCount)
        val ellipsized = layout.isLineEllipsized(0)
        val visibleEnd = layout.getLineEnd(0, visibleEnd = true)
        val left = layout.getLineLeft(0)
        val right = layout.getLineRight(0)
        val top = layout.getLineTop(0)
        val bottom = layout.getLineBottom(0)
        val metrics = "文字尺寸=${layout.size}，行边界=[$left, $top, $right, $bottom]，" +
            "可见字符数=$visibleEnd/${expected.length}，省略=$ellipsized，" +
            "宽溢出=${layout.didOverflowWidth}，高溢出=${layout.didOverflowHeight}"
        android.util.Log.i("R7G5VisualEvidence", "$blockTag $expected $metrics")
        assertTrue(
            "$blockTag 的「$expected」必须完整显示。$metrics",
            !ellipsized && visibleEnd == expected.length &&
                left >= 0f && right <= layout.size.width && top >= 0f && bottom <= layout.size.height,
        )
    }

    /** 在实际窗口中定位横贯顶栏的 outlineVariant 分隔线。 */
    private fun headerDividerY(page: String): Int {
        compose.waitForIdle()
        val activity = compose.activity
        val density = activity.resources.displayMetrics.density
        val statusBarBottom = activity.window.decorView.rootWindowInsets
            .getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top
        val isDark = activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        val dividerColor = if (isDark) 0xFF44474F.toInt() else 0xFFC4C6D0.toInt()
        val image = requireNotNull(instrument.uiAutomation.takeScreenshot())
        try {
            val leftEdge = (image.width * 0.03f).roundToInt()
            val rightEdge = (image.width * 0.97f).roundToInt()
            val firstRow = statusBarBottom + (48 * density).roundToInt()
            val lastRow = statusBarBottom + (156 * density).roundToInt()
            val line = (firstRow..lastRow).firstOrNull { y ->
                (leftEdge..rightEdge step 8).all { x -> image.getPixel(x, y) == dividerColor }
            } ?: error("$page 顶栏未找到横贯页面的分隔线")
            assertTrue("$page 顶栏不足 64dp", (line - statusBarBottom) / density >= 63.5f)
            return line
        } finally {
            image.recycle()
        }
    }

    private fun capture(page: String) {
        if (profile == null) return
        compose.waitForIdle()
        instrument.waitForIdleSync()
        Thread.sleep(200)
        val resolver = instrument.targetContext.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, "r7g5_${page}_$profile.png")
            put(MediaStore.Downloads.MIME_TYPE, "image/png")
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/nautile_r7g5/$evidenceRound")
        }
        val bitmap = requireNotNull(instrument.uiAutomation.takeScreenshot())
        try {
            val uri = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
            requireNotNull(resolver.openOutputStream(uri)).use { out ->
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
            }
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun sixPagesAndScheduleDetails() {
        profile?.let {
            require(it in setOf("light", "dark", "font200"))
            val config = compose.activity.resources.configuration
            assertEquals(if (it == "font200") 2f else 1f, config.fontScale, 0.01f)
            assertEquals(if (it == "dark") Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO,
                config.uiMode and Configuration.UI_MODE_NIGHT_MASK)
        }
        seed()
        click("tab_TODO")
        visible("add_task")
        capture("todo")
        val deferredChecks = mutableListOf<Result<Any>>()
        val checkHeader = compose.activity.resources.configuration.fontScale == 1f
        val todoDivider = if (checkHeader) headerDividerY("待办") else null

        click("tab_SCHEDULE")
        visible("schedule_grid_column_0")
        visible("schedule_event_${events[1].value}")
        capture("schedule")
        val scheduleDivider = if (checkHeader) headerDividerY("日程") else null
        if (profile == "font200") deferredChecks += runCatching { assertHoursFitOnOneLine("schedule") }
        val dayShortCheck = if (checkHeader) runCatching { assertShortEventSeparatesFromNext("日") } else null
        dayShortCheck?.let { deferredChecks += it }
        if (checkHeader) deferredChecks += runCatching {
            val blockTag = "schedule_event_${events.first().value}"
            assertBlockTextFullyVisible(blockTag, "项目讨论")
            assertBlockTextFullyVisible(blockTag, expectedScheduleRange)
            compose.onNodeWithTag(blockTag)
                .assertContentDescriptionContains("项目讨论，$expectedScheduleRange，取证工作")
            compose.onNodeWithTag(blockTag).performTouchInput { click() }
            visible("schedule_detail_sheet")
            try {
                compose.onNodeWithTag("schedule_tag_${requireNotNull(tag).value}")
                    .performScrollTo()
                    .assertIsDisplayed()
                    .assertIsSelected()
                    .assertTextContains("取证工作")
            } finally {
                click("schedule_close")
            }
        }
        if (profile == "light") {
            capture("schedule_short_block")
            if (dayShortCheck?.isSuccess == true) {
                compose.onNodeWithTag("schedule_event_${events[1].value}").performTouchInput { click() }
                visible("schedule_detail_sheet")
                compose.onNode(hasTestTag("schedule_title_field") and hasText("短时复盘")).assertIsDisplayed()
                click("schedule_close")
            }
            click("schedule_view_button")
            click("schedule_view_mode_THREE_DAY")
            visible("schedule_grid_column_2")
            capture("schedule_three_day")
            deferredChecks += runCatching { assertShortEventSeparatesFromNext("三天") }
            click("schedule_view_button")
            click("schedule_view_mode_WEEK")
            visible("schedule_grid_column_6")
            capture("schedule_week")
            deferredChecks += runCatching { assertShortEventSeparatesFromNext("周") }
        }

        click("tab_LOG")
        visible("log_time_grid")
        visible("running_timer_${categories.last().value}")
        capture("log")
        if (checkHeader) deferredChecks += runCatching {
            val dividerRows = listOf(requireNotNull(todoDivider), requireNotNull(scheduleDivider), headerDividerY("日志"))
            val density = compose.activity.resources.displayMetrics.density
            assertTrue("一级顶栏分隔线在相同窗口相差不得超过 1dp，实际像素 y=$dividerRows",
                dividerRows.max() - dividerRows.min() <= density.roundToInt())
        }
        if (profile == "font200") deferredChecks += runCatching { assertHoursFitOnOneLine("log") }
        if (checkHeader) deferredChecks += runCatching {
            assertBlockTextFullyVisible("log_block_${logs.last().value}", expectedRunningRange)
        }
        click("settings_entry")
        visible("settings_back")
        capture("settings")
        click("settings_tag_management")
        visible("tag_row_${requireNotNull(tag).value}")
        capture("tag_management")
        if (profile == "light") {
            click("tag_row_${requireNotNull(tag).value}")
            visible("tag_name_field")
            capture("tag_edit_sheet")
            click("tag_edit_cancel")
        }
        click("tag_management_back")
        click("settings_category_management")
        visible("category_management_back")
        capture("category_management")
        click("category_management_back")
        click("settings_back")
        val failures = deferredChecks.mapNotNull { it.exceptionOrNull()?.message }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}

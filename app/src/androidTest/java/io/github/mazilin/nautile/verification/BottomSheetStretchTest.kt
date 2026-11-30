package io.github.mazilin.nautile.verification

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import io.github.mazilin.nautile.ui.designsystem.NautileBottomSheet
import io.github.mazilin.nautile.ui.designsystem.SheetInputExclusion
import io.github.mazilin.nautile.ui.designsystem.sheetInputArea
import io.github.mazilin.nautile.ui.theme.NautileSheetMetrics
import io.github.mazilin.nautile.ui.theme.NautileTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class BottomSheetStretchTest {
    @get:Rule val compose = createComposeRule()
    private var closes = 0
    private lateinit var scroll: ScrollState
    private lateinit var exclusion: SheetInputExclusion
    private lateinit var scope: CoroutineScope
    private val px get() = compose.density.density
    private val root get() = compose.onRoot()

    @Test
    fun shortContentAndHandleStretchWithFixedBottomAndRebound() {
        showSheet(long = false)
        assertStretch(startAt("body"), expectedScrollMax = 0)
        val headTop = bounds("head").top
        assertStretch(Offset(bounds("head").center.x, headTop - 10 * px))
        root.performTouchInput {
            down(Offset(boundsCenterX, headTop - 10 * px))
            repeat(10) { moveBy(Offset(0f, 10 * px)) }
            up()
        }
        compose.runOnIdle { assertEquals(1, closes) }
    }

    @Test
    fun longContentScrollsBeforeStretchAndOnlyAtBottom() {
        showSheet(long = true)
        val top = bounds("head").top
        val middle = startAt("body")
        root.performTouchInput { down(middle); repeat(8) { moveBy(Offset(0f, -8 * px)) } }
        assertEquals(top, bounds("head").top, 1f)
        compose.runOnIdle { assertTrue(scroll.value in 1 until scroll.maxValue) }
        root.performTouchInput { up() }
        compose.runOnIdle { scope.launch { scroll.scrollTo(scroll.maxValue) } }
        compose.runOnIdle { assertEquals(scroll.maxValue, scroll.value) }
        assertEquals("手势开始前面板应处于静止位置", top, bounds("head").top, 1f)
        assertStretch(startAt("body", fraction = .22f))
    }

    @Test
    fun startingInsideRegisteredInputAreaDoesNotStretch() {
        showSheet(long = false)
        val before = bounds("head").top
        val point = startAt("input")
        root.performTouchInput { down(point); repeat(10) { moveBy(Offset(0f, -12 * px)) } }
        assertEquals(before, bounds("head").top, 1f)
        root.performTouchInput { up() }
        compose.runOnIdle { assertEquals(0, closes) }
    }

    private var boundsCenterX = 0f

    private fun showSheet(long: Boolean) {
        compose.setContent {
            NautileTheme {
                val bodyScroll = rememberScrollState()
                scroll = bodyScroll
                scope = rememberCoroutineScope()
                val inputExclusion = remember { SheetInputExclusion() }
                exclusion = inputExclusion
                NautileBottomSheet(
                    visible = true,
                    modifier = Modifier.testTag("sheet"),
                    onDismissRequest = { closes++ },
                    canDismiss = { true },
                    onDismissed = {},
                    contentScrollState = bodyScroll,
                    contentModifier = Modifier.heightIn(max = 230.dp).verticalScroll(bodyScroll).testTag("body"),
                    pullDownInputExclusion = exclusion,
                    contentPadding = PaddingValues(0.dp),
                    header = { Box(Modifier.fillMaxWidth().height(42.dp).testTag("head")) },
                    footer = { Box(Modifier.fillMaxWidth().height(48.dp).testTag("foot")) },
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        Box(Modifier.fillMaxWidth().height(if (long) 620.dp else 100.dp))
                        Box(Modifier.fillMaxWidth().height(80.dp).sheetInputArea(exclusion, "input").testTag("input"))
                    }
                }
            }
        }
        boundsCenterX = bounds("head").center.x
    }

    private fun bounds(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    private fun startAt(tag: String, fraction: Float = .5f) =
        bounds(tag).let { Offset(it.center.x, it.top + it.height * fraction) }

    private fun assertStretch(point: Offset, expectedScrollMax: Int? = null) {
        val head = bounds("head")
        val body = bounds("body")
        val input = bounds("input")
        val sheet = bounds("sheet")
        val handle = Rect(head.left, head.top - NautileSheetMetrics.HANDLE_AREA_DP.value * px, head.right, head.top)
        val diagnostic = compose.runOnIdle {
            val excluded = exclusion.isActive() || exclusion.contains(point)
            val details = "down=$point sheet=$sheet handle=$handle head=$head body=$body input=$input " +
                "scroll=${scroll.value}/${scroll.maxValue} excluded=$excluded"
            Log.i("SheetStretchProbe", details)
            if (expectedScrollMax != null) assertEquals(details, expectedScrollMax, scroll.maxValue)
            assertTrue(details, sheet.contains(point) && !excluded)
            details
        }
        val top = head.top
        val bottom = bounds("foot").bottom
        root.performTouchInput { down(point); repeat(10) { moveBy(Offset(0f, -12 * px)) } }
        val shift = (top - bounds("head").top) / px
        Log.i("SheetStretchProbe", "topShiftDp=$shift bottomShiftPx=${bounds("foot").bottom - bottom}")
        assertTrue("顶沿附近应上移且限幅 12dp，实际 $shift dp。$diagnostic", shift in 8f..12.5f)
        assertEquals(bottom, bounds("foot").bottom, 1f)
        root.performTouchInput { up() }
        assertEquals(top, bounds("head").top, 1f)
        assertEquals(bottom, bounds("foot").bottom, 1f)
        compose.runOnIdle { assertEquals(0, closes) }
    }
}

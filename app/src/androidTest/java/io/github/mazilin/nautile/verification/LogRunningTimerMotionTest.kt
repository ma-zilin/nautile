package io.github.mazilin.nautile.verification

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.mazilin.nautile.MainActivity
import io.github.mazilin.nautile.NautileApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LogRunningTimerMotionTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun realBottomBarGrowsFromAndRetractsTowardNavigation() {
        val container = (compose.activity.application as NautileApp).container
        val categories = container.timeCategoryRepository
        val logs = container.timeLogRepository
        val category = runBlocking { LogG4.seedCategory(categories, "实测计时条动效") }
        try {
            runBlocking { container.timeLogCommands.startTimer(category) }
            val barTag = "log_running_timer_bar"
            val timerTag = "running_timer_${category.value}"
            fun bounds(tag: String): Rect? = compose.onAllNodesWithTag(tag, useUnmergedTree = true)
                .fetchSemanticsNodes().singleOrNull()?.boundsInRoot
            fun frame() = bounds(barTag)?.height ?: 0f
            fun select(tab: String) = compose.onNodeWithTag("tab_$tab").performClick()

            compose.waitUntil(20_000) { bounds("tab_TODO") != null }
            select("LOG")
            compose.waitUntil(10_000) { bounds(timerTag)?.height?.let { it > 0f } == true }
            compose.waitForIdle()
            val full = frame()
            val fullBar = requireNotNull(bounds(barTag))
            val bottom = fullBar.bottom
            val root = compose.onRoot()
            val rootBounds = root.fetchSemanticsNode().boundsInRoot
            // 在右侧内边距取样，避开计时格、文字及边缘抗锯齿。
            fun barPixel(): Int = root.captureToImage().asAndroidBitmap().getPixel(
                (fullBar.right - rootBounds.left - 4).toInt(),
                (bottom - rootBounds.top - 4).toInt(),
            )
            val opaque = barPixel()
            assertTrue("完整计时条高度 $full", full > 0f)
            select("TODO")
            compose.waitUntil(5_000) { bounds(barTag) == null }

            compose.mainClock.autoAdvance = false
            val hidden = barPixel()
            select("LOG")
            fun collectFrames(colors: MutableList<Int>): List<Float> = List(28) { frame ->
                compose.mainClock.advanceTimeByFrame()
                val bar = bounds(barTag)
                if (bar != null && bar.height > 1f) {
                    assertEquals("计时条可见底沿应固定", bottom, bar.bottom, 2f)
                }
                if (frame in 2..8 && bar != null && bar.height > 5f) colors += barPixel()
                bar?.height ?: 0f
            }
            val enterColors = mutableListOf<Int>()
            val entering = collectFrames(enterColors)
            assertTrue("进场应有多个中间高度 $entering", entering.filter { it > 1f && it < full - 1f }.distinct().size >= 2)
            assertEquals(full, entering.last(), 1f)
            select("TODO")
            val exitColors = mutableListOf<Int>()
            val exiting = collectFrames(exitColors)
            assertTrue("退场应有多个中间高度 $exiting", exiting.filter { it > 1f && it < full - 1f }.distinct().size >= 2)
            assertEquals(0f, exiting.last(), 1f)
            fun assertIntermediateColors(colors: List<Int>) {
                val intermediate = colors.toSet() - setOf(hidden, opaque)
                assertTrue("应有多个透明度中间色，实测 $colors，隐藏 $hidden，不透明 $opaque", intermediate.size >= 2)
            }
            assertIntermediateColors(enterColors)
            assertIntermediateColors(exitColors)
            android.util.Log.i(
                "NautileVerify",
                "timer heightPx full=$full bottom=$bottom enter=$entering exit=$exiting " +
                    "colors hidden=$hidden opaque=$opaque enter=$enterColors exit=$exitColors",
            )
        } finally {
            compose.mainClock.autoAdvance = true
            runBlocking {
                logs.observeRunning().first().filter { it.categoryId == category }.forEach { logs.delete(it.id) }
                categories.deleteIfUnused(category)
            }
        }
    }
}

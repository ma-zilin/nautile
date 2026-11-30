package io.github.mazilin.nautile.verification

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.mazilin.nautile.ui.screen.ai.AiScreen
import io.github.mazilin.nautile.ui.screen.ai.AiUiState
import io.github.mazilin.nautile.ui.theme.NautileTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AiInputBarBoundsTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun narrowInputKeepsEqual24DpSideMargins() = assertInputBounds(360, 312, 1f)

    @Test
    fun wideInputIsCenteredAndCappedAt560Dp() = assertInputBounds(720, 560, 0.5f)

    private fun assertInputBounds(viewportDp: Int, expectedWidthDp: Int, densityScale: Float) {
        val density = composeRule.density.density * densityScale
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density)) {
                NautileTheme {
                    Box(Modifier.width(viewportDp.dp)) {
                        AiScreen(
                            state = AiUiState(draft = "验收"),
                            onDraftChange = {},
                            onSend = {},
                            onStop = {},
                            onOpenSettings = {},
                        )
                    }
                }
            }
        }
        val page = composeRule.onNodeWithTag("ai_screen").fetchSemanticsNode().boundsInRoot
        val bar = composeRule.onNodeWithTag("ai_input_bar").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val send = composeRule.onNodeWithTag("ai_send_button").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val expectedInset = (viewportDp - expectedWidthDp) / 2f
        assertEquals("页面宽度，dp", viewportDp.toFloat(), page.width / density, 1f)
        assertEquals("输入栏宽度，dp", expectedWidthDp.toFloat(), bar.width / density, 1f)
        assertEquals("输入栏左边距，dp", expectedInset, (bar.left - page.left) / density, 1f)
        assertEquals("输入栏右边距，dp", expectedInset, (page.right - bar.right) / density, 1f)
        assertEquals("发送触控区宽度，dp", 48f, send.width / density, 1f)
        assertEquals("发送触控区高度，dp", 48f, send.height / density, 1f)
    }
}

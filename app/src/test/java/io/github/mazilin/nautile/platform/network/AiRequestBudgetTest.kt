package io.github.mazilin.nautile.platform.network

import io.github.mazilin.nautile.domain.ai.AiRequestBudget
import io.github.mazilin.nautile.domain.model.AiError
import io.github.mazilin.nautile.domain.model.AiRequest
import io.github.mazilin.nautile.domain.model.AiRole
import io.github.mazilin.nautile.domain.model.AiTurn
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiRequestBudgetTest {
    private val budget = AiRequestBudget(DeepSeekRequestJson::wireBytes)

    @Test
    fun trimsWholeHistoricalRoundAgainstEncodedUtf8Bytes() = runTest {
        val old = listOf(AiTurn(AiRole.USER, "前".repeat(6_000)), AiTurn(AiRole.ASSISTANT, "早期回复"))
        val kept = listOf(AiTurn(AiRole.USER, "新".repeat(3_000)))
        val original = AiRequest("系统指令", old + kept)
        assertTrue(DeepSeekRequestJson.build(original).length < AiRequestBudget.MAX_INPUT_BYTES)
        assertTrue(DeepSeekRequestJson.wireBytes(original) > AiRequestBudget.MAX_INPUT_BYTES)

        val fitted = budget.newTurn().execute(original) { it }
        assertEquals(original.copy(turns = kept), fitted)
        assertTrue(DeepSeekRequestJson.build(fitted).contains("\"max_tokens\":8192"))
    }

    @Test
    fun oversizedCurrentRoundFailsWithoutAProviderCall() = runTest {
        val request = AiRequest("系统指令", listOf(AiTurn(AiRole.USER, "长".repeat(9_000))))
        var sent = false
        val failure = runCatching { budget.newTurn().execute(request) { sent = true } }.exceptionOrNull()

        assertEquals(AiError.ContextTooLong, mapError(requireNotNull(failure)))
        assertEquals(false, sent)
    }
}

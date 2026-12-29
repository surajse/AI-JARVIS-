package com.example.brain

import com.example.core.model.JarvisAction
import com.example.perception.PrunedUiTree

data class LlmPlanResponse(
    val action: JarvisAction,
    val reasoningBrief: String,
    val estimatedTokens: Int,
    val modelUsed: String
)

sealed interface LlmResult {
    data class Success(val response: LlmPlanResponse) : LlmResult
    data class Failure(val userMessage: String, val technicalDetail: String = "") : LlmResult
}

interface LlmProvider {
    val providerName: String

    suspend fun planNextAction(
        goal: String,
        uiTree: PrunedUiTree,
        scratchpadContext: Map<String, String>
    ): LlmResult

    suspend fun answerScreenQuestion(
        question: String,
        uiTree: PrunedUiTree
    ): LlmResult
}

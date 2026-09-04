package com.github.cc007.tools.app.writer

import ai.koog.agents.planner.goap.GoapAgentState

enum class ContentPhase {
  OUTLINE_PENDING,
  DRAFT_PENDING,
  APPROVAL_PENDING,
  REVIEW_PENDING,
  REFINEMENT_PENDING,
  APPROVED,
  PUBLISHED
}

data class ContentState(
  val topic: String,
  val phase: ContentPhase = ContentPhase.OUTLINE_PENDING,
  val outline: String = "",
  val draft: String = "",
  val review: String = "",
  val completedSteps: Int = 0
) : GoapAgentState<String, String>() {
  override val agentInput = topic
  override fun provideOutput(): String = draft

  fun transitionTo(phase: ContentPhase): ContentState =
    copy(phase = phase, completedSteps = completedSteps + 1)
}
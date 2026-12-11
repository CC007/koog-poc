package com.github.cc007.tools.app.writer

import ai.koog.agents.planner.goap.GoapAgentState

enum class ContentPhase {
  RESEARCH_PENDING,
  OUTLINE_PENDING,
  DRAFT_PENDING,
  APPROVAL_PENDING,
  REVIEW_PENDING,
  REFINEMENT_PENDING,
  MANUAL_REVIEW_PENDING,
  APPROVED,
  PUBLISHED,
  MANUAL_REVIEW_REQUIRED
}

data class ContentState(
  val topic: String,
  val phase: ContentPhase = ContentPhase.RESEARCH_PENDING,
  val research: String = "",
  val outline: String = "",
  val draft: String = "",
  val review: String = "",
  val draftCount: Int = 0,
  val completedSteps: Int = 0
) : GoapAgentState<String, String>() {
  override val agentInput = topic
  override fun provideOutput(): String = draft

  fun transitionTo(phase: ContentPhase): ContentState =
    copy(phase = phase, completedSteps = completedSteps + 1)

  fun recordDraft(phase: ContentPhase): ContentState =
    transitionTo(phase).copy(draftCount = draftCount + 1)
}
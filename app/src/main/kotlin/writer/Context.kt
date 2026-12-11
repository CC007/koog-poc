package com.github.cc007.tools.app.writer

import ai.koog.agents.planner.goap
import ai.koog.prompt.dsl.prompt

// Create GOAP planner with LLM-powered actions
val writerPlannerStrategy = goap("content-planner", ::ContentState) {
  // Define actions with preconditions and beliefs
  researchTopicAction()
  createOutlineAction()
  writeDraftAction()
  approveDraftAction()
  reviewContentAction()
  refineDraftAction()
  publishAction()
  needsManualReviewAction()

  // Define the goal with a completion condition
  goal(
    name = "Content workflow completed",
    description = "Publish the article or request manual review",
    condition = { state ->
      state.phase == ContentPhase.PUBLISHED ||
        state.phase == ContentPhase.MANUAL_REVIEW_REQUIRED
    }
  )
}

val writerPrompt = prompt("writer") {
  system(
    """
    You are a professional content writer. Return only the artifact requested by the user prompt.
    Do not add conversational remarks, follow-up questions, offers to continue, estimated word counts,
    meta-commentary, or summaries outside the requested outline, draft, review, or verdict.
    Use the available web tools when external research is needed. Do not claim to run shell commands
    or access the internet by any means other than the provided tools.
    """.trimIndent()
  )
}
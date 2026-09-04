package com.github.cc007.tools.app.writer

import ai.koog.agents.planner.goap
import ai.koog.prompt.dsl.prompt

// Create GOAP planner with LLM-powered actions
val writerPlannerStrategy = goap("content-planner", ::ContentState) {
  // Define actions with preconditions and beliefs
  createOutlineAction()
  writeDraftAction()
  approveDraftAction()
  reviewContentAction()
  refineDraftAction()
  publishAction()

  // Define the goal with a completion condition
  goal(
    name = "Published article",
    description = "Complete and publish the article",
    condition = { state -> state.phase == ContentPhase.PUBLISHED }
  )
}

val writerPrompt = prompt("writer") {
  system(
    """
    You are a professional content writer. Return only the artifact requested by the user prompt.
    Do not add conversational remarks, follow-up questions, offers to continue, estimated word counts,
    meta-commentary, or summaries outside the requested outline, draft, review, or verdict.
    """.trimIndent()
  )
}
package com.github.cc007.tools.app.writer

import ai.koog.agents.planner.goap.GOAPPlannerBuilder
import ai.koog.prompt.message.MessagePart


fun GOAPPlannerBuilder<String, String, ContentState>.createOutlineAction() {
  action(
    name = "Create outline",
    precondition = { state -> !state.hasOutline },
    belief = { state -> state.copy(hasOutline = true, outline = "Outline") },
    cost = { 1.0 }
  ) { ctx, state ->
    // Use LLM to create the outline
    val response = reportActionProgress(1, "Create outline", "Generating a detailed outline...") {
      ctx.llm.writeSession {
        appendPrompt {
          user("Create a detailed outline for an article about: ${state.topic}")
        }
        requestLLM()
      }
    }
    state.copy(
      hasOutline = true,
      outline = response.parts.filterIsInstance<MessagePart.Text>().joinToString("\n") { it.text })
  }
}

fun GOAPPlannerBuilder<String, String, ContentState>.writeDraftAction() {
  action(
    name = "Write draft",
    precondition = { state -> state.hasOutline && !state.hasDraft },
    belief = { state -> state.copy(hasDraft = true, draft = "Draft") },
    cost = { 2.0 }
  ) { ctx, state ->
    // Use LLM to write the draft
    val response = reportActionProgress(2, "Write draft", "Writing the article draft...") {
      ctx.llm.writeSession {
        appendPrompt {
          user("Write an article based on this outline:\n${state.outline}")
        }
        requestLLM()
      }
    }
    state.copy(
      hasDraft = true,
      draft = response.parts.filterIsInstance<MessagePart.Text>().joinToString("\n") { it.text })
  }
}

fun GOAPPlannerBuilder<String, String, ContentState>.reviewContentAction() {
  action(
    name = "Review content",
    precondition = { state -> state.hasDraft && !state.hasReview },
    belief = { state -> state.copy(hasReview = true) },
    cost = { 1.0 }
  ) { ctx, state ->
    // Use LLM to review the draft
    val response = reportActionProgress(3, "Review content", "Reviewing the draft...") {
      ctx.llm.writeSession {
        appendPrompt {
          user("Review this article and suggest improvements:\n${state.draft}")
        }
        requestLLM()
      }
    }
    state.copy(
      hasReview = true,
      review = response.parts.filterIsInstance<MessagePart.Text>().joinToString("\n") { it.text }
    )
  }
}

fun GOAPPlannerBuilder<String, String, ContentState>.publishAction() {
  action(
    name = "Publish",
    precondition = { state -> state.hasReview && !state.isPublished },
    belief = { state -> state.copy(isPublished = true) },
    cost = { 1.0 }
  ) { _, state ->
    reportActionProgress(4, "Publish", "Publishing the article...") {
      state.copy(isPublished = true)
    }
  }
}

private suspend fun <T> reportActionProgress(
  step: Int,
  action: String,
  inProgress: String,
  execute: suspend () -> T
): T {
  println("\n=== Step $step of 4: $action ===")
  println(inProgress)
  return execute().also {
    println("Completed: $action")
  }
}
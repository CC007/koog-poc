package com.github.cc007.tools.app.writer

import ai.koog.agents.planner.goap.GoapAgentState

// Define a state for content creation
data class ContentState(
  val topic: String,
  val hasOutline: Boolean = false,
  val outline: String = "",
  val hasDraft: Boolean = false,
  val draft: String = "",
  val hasReview: Boolean = false,
  val review: String = "",
  val isPublished: Boolean = false
) : GoapAgentState<String, String>() {
  override val agentInput = topic
  override fun provideOutput(): String = buildString {
    appendSection("Create outline", outline)
    appendSection("Write draft", draft)
    appendSection("Review content", review)
    appendSection("Publish", "Article published.")
  }

  private fun StringBuilder.appendSection(action: String, content: String) {
    appendLine("=== $action ===")
    appendLine(content)
    appendLine()
  }
}
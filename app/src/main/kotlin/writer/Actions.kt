package com.github.cc007.tools.app.writer

import ai.koog.agents.planner.goap.GOAPPlannerBuilder
import ai.koog.prompt.message.MessagePart
import ai.koog.prompt.streaming.StreamFrame
import kotlinx.coroutines.flow.Flow

private const val MAX_APPROVAL_ATTEMPTS = 3
private const val MAX_DRAFTS = 3
private val REVIEW_REQUIRED_PATTERN = Regex("""\b(REVIEW[_\s-]*REQUIRED|NEEDS?\s+REVIEW|REQUIRES?\s+REVIEW|REJECT(?:ED)?)\b""")
private val NOT_APPROVED_PATTERN = Regex("""\bNOT\s+APPROVED\b""")
private val APPROVED_PATTERN = Regex("""\bAPPROVED\b""")

fun GOAPPlannerBuilder<String, String, ContentState>.researchTopicAction() {
  action(
    name = "Research topic",
    precondition = { state -> state.phase == ContentPhase.RESEARCH_PENDING },
    belief = { state -> state.transitionTo(ContentPhase.OUTLINE_PENDING) },
    cost = { 2.0 }
  ) { ctx, state ->
    val research = reportActionProgress(state, "Research topic", "Researching the topic...") {
      ctx.llm.writeSession {
        appendPrompt {
          user(
            """
            Research this article topic using the available web tools. Search for authoritative, current sources
            and fetch relevant pages when needed. Return concise factual research notes with source URLs that can
            be used to create an accurate article.

            Topic:
            ${state.topic}
            """.trimIndent()
          )
        }
        requestLLMStreaming().collectTextToStdout("Research")
      }
    }
    state.transitionTo(ContentPhase.OUTLINE_PENDING).copy(research = research)
  }
}

fun GOAPPlannerBuilder<String, String, ContentState>.createOutlineAction() {
  action(
    name = "Create outline",
    precondition = { state -> state.phase == ContentPhase.OUTLINE_PENDING },
    belief = { state -> state.transitionTo(ContentPhase.DRAFT_PENDING) },
    cost = { 1.0 }
  ) { ctx, state ->
    // Use LLM to create the outline
    val outline = reportActionProgress(state, "Create outline", "Generating a detailed outline...") {
      ctx.llm.writeSession {
        appendPrompt {
          user(
            """
            Create a detailed outline for an article about: ${state.topic}

            Research notes:
            ${state.research}
            """.trimIndent()
          )
        }
        requestLLMStreaming().collectTextToStdout("Outline")
      }
    }
    state.transitionTo(ContentPhase.DRAFT_PENDING).copy(outline = outline)
  }
}

fun GOAPPlannerBuilder<String, String, ContentState>.writeDraftAction() {
  action(
    name = "Write draft",
    precondition = { state -> state.phase == ContentPhase.DRAFT_PENDING },
    belief = { state -> state.recordDraft(ContentPhase.APPROVAL_PENDING) },
    cost = { 2.0 }
  ) { ctx, state ->
    // Use LLM to write the draft
    val draft = reportActionProgress(state, "Write draft", "Writing the article draft...") {
      ctx.llm.writeSession {
        appendPrompt {
          user("Write an article based on this outline:\n${state.outline}")
        }
        requestLLMStreaming().collectTextToStdout("Draft")
      }
    }
    state.recordDraft(ContentPhase.APPROVAL_PENDING).copy(draft = draft)
  }
}

fun GOAPPlannerBuilder<String, String, ContentState>.reviewContentAction() {
  action(
    name = "Review content",
    precondition = { state -> state.phase == ContentPhase.REVIEW_PENDING },
    belief = { state -> state.transitionTo(ContentPhase.REFINEMENT_PENDING) },
    cost = { 1.0 }
  ) { ctx, state ->
    // Use LLM to review the draft
    val review = reportActionProgress(state, "Review content", "Reviewing the draft...") {
      ctx.llm.writeSession {
        appendPrompt {
          user(
            """
            Review this article and identify improvements. Check that it is about the requested topic,
            follows the outline, resolves any previous review feedback, and has no new material issues.

            Topic:
            ${state.topic}

            Outline:
            ${state.outline}

            Previous review feedback:
            ${state.review.ifBlank { "No previous review feedback is available." }}

            Article:
            ${state.draft}
            """.trimIndent()
          )
        }
        requestLLMStreaming().collectTextToStdout("Review")
      }
    }
    state.transitionTo(ContentPhase.REFINEMENT_PENDING).copy(review = review)
  }
}

fun GOAPPlannerBuilder<String, String, ContentState>.refineDraftAction() {
  action(
    name = "Refine draft",
    precondition = { state -> state.phase == ContentPhase.REFINEMENT_PENDING },
    belief = { state -> state.recordDraft(ContentPhase.APPROVAL_PENDING) },
    cost = { 2.0 }
  ) { ctx, state ->
    val draft = reportActionProgress(state, "Refine draft", "Applying the review feedback...") {
      ctx.llm.writeSession {
        appendPrompt {
          user(
            "Create a revised draft of this article using the review feedback.\n\n" +
              "Draft:\n${state.draft}\n\n" +
              "Review feedback of that draft:\n${state.review}"
          )
        }
        requestLLMStreaming().collectTextToStdout("Refined draft")
      }
    }
    state.recordDraft(ContentPhase.APPROVAL_PENDING).copy(draft = draft)
  }
}

fun GOAPPlannerBuilder<String, String, ContentState>.approveDraftAction() {
  action(
    name = "Approve draft",
    precondition = { state -> state.phase == ContentPhase.APPROVAL_PENDING },
    belief = { state -> state.transitionTo(ContentPhase.APPROVED) },
    cost = { 1.0 }
  ) { ctx, state ->
    val phase = reportActionProgress(
      state,
      "Approve draft",
      "Assessing whether the draft is ready to publish..."
    ) {
      var lastResponse = ""
      for (attempt in 1..MAX_APPROVAL_ATTEMPTS) {
        lastResponse = ctx.llm.writeSession {
          appendPrompt {
            user(approvalPrompt(state, attempt))
          }
          requestLLM()
        }.text()

        lastResponse.toApprovalPhase()?.let { return@reportActionProgress it }
      }

      error(
        "Unable to determine draft approval after $MAX_APPROVAL_ATTEMPTS attempts. " +
          "Last response: $lastResponse"
      )
    }
    val nextPhase = state.nextApprovalPhase(phase)
    println("Approval outcome: ${nextPhase.approvalOutcome()}")
    state.transitionTo(nextPhase)
  }
}

private fun ai.koog.prompt.message.Message.text(): String =
  parts.filterIsInstance<MessagePart.Text>().joinToString("\n") { it.text }.trim()

private suspend fun Flow<StreamFrame>.collectTextToStdout(label: String): String {
  println("\n=== $label ===")
  val text = StringBuilder()
  collect { frame ->
    if (frame is StreamFrame.TextDelta) {
      print(frame.text)
      text.append(frame.text)
    }
  }
  println()
  return text.toString().trim()
}

private fun String.toApprovalPhase(): ContentPhase? {
  val normalized = trim().uppercase()
  return when {
    normalized == "APPROVED" -> ContentPhase.APPROVED
    normalized == "REVIEW_REQUIRED" -> ContentPhase.REVIEW_PENDING
    REVIEW_REQUIRED_PATTERN.containsMatchIn(normalized) ||
      NOT_APPROVED_PATTERN.containsMatchIn(normalized) -> ContentPhase.REVIEW_PENDING
    APPROVED_PATTERN.containsMatchIn(normalized) -> ContentPhase.APPROVED
    else -> null
  }
}

private fun ContentState.nextApprovalPhase(approvalPhase: ContentPhase): ContentPhase =
  when (approvalPhase) {
    ContentPhase.APPROVED -> ContentPhase.APPROVED
    ContentPhase.REVIEW_PENDING ->
      if (draftCount >= MAX_DRAFTS) {
        ContentPhase.MANUAL_REVIEW_PENDING
      } else {
        ContentPhase.REVIEW_PENDING
      }
    else -> error("Unexpected approval phase: $approvalPhase")
  }

private fun ContentPhase.approvalOutcome(): String =
  when (this) {
    ContentPhase.APPROVED -> "APPROVED"
    ContentPhase.REVIEW_PENDING -> "REVIEW_REQUIRED"
    ContentPhase.MANUAL_REVIEW_PENDING -> "MANUAL_REVIEW_REQUIRED"
    else -> error("Unexpected approval phase: $this")
  }


private fun approvalPrompt(state: ContentState, attempt: Int): String =
  buildString {
    if (attempt > 1) {
      append("Your previous response was not a valid approval verdict. ")
    }
    append(
      """
      Decide whether this article is ready to publish. Approve only when all of the following are true:
      - It is clearly about the requested topic.
      - It follows the provided outline.
      - Any previous review feedback has been sufficiently addressed.
      - It has no new material issues that require another review.

      Reply with exactly APPROVED only if every condition is met. Otherwise reply with exactly REVIEW_REQUIRED.

      Topic:
      ${state.topic}

      Outline:
      ${state.outline}

      Previous review feedback:
      ${state.review.ifBlank { "No previous review feedback is available." }}

      Article:
      ${state.draft}
      """.trimIndent()
    )
  }

fun GOAPPlannerBuilder<String, String, ContentState>.publishAction() {
  action(
    name = "Publish",
    precondition = { state -> state.phase == ContentPhase.APPROVED },
    belief = { state -> state.transitionTo(ContentPhase.PUBLISHED) },
    cost = { 1.0 }
  ) { _, state ->
    reportActionProgress(state, "Publish", "Publishing the article...") {
      state.transitionTo(ContentPhase.PUBLISHED)
    }
  }
}

fun GOAPPlannerBuilder<String, String, ContentState>.needsManualReviewAction() {
  action(
    name = "Needs manual review",
    precondition = { state -> state.phase == ContentPhase.MANUAL_REVIEW_PENDING },
    belief = { state -> state.transitionTo(ContentPhase.MANUAL_REVIEW_REQUIRED) },
    cost = { 1.0 }
  ) { _, state ->
    reportActionProgress(
      state,
      "Needs manual review",
      "The draft was not approved after $MAX_DRAFTS versions."
    ) {
      printWithLabel("Latest draft requiring manual review", state.draft)
      state.transitionTo(ContentPhase.MANUAL_REVIEW_REQUIRED)
    }
  }
}

private suspend fun <T> reportActionProgress(
  state: ContentState,
  action: String,
  inProgress: String,
  execute: suspend () -> T
): T {
  printWithLabel("Step ${state.completedSteps + 1}: $action", inProgress)
  return execute().also {
    println("Completed: $action")
  }
}

private fun printWithLabel(label: String, content: String) {
  println("\n=== $label ===")
  println(content)
}
package com.github.cc007.tools.app

import ai.koog.agents.planner.goap
import ai.koog.prompt.dsl.prompt
import com.github.cc007.tools.app.writer.*

// Create GOAP planner with LLM-powered actions
val writerPlannerStrategy = goap("content-planner", ::ContentState) {
  // Define actions with preconditions and beliefs
  createOutlineAction()
  writeDraftAction()
  reviewContentAction()
  publishAction()

  // Define the goal with a completion condition
  goal(
    name = "Published article",
    description = "Complete and publish the article",
    condition = { state -> state.isPublished }
  )
}

val writerPrompt = prompt("writer") {
  system("You are a professional content writer.")
}

suspend fun main() {
  val agent = copilotGptAgent(writerPlannerStrategy, writerPrompt)
  val result = agent.run("The YouTube channel Daily Dose Of Internet")
  println("Final state:\n\n$result")
}
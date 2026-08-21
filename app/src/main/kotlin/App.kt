package com.github.cc007.tools.app

import ai.koog.agents.core.agent.AIAgent
import ai.koog.agents.core.agent.config.AIAgentConfig
import ai.koog.agents.planner.goap
import ai.koog.prompt.Prompt
import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.executor.clients.openai.OpenAIClientSettings
import ai.koog.prompt.executor.clients.openai.OpenAILLMClient
import ai.koog.prompt.executor.clients.openai.OpenAIModels
import ai.koog.prompt.executor.llms.MultiLLMPromptExecutor
import ai.koog.prompt.llm.LLMProvider
import com.github.cc007.tools.app.writer.ContentState
import com.github.cc007.tools.app.writer.createOutlineAction
import com.github.cc007.tools.app.writer.publishAction
import com.github.cc007.tools.app.writer.reviewContentAction
import com.github.cc007.tools.app.writer.writeDraftAction

// Create GOAP planner with LLM-powered actions
val plannerStrategy = goap("content-planner", ::ContentState) {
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

// Create and run the agent
fun agentConfig(prompt: Prompt) = AIAgentConfig(
  prompt = prompt,
  model = OpenAIModels.Chat.GPT4_1.copy(
    id = System.getenv("COPILOT_MODEL") ?: "gpt-5-mini"
  ),
  maxAgentIterations = 20
)


suspend fun main() {
  val copilotToken = System.getenv("GITHUB_TOKEN")
    ?: System.getenv("COPILOT_TOKEN")
    ?: error("Set GITHUB_TOKEN (or COPILOT_TOKEN) to a token with models:read access.")
  val githubModelsOrg = System.getenv("GITHUB_MODELS_ORG")?.takeIf { it.isNotBlank() }
  val chatCompletionsPath = if (githubModelsOrg != null) {
    "orgs/$githubModelsOrg/inference/chat/completions"
  } else {
    "inference/chat/completions"
  }

  val client = OpenAILLMClient(
    apiKey = copilotToken,
    settings = OpenAIClientSettings(
      baseUrl = "https://models.github.ai",
      chatCompletionsPath = chatCompletionsPath
    )
  )

  val agent = AIAgent(
    promptExecutor = MultiLLMPromptExecutor(LLMProvider.OpenAI to client),
    strategy = plannerStrategy,
    agentConfig = agentConfig(writerPrompt)
  )
  val result = agent.run("The YouTube channel Daily Dose Of Internet")
  println("Final state:\n\n$result")
}
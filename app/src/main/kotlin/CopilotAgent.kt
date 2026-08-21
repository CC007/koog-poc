package com.github.cc007.tools.app

import ai.koog.agents.core.agent.AIAgent
import ai.koog.agents.core.agent.config.AIAgentConfig
import ai.koog.agents.core.planner.AIAgentPlannerStrategy
import ai.koog.agents.core.planner.PlannerAIAgent
import ai.koog.prompt.Prompt
import ai.koog.prompt.executor.clients.openai.OpenAIClientSettings
import ai.koog.prompt.executor.clients.openai.OpenAILLMClient
import ai.koog.prompt.executor.clients.openai.OpenAIModels
import ai.koog.prompt.executor.llms.MultiLLMPromptExecutor
import ai.koog.prompt.llm.LLMProvider

fun copilotGptAgent(
  plannerStrategy: AIAgentPlannerStrategy<String, String>, prompt: Prompt
): PlannerAIAgent<String, String> {
  val client = copilotClient()
  val agent = AIAgent(
    promptExecutor = MultiLLMPromptExecutor(LLMProvider.OpenAI to client),
    strategy = plannerStrategy,
    agentConfig = copilotAgentConfig(prompt)
  )
  return agent
}

private fun copilotClient(
): OpenAILLMClient {
  val copilotToken = System.getenv("GITHUB_TOKEN")
    ?: System.getenv("COPILOT_TOKEN")
    ?: error("Set GITHUB_TOKEN (or COPILOT_TOKEN) to a token with models:read access.")

  val githubModelsOrg = System.getenv("GITHUB_MODELS_ORG")?.takeIf { it.isNotBlank() }
  val chatCompletionsPath = if (githubModelsOrg != null) {
    "orgs/$githubModelsOrg/inference/chat/completions"
  } else {
    "inference/chat/completions"
  }

  return OpenAILLMClient(
    apiKey = copilotToken,
    settings = OpenAIClientSettings(
      baseUrl = "https://models.github.ai",
      chatCompletionsPath = chatCompletionsPath
    )
  )
}

private fun copilotAgentConfig(prompt: Prompt) = AIAgentConfig(
  prompt = prompt,
  model = OpenAIModels.Chat.GPT4_1.copy(
    id = System.getenv("COPILOT_MODEL") ?: "gpt-5-mini"
  ),
  maxAgentIterations = 20
)

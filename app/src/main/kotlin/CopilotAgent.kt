package com.github.cc007.tools.app

import ai.koog.agents.core.agent.AIAgent
import ai.koog.agents.core.agent.config.AIAgentConfig
import ai.koog.agents.core.planner.AIAgentPlannerStrategy
import ai.koog.agents.core.planner.PlannerAIAgent
import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.prompt.Prompt
import ai.koog.prompt.dsl.ModerationResult
import ai.koog.prompt.executor.clients.LLMClient
import ai.koog.prompt.executor.clients.openai.OpenAIModels
import ai.koog.prompt.executor.llms.MultiLLMPromptExecutor
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.streaming.StreamFrame
import ai.koog.utils.time.KoogClock
import com.github.copilot.CopilotClient
import com.github.copilot.SystemMessageMode
import com.github.copilot.generated.AssistantMessageDeltaEvent
import com.github.copilot.rpc.MessageOptions
import com.github.copilot.rpc.PermissionHandler
import com.github.copilot.rpc.SessionConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.util.concurrent.TimeUnit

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

private fun copilotClient(): LLMClient = CopilotSdkLLMClient()

private fun copilotAgentConfig(prompt: Prompt) = AIAgentConfig(
  prompt = prompt,
  model = OpenAIModels.Chat.GPT4_1.copy(
    id = System.getenv("COPILOT_MODEL") ?: "gpt-5-mini"
  ),
  maxAgentIterations = 20
)

private class CopilotSdkLLMClient : LLMClient() {
  private val client = CopilotClient()

  override suspend fun execute(
    prompt: Prompt,
    model: LLModel,
    tools: List<ToolDescriptor>
  ): Message.Assistant = withContext(Dispatchers.IO) {
    require(tools.isEmpty()) {
      "CopilotSdkLLMClient does not support Koog tool calls."
    }

    val systemMessage = prompt.messages
      .filterIsInstance<Message.System>()
      .joinToString("\n\n") { it.textContent() }
      .takeIf { it.isNotBlank() }

    val sessionConfig = SessionConfig()
      .setModel(model.id)
      .setOnPermissionRequest(PermissionHandler.APPROVE_ALL)
      .setAvailableTools(emptyList())

    if (systemMessage != null) {
      sessionConfig.setSystemMessage(
        com.github.copilot.rpc.SystemMessageConfig()
          .setMode(SystemMessageMode.APPEND)
          .setContent(systemMessage)
      )
    }

    client.start().get()
    client.createSession(sessionConfig).get().use { session ->
      val response = session.sendAndWait(
        MessageOptions().setPrompt(prompt.toCopilotRequest()),
        TimeUnit.MINUTES.toMillis(5)
      ).get(5, TimeUnit.MINUTES).data

      Message.Assistant(
        content = requireNotNull(response.content()) { "Copilot returned an empty response." },
        metaInfo = ResponseMetaInfo.create(
          clock = KoogClock.System,
          outputTokensCount = response.outputTokens()?.toInt(),
          modelId = response.model() ?: model.id
        ),
        finishReason = "stop",
        id = response.messageId()
      )
    }
  }

  override fun executeStreaming(
    prompt: Prompt,
    model: LLModel,
    tools: List<ToolDescriptor>
  ): Flow<StreamFrame> = callbackFlow {
    require(tools.isEmpty()) {
      "CopilotSdkLLMClient does not support Koog tool calls."
    }

    withContext(Dispatchers.IO) {
      val systemMessage = prompt.messages
        .filterIsInstance<Message.System>()
        .joinToString("\n\n") { it.textContent() }
        .takeIf { it.isNotBlank() }

      val sessionConfig = SessionConfig()
        .setModel(model.id)
        .setOnPermissionRequest(PermissionHandler.APPROVE_ALL)
        .setAvailableTools(emptyList())
        .setStreaming(true)

      if (systemMessage != null) {
        sessionConfig.setSystemMessage(
          com.github.copilot.rpc.SystemMessageConfig()
            .setMode(SystemMessageMode.APPEND)
            .setContent(systemMessage)
        )
      }

      client.start().get()
      client.createSession(sessionConfig).get().use { session ->
        val subscription = session.on(AssistantMessageDeltaEvent::class.java) { event ->
          event.data?.deltaContent()?.let { text ->
            trySend(StreamFrame.TextDelta(text))
          }
        }
        subscription.use {
          val response = session.sendAndWait(
            MessageOptions().setPrompt(prompt.toCopilotRequest()),
            TimeUnit.MINUTES.toMillis(5)
          ).get(5, TimeUnit.MINUTES).data

          trySend(
            StreamFrame.End(
              finishReason = "stop",
              metaInfo = ResponseMetaInfo.create(
                clock = KoogClock.System,
                outputTokensCount = response.outputTokens()?.toInt(),
                modelId = response.model() ?: model.id
              )
            )
          )
        }
      }
    }
    close()
    awaitClose()
  }

  override suspend fun moderate(prompt: Prompt, model: LLModel): ModerationResult =
    throw UnsupportedOperationException("Copilot SDK does not provide Koog moderation support.")

  override fun llmProvider(): LLMProvider = LLMProvider.OpenAI

  override fun close() {
    client.close()
  }
}

private fun Prompt.toCopilotRequest(): String =
  messages
    .filterNot { it is Message.System }
    .joinToString("\n\n") { message ->
      "${message.role.name.uppercase()}:\n${message.textContent()}"
    }

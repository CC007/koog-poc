package com.github.cc007.tools.app

import ai.koog.agents.core.agent.AIAgent
import ai.koog.agents.core.agent.config.AIAgentConfig
import ai.koog.agents.core.planner.AIAgentPlannerStrategy
import ai.koog.agents.core.planner.PlannerAIAgent
import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.agents.core.tools.annotations.InternalAgentToolsApi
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
import ai.koog.serialization.JSONSerializer
import ai.koog.serialization.JSONObject
import ai.koog.utils.time.KoogClock
import com.fasterxml.jackson.databind.ObjectMapper
import com.github.copilot.CopilotClient
import com.github.copilot.SystemMessageMode
import com.github.copilot.generated.AssistantMessageDeltaEvent
import com.github.copilot.rpc.MessageOptions
import com.github.copilot.rpc.PermissionHandler
import com.github.copilot.rpc.SessionConfig
import com.github.copilot.rpc.ToolDefinition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.runBlocking
import java.util.concurrent.TimeUnit
import java.util.concurrent.CompletableFuture

fun copilotGptAgent(
  plannerStrategy: AIAgentPlannerStrategy<String, String>, prompt: Prompt
): PlannerAIAgent<String, String> {
  val agentConfig = copilotAgentConfig(prompt)
  val client = copilotClient(webToolRegistry, agentConfig.serializer)
  val agent = AIAgent(
    promptExecutor = MultiLLMPromptExecutor(LLMProvider.OpenAI to client),
    strategy = plannerStrategy,
    agentConfig = agentConfig,
    toolRegistry = webToolRegistry
  )
  return agent
}

private fun copilotClient(toolRegistry: ToolRegistry, serializer: JSONSerializer): LLMClient =
  CopilotSdkLLMClient(toolRegistry, serializer)

private fun copilotAgentConfig(prompt: Prompt) = AIAgentConfig(
  prompt = prompt,
  model = OpenAIModels.Chat.GPT4_1.copy(
    id = System.getenv("COPILOT_MODEL") ?: "gpt-5-mini"
  ),
  maxAgentIterations = 20
)

private class CopilotSdkLLMClient(
  private val toolRegistry: ToolRegistry,
  private val serializer: JSONSerializer
) : LLMClient() {
  private val client = CopilotClient()

  override suspend fun execute(
    prompt: Prompt,
    model: LLModel,
    tools: List<ToolDescriptor>
  ): Message.Assistant = withContext(Dispatchers.IO) {
    val systemMessage = prompt.messages
      .filterIsInstance<Message.System>()
      .joinToString("\n\n") { it.textContent() }
      .takeIf { it.isNotBlank() }

    val sessionConfig = SessionConfig()
      .setModel(model.id)
      .setOnPermissionRequest(PermissionHandler.APPROVE_ALL)
      .setAvailableTools(emptyList())
      .setTools(tools.map(::toCopilotToolDefinition))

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
    withContext(Dispatchers.IO) {
      val systemMessage = prompt.messages
        .filterIsInstance<Message.System>()
        .joinToString("\n\n") { it.textContent() }
        .takeIf { it.isNotBlank() }

      val sessionConfig = SessionConfig()
        .setModel(model.id)
        .setOnPermissionRequest(PermissionHandler.APPROVE_ALL)
        .setAvailableTools(emptyList())
        .setTools(tools.map(::toCopilotToolDefinition))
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

  @OptIn(InternalAgentToolsApi::class)
  private fun toCopilotToolDefinition(descriptor: ToolDescriptor): ToolDefinition {
    val tool = toolRegistry.getTool(descriptor.name)
    return ToolDefinition.create(
      descriptor.name,
      descriptor.description,
      mapOf(
        "type" to "object",
        "properties" to (descriptor.requiredParameters + descriptor.optionalParameters).associate { parameter ->
          parameter.name to mapOf(
            "type" to parameter.type.name.lowercase(),
            "description" to parameter.description
          )
        },
        "required" to descriptor.requiredParameters.map { it.name }
      )
    ) { invocation ->
      CompletableFuture.supplyAsync {
        val target = invocation.arguments["query"] ?: invocation.arguments["url"]
        println(
          "\n=== TOOL CALL: ${descriptor.name}" +
            target?.let { " ($it)" }.orEmpty() +
            " ==="
        )
        runBlocking {
          val arguments = serializer.decodeJSONElementFromString(
            objectMapper.writeValueAsString(invocation.arguments)
          ) as? JSONObject ?: error("Tool arguments must be a JSON object.")
          val decodedArguments = tool.decodeArgs(arguments, serializer)
          tool.encodeResultToStringUnsafe(tool.executeUnsafe(decodedArguments), serializer).also {
            println("=== TOOL CALL COMPLETED: ${descriptor.name} ===")
          }
        }
      }
    }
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

private val objectMapper = ObjectMapper()

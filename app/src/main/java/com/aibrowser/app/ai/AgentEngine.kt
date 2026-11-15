package com.aibrowser.app.ai

import android.util.Log
import com.aibrowser.app.data.Settings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject

enum class ConfirmDecision { ALLOW, ALLOW_SESSION, DENY }

/** 由 UI 实现的确认器：把"要不要执行这个手机操作"交给用户。 */
interface ToolConfirmer {
    suspend fun confirm(tool: AiTool, args: JSONObject): ConfirmDecision
}

/** Agent 循环向 UI 汇报的进展事件。 */
interface AgentListener {
    fun onRoundStart(round: Int, maxRounds: Int) {}
    fun onAssistantStart() {}
    fun onAssistantDelta(text: String) {}
    fun onReasoningDelta(text: String) {}
    fun onAssistantEnd(fullText: String) {}
    fun onToolStart(tool: AiTool, args: JSONObject) {}
    fun onToolEnd(tool: AiTool, result: String, ok: Boolean) {}
    fun onNote(text: String, error: Boolean) {}
    fun onUsage(promptTokens: Int, completionTokens: Int) {}
}

sealed class RunOutcome {
    object Completed : RunOutcome()
    object Cancelled : RunOutcome()
    object MaxRounds : RunOutcome()
    data class Failed(val message: String) : RunOutcome()
}

/**
 * 多步 Agent 循环：
 *   模型输出工具调用 -> 执行 -> 把结果回灌 -> 继续，直到模型给出最终回答或触顶。
 */
class AgentEngine(
    private val tools: Tools,
    private val confirmer: ToolConfirmer,
    private val listener: AgentListener
) {

    companion object {
        private const val TAG = "AgentEngine"

        /** 单条工具结果回灌给模型的最大长度，防止一次读页面把上下文撑爆。 */
        private const val MAX_TOOL_RESULT = 12000

        /** 对话消息上限，超出后从最早的完整轮次开始丢。 */
        private const val MAX_MESSAGES = 70
    }

    private val sessionAllowed = HashSet<String>()

    fun allowForSession(toolName: String) {
        sessionAllowed.add(toolName)
    }

    fun resetSessionPermissions() {
        sessionAllowed.clear()
    }

    suspend fun run(
        profile: AiProfile,
        messages: MutableList<ApiMessage>,
        onBeforeRequest: (() -> Unit)? = null
    ): RunOutcome {
        val maxRounds = Settings.agentMaxSteps
        val settleMs = Settings.agentSettleMs
        val client = OpenAiClient(profile)
        val schemas = if (profile.supportsTools && !tools.isEmpty()) tools.schemas() else null

        var round = 0
        while (true) {
            if (round >= maxRounds) {
                listener.onNote("已达到最大步数 $maxRounds，先停在这里。你可以继续追问让它接着做。", false)
                return RunOutcome.MaxRounds
            }
            round++
            listener.onRoundStart(round, maxRounds)
            onBeforeRequest?.invoke()

            val result = try {
                listener.onAssistantStart()
                client.chat(
                    messages = messages,
                    toolSchemas = schemas,
                    onDelta = { listener.onAssistantDelta(it) },
                    onReasoning = { listener.onReasoningDelta(it) }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w(TAG, "请求失败", e)
                listener.onAssistantEnd("")
                return RunOutcome.Failed(e.message ?: e.javaClass.simpleName)
            }

            listener.onUsage(result.promptTokens, result.completionTokens)

            if (result.toolCalls.isEmpty()) {
                listener.onAssistantEnd(result.content)
                messages.add(
                    ApiMessage(
                        role = "assistant",
                        content = result.content.ifBlank { "(没有返回内容)" }
                    )
                )
                trim(messages)
                return RunOutcome.Completed
            }

            listener.onAssistantEnd(result.content)

            val assistant = ApiMessage(
                role = "assistant",
                content = result.content.ifBlank { null },
                toolCalls = result.toolCalls
            )
            messages.add(assistant)

            if (result.content.isNotBlank()) {
                listener.onNote(result.content, false)
            }

            for (call in result.toolCalls) {
                val tool = tools.get(call.name)
                val args = Args.parse(call.arguments)

                if (tool == null) {
                    val msg = "错误：不存在名为「${call.name}」的工具。请只使用已提供的工具。"
                    listener.onNote(msg, true)
                    messages.add(toolResult(call.id, msg))
                    continue
                }

                // 手机操作确认门控
                if (tool.requiresConfirmation && Settings.confirmDeviceActions &&
                    !sessionAllowed.contains(tool.name)
                ) {
                    val decision = try {
                        confirmer.confirm(tool, args)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        ConfirmDecision.DENY
                    }
                    when (decision) {
                        ConfirmDecision.ALLOW -> {}
                        ConfirmDecision.ALLOW_SESSION -> sessionAllowed.add(tool.name)
                        ConfirmDecision.DENY -> {
                            val msg = "用户拒绝了这次「${tool.name}」操作。不要重试同一个动作，请改用其它方式，或者向用户说明并询问下一步。"
                            listener.onNote(msg, true)
                            messages.add(toolResult(call.id, msg))
                            continue
                        }
                    }
                }

                listener.onToolStart(tool, args)

                val output = try {
                    tool.executor(args)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Log.w(TAG, "工具 ${call.name} 执行异常", e)
                    "工具执行出错：${e.message ?: e.javaClass.simpleName}"
                }

                val clipped = if (output.length > MAX_TOOL_RESULT) {
                    output.substring(0, MAX_TOOL_RESULT) + "\n…[结果过长已截断]"
                } else output

                val ok = !isFailure(clipped)
                listener.onToolEnd(tool, clipped, ok)
                messages.add(toolResult(call.id, clipped))

                if (settleMs > 0) delay(settleMs.toLong())
            }

            trim(messages)
        }
    }

    private fun isFailure(text: String): Boolean {
        val t = text.trimStart()
        return t.startsWith("错误") || t.startsWith("工具执行出错") || t.startsWith("失败")
    }

    private fun toolResult(callId: String, content: String): ApiMessage =
        ApiMessage(role = "tool", content = content, toolCallId = callId)

    /**
     * 控制上下文长度。只在 user 消息处切分，保证 assistant(tool_calls) 与 tool 消息成对保留。
     */
    private fun trim(messages: MutableList<ApiMessage>) {
        if (messages.size <= MAX_MESSAGES) return
        var cut = messages.size - MAX_MESSAGES
        while (cut < messages.size && messages[cut].role != "user") cut++
        if (cut >= messages.size) return
        val head = if (messages.isNotEmpty() && messages[0].role == "system") messages[0] else null
        val kept = ArrayList<ApiMessage>(MAX_MESSAGES + 1)
        if (head != null) kept.add(head)
        kept.addAll(messages.subList(cut, messages.size))
        messages.clear()
        messages.addAll(kept)
    }
}

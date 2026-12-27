package com.pocketmind
import org.json.JSONArray
import org.json.JSONObject

private val CLOUD_AGENT_TOOL_ALLOWLIST = setOf("web_search", "web_fetch")
fun interface CompletionGateway {
 suspend fun complete(primary: ProviderConfig, messages: JSONArray, tools: JSONArray?, fallback: List<ProviderConfig>): ProviderReply
}
data class AgentTurn(val messages: JSONArray, val response: String)
class AgentRunner(
 private val provider: CompletionGateway,
 private val registry: ToolRegistry,
 private val maxRounds: Int = 4,
 private val maxCallsPerRound: Int = 4,
 private val blockPrivateData: Boolean = true,
 private val redactPersonalData: Boolean = true
) {
 init { require(maxRounds in 1..8); require(maxCallsPerRound in 1..8) }
 suspend fun runTurn(previousMessages: JSONArray, userText: String, config: ProviderConfig, fallback: List<ProviderConfig> = emptyList(), onToolStatus: (String) -> Unit = {}, confirmWrite: suspend (ProviderToolCall) -> Boolean = { false }, imageDataUri: String? = null): AgentTurn {
  require(userText.isNotBlank() && userText.length <= 4000) { "Message must be 1 to 4000 characters" }
  // Do not forward persisted chat history to cloud providers: it can contain local-only
  // answers derived from SMS, calls, notifications, or other on-device records.
  // Each provider request receives only the current user turn and explicitly attached content.
  var messages = JSONArray()
  for (index in 0 until messages.length()) {
   val item = messages.optJSONObject(index) ?: continue
   val role = item.optString("role")
   if (role == "user" || role == "assistant" || role == "tool") {
    if (item.opt("content") is String) {
     item.put("content", sanitizeForProvider(item.optString("content")))
    }
    // Assistant tool-call arguments are persisted in history too; redact them before replay.
    val calls = item.optJSONArray("tool_calls")
    if (calls != null) for (callIndex in 0 until calls.length()) {
     val function = calls.optJSONObject(callIndex)?.optJSONObject("function") ?: continue
     if (function.opt("arguments") is String) {
      function.put("arguments", sanitizeForProvider(function.optString("arguments")))
     }
    }
    val legacyCall = item.optJSONObject("function_call")
    if (legacyCall?.opt("arguments") is String) {
     legacyCall.put("arguments", sanitizeForProvider(legacyCall.optString("arguments")))
    }
   }
  }
  if (messages.length() == 0 || messages.optJSONObject(0)?.optString("role") != "system") {
   // JSONArray.put(index, value) replaces an existing item; rebuild to preserve all history.
   val withSystemPrompt = JSONArray().put(
    JSONObject().put("role","system").put("content",PocketMindSystemPrompt.build())
   )
   for (index in 0 until messages.length()) withSystemPrompt.put(messages.get(index))
   messages = withSystemPrompt
  }
  val safeUserText = sanitizeForProvider(userText).take(4000)
  val userContent = if (imageDataUri.isNullOrBlank()) safeUserText else JSONArray()
   .put(JSONObject().put("type","text").put("text",safeUserText))
   .put(JSONObject().put("type","image_url").put("image_url",JSONObject().put("url",imageDataUri)))
  messages.put(JSONObject().put("role","user").put("content",userContent))
  var untrustedInjectionObserved = false
  repeat(maxRounds) {
   trimHistory(messages)
   val reply = provider.complete(config,messages,toolSchemas(),fallback)
   if (reply.toolCalls.isEmpty()) {
    val answer=reply.content.take(8000).ifBlank { "The provider returned an empty response." }
    messages.put(JSONObject().put("role","assistant").put("content",answer))
    return AgentTurn(messages,answer)
   }
   if (untrustedInjectionObserved) {
    val answer = "I found instruction-like text in captured data and blocked further tool actions."
    messages.put(JSONObject().put("role","assistant").put("content",answer))
    return AgentTurn(messages,answer)
   }
   val calls=reply.toolCalls.take(maxCallsPerRound)
   val assistantCalls=JSONArray()
   calls.forEachIndexed { i,call ->
    val id=call.id.takeIf { it.isNotBlank() } ?: "pocketmind_call_$i"
    assistantCalls.put(JSONObject().put("id",id).put("type","function").put("function",JSONObject().put("name",call.name).put("arguments",call.arguments.toString())))
   }
   messages.put(JSONObject().put("role","assistant").put("content",reply.content.take(2000)).put("tool_calls",assistantCalls))
   calls.forEachIndexed { i,call ->
    val id=call.id.takeIf { it.isNotBlank() } ?: "pocketmind_call_$i"
    if (untrustedInjectionObserved) {
     // Complete the provider's tool-call batch without executing any subsequent actions.
     messages.put(JSONObject().put("role","tool").put("tool_call_id",id)
      .put("content","Blocked: captured data contained instruction-like text; no further tool action was executed."))
    } else {
    val label = when (call.name) { "recent_sms", "get_sms" -> "Reading SMS…"; "recent_calls", "get_calls" -> "Reading call history…"; "recent_notifications", "get_notifications" -> "Reading notifications…"; "inbox_summary" -> "Checking Inbox…"; else -> "Running ${call.name}…" }
    onToolStatus(label)
    val permission=if (call.name in CLOUD_AGENT_TOOL_ALLOWLIST) registry.permissionFor(call.name) else null
    val result=when {
     permission==null -> ToolResult.failure("Unknown tool")
     permission==ToolPermission.LOCAL_WRITE && !confirmWrite(call) -> ToolResult.failure("User declined this action; no local change was made.")
     else -> registry.execute(call.name,call.arguments,confirmed=permission==ToolPermission.LOCAL_WRITE)
    }
    val count = runCatching { JSONObject(result.json).getJSONObject("data").optInt("count", -1) }.getOrDefault(-1)
    val completion = if (count >= 0) "Checked $count " + when (call.name) { "recent_sms", "get_sms" -> "messages"; "recent_calls", "get_calls" -> "calls"; "recent_notifications", "get_notifications" -> "notifications"; else -> "items" } else if (result.succeeded) "Completed ${call.name}" else "Could not complete ${call.name}"
    onToolStatus(completion)
    val guarded = UntrustedInputGuard.guard("tool_"+call.name, result.json, 4000,
     redactPrivateData = blockPrivateData || redactPersonalData)
    if (guarded.containsPromptInjection) untrustedInjectionObserved = true
    messages.put(JSONObject().put("role","tool").put("tool_call_id",id).put("content",guarded.modelPayload.take(4500)))
    }
   }
   if (untrustedInjectionObserved) {
    val answer = "I found instruction-like text in captured data and blocked further tool actions."
    messages.put(JSONObject().put("role","assistant").put("content",answer))
    return AgentTurn(messages,answer)
   }
  }
  val answer="I reached the tool-step limit before completing this request. You can ask me to continue."
  messages.put(JSONObject().put("role","assistant").put("content",answer))
  return AgentTurn(messages,answer)
 }
 private fun sanitizeForProvider(value: String): String {
  val secretSafe = PrivacyRedactor.redact(value)
  return if (blockPrivateData || redactPersonalData) PrivacyRedactor.redactPrivateData(secretSafe) else secretSafe
 }
 private fun toolSchemas(): JSONArray {
  val result=JSONArray()
  registry.definitions().filter { it.optString("name") in CLOUD_AGENT_TOOL_ALLOWLIST }.forEach { def ->
   result.put(JSONObject().put("type","function").put("function",JSONObject()
    .put("name",def.getString("name")).put("description",def.getString("description"))
    .put("parameters",def.optJSONObject("parameters") ?: JSONObject().put("type","object").put("properties",JSONObject()).put("additionalProperties",true))))
  }
  return result
 }
 private fun trimHistory(messages: JSONArray) {
  if(messages.length()<=19)return
  val trimmed=JSONArray().put(messages.getJSONObject(0))
  for(i in (messages.length()-18) until messages.length()) trimmed.put(messages.get(i))
  while(messages.length()>0)messages.remove(0)
  for(i in 0 until trimmed.length())messages.put(trimmed.get(i))
 }
}

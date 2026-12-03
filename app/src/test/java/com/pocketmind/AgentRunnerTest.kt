package com.pocketmind
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pocketmind.data.PocketMindDatabase
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30])
class AgentRunnerTest {
 private lateinit var database: PocketMindDatabase
 private lateinit var registry: ToolRegistry
 @Before fun setUp(){val c=ApplicationProvider.getApplicationContext<Context>();database=Room.inMemoryDatabaseBuilder(c,PocketMindDatabase::class.java).allowMainThreadQueries().build();registry=ToolRegistry(database.dao())}
 @After fun tearDown(){database.close()}
 private fun config()=ProviderConfig(ProviderKind.CUSTOM,"https://example.com/v1","test-model","test-key")
 @Test fun privateDataSettingMasksContactDetailsBeforeOnlineProviderRequest()=runBlocking {
  var sent = ""
  val gateway = CompletionGateway { _,messages,_,_ ->
   sent = messages.getJSONObject(messages.length()-1).getString("content")
   ProviderReply("Masked before send", emptyList())
  }
  AgentRunner(gateway, registry, blockPrivateData = true, redactPersonalData = false)
   .runTurn(JSONArray(), "Email me at person@example.com or call +1 212 555 0199", config()) { false }
  assertFalse(sent.contains("person@example.com"))
  assertFalse(sent.contains("212 555 0199"))
  assertTrue(sent.contains("[REDACTED EMAIL]"))
  assertTrue(sent.contains("[REDACTED PHONE]"))
 }
 @Test fun disablingOptionalPrivateDataMaskingNeverDisablesSecretRedaction()=runBlocking {
  var sent = ""
  val gateway = CompletionGateway { _,messages,_,_ ->
   sent = messages.getJSONObject(messages.length()-1).getString("content")
   ProviderReply("OK", emptyList())
  }
  AgentRunner(gateway, registry, blockPrivateData = false, redactPersonalData = false)
   .runTurn(JSONArray(), "OTP 123456 and person@example.com", config()) { false }
  assertFalse(sent.contains("123456"))
  assertTrue(sent.contains("[REDACTED CODE]"))
  assertTrue(sent.contains("person@example.com"))
 }
 @Test fun completesToolRoundTripAndReturnsAssistantAnswer()=runBlocking {
  var requests=0
  val gateway=CompletionGateway { _,messages,tools,_ ->
   requests++;assertNotNull(tools)
   if(requests==1)ProviderReply("",listOf(ProviderToolCall("call-1","parse_time",JSONObject().put("expression","today"))))
   else {assertEquals("tool",messages.getJSONObject(messages.length()-1).getString("role"));ProviderReply("Today was parsed successfully.",emptyList())}
  }
  val result=AgentRunner(gateway,registry).runTurn(JSONArray(),"What is today?",config()){fail("Read-only tool must not ask for confirmation");false}
  assertEquals(2,requests);assertEquals("Today was parsed successfully.",result.response)
 }
 @Test fun writeToolCannotExecuteWhenUserDeclinesConfirmation()=runBlocking {
  val gateway=CompletionGateway { _,_,_,_->ProviderReply("",listOf(ProviderToolCall("write-1","memory_save",JSONObject().put("key","agent").put("value","must not persist")))) }
  var asked=false
  val result=AgentRunner(gateway,registry,maxRounds=1).runTurn(JSONArray(),"Remember this",config()){asked=true;false}
  assertTrue(asked);assertNull(database.dao().findMemory("agent"));assertTrue(result.messages.toString().contains("User declined"))
 }
 @Test fun writeToolExecutesOnlyAfterPositiveConfirmation()=runBlocking {
  val gateway=CompletionGateway { _,_,_,_->ProviderReply("",listOf(ProviderToolCall("write-2","memory_save",JSONObject().put("key","agent").put("value","approved")))) }
  AgentRunner(gateway,registry,maxRounds=1).runTurn(JSONArray(),"Remember this",config()){true}
  assertEquals("approved",database.dao().findMemory("agent")!!.value)
 }
 @Test fun rejectsOversizedUserMessageAndBoundsToolRounds()=runBlocking {
  val runner=AgentRunner(CompletionGateway { _,_,_,_->ProviderReply("",listOf(ProviderToolCall("c","parse_time",JSONObject().put("expression","today")))) },registry,maxRounds=1)
  val result=runner.runTurn(JSONArray(),"hello",config()){false}
  assertTrue(result.response.contains("tool-step limit"))
  assertTrue(runCatching { runBlocking { runner.runTurn(JSONArray(),"x".repeat(4001),config()){false} } }.isFailure)
 }
}
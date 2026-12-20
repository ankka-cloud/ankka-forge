package forge.agents

import com.anthropic.core.ObjectMappers
import com.anthropic.models.messages.Message
import ankka.agent.Json

/** A real tool call's arguments reach the tool (the bug in ankka 0.9.1's provider, found on an installation). */
class AnthropicModelSuite extends munit.FunSuite:

  test("a tool call's nested input is read as the JSON the model sent") {
    val wire =
      """{"id":"msg_1","type":"message","role":"assistant","model":"claude-sonnet-5-5","stop_reason":"tool_use","stop_sequence":null,
        |"usage":{"input_tokens":10,"output_tokens":20},
        |"content":[{"type":"tool_use","id":"toolu_1","name":"propose_change",
        |"input":{"request":"Run the stock room.","purpose":{"revision":1,"operations":[{"id":"get-item","method":"GET"}]}}}]}""".stripMargin
    val message  = ObjectMappers.jsonMapper().readValue(wire, classOf[Message])
    val response = AnthropicModel.withApiKey("unused").translate(message)
    val args     = response.toolCalls.head.arguments
    assertEquals(args("request").flatMap(_.asString), Some("Run the stock room."))
    assertEquals(args("purpose").flatMap(_("operations")).flatMap(_.asArray).map(_.size), Some(1))
    assert(args("purpose").exists(_.isInstanceOf[Json.Obj]))
  }

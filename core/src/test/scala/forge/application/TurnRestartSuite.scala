package forge.application

import ankka.agent.Json
import ankka.core.EntityId
import forge.domain.{Samples, Stage}
import forge.fakes.ChangeScripts
import forge.proving.Deployment

import scala.concurrent.duration.DurationInt

/** FR-057: a question interrupted by a restart ends answered or stated as not answered, never pending. */
class TurnRestartSuite extends ChangeScripts:

  private lazy val carol = builder()

  test("a turn whose agent call is interrupted ends as not answered, saying so") {
    val p = propose(carol, Samples.stock, "Run the stock room.")
    scriptBuilder(Map("src/components.ts" -> "// one\n"))
    assertEquals(ended(confirm(carol, p)).outcome.map(_.result), Some(Stage.Done))
    application.store(Deployment.Running, "widget", 5)

    application.delayMs = 4000
    model
      .expectToolCall("call_reading_operation", Json.obj("operationId" -> Json.str("list-items"), "params" -> Json.str("{}"), "query" -> Json.str("{}")))
      .expectText("Never sent.")
    val talk = conversation(carol)
    val sent = carol.post(s"/api/conversations/$talk/messages", Json.obj("text" -> Json.str("What is in stock?")).render)
    val turnId = json(sent.body())("id").flatMap(_.asString).get
    eventually("the agent is called") {
      Option.when(kit.componentClient.forEventSourcedEntity(EntityId(turnId)).call(TurnEntity.get).invoke().begun)(())
    }
    kit.restartService()
    application.delayMs = 0
    val turn = eventually("the turn ends", 60.seconds) {
      val t = kit.componentClient.forEventSourcedEntity(EntityId(turnId)).call(TurnEntity.get).invoke()
      Option.when(t.status != Turn.Pending)(t)
    }
    assertEquals(turn.status, Turn.NotAnswered)
    assert(turn.notAnsweredBecause.exists(r => r.contains("interrupted") || r.contains("time limit")), turn.toString)
  }

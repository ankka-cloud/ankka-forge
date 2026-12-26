package forge.fakes

import ankka.agent.Json
import ankka.core.EntityId
import forge.agents.BuildResult
import forge.application.{ChangeEntity, ChangeRecord, InstanceEntity, InstanceState}
import forge.domain.Purpose

import scala.concurrent.duration.DurationInt

/** How a test drives a change: a scripted Conversation proposes, a builder confirms, a scripted Builder works. */
trait ChangeScripts extends ForgeFixture:

  def json(text: String): Json = Json.parse(text).toOption.getOrElse(fail(s"not JSON: $text"))

  def conversation(browser: Client): String =
    json(browser.post("/api/conversations").body())("id").flatMap(_.asString).get

  /** Sends a message and waits for its turn to end; returns the turn's JSON. */
  def say(browser: Client, conversationId: String, text: String): Json =
    val sent = browser.post(s"/api/conversations/$conversationId/messages", Json.obj("text" -> Json.str(text)).render)
    assertEquals(sent.statusCode(), 202, sent.body())
    val turnId = json(sent.body())("id").flatMap(_.asString).get
    eventually("the turn ends") {
      val t = json(browser.get(s"/api/turns/$turnId").body())
      Option.when(!t("status").flatMap(_.asString).contains("pending"))(t)
    }

  /** A turn that proposes `purpose`, answered by the scripted Conversation; returns the proposal's id. */
  def propose(browser: Client, purpose: Purpose, request: String): String =
    model
      .expectToolCall("propose_change", Json.obj("request" -> Json.str(request), "purpose" -> Json.str(Purpose.toJson(purpose))))
      .expectText("I have proposed it. Confirm it to have it built.")
    val turn = say(browser, conversation(browser), request)
    turn("proposalId").flatMap(_.asString).getOrElse(fail(s"the turn stored no proposal: ${turn.render}"))

  /** The Builder's script: write the files, check, prove, complete. */
  def scriptBuilder(files: Map[String, String], message: String = "The change"): Unit =
    files.foreach((path, content) => model.expectToolCall("write_file", Json.obj("path" -> Json.str(path), "content" -> Json.str(content))))
    model
      .expectToolCall("check", Json.obj("message" -> Json.str(message)))
      .expectToolCall("prove", Json.obj())
      .expectCompleteTask(BuildResult("from-the-test", "Built it."))

  def reference(words: String): String = Json.obj("reference" -> Json.str(words)).render

  def confirm(browser: Client, proposalId: String, words: Option[String] = None): String =
    val confirmed = browser.post(s"/api/proposals/$proposalId/confirm", words.fold("")(reference))
    assertEquals(confirmed.statusCode(), 201, confirmed.body())
    json(confirmed.body())("id").flatMap(_.asString).get

  def change(changeId: String): ChangeRecord =
    kit.componentClient.forEventSourcedEntity(EntityId(changeId)).call(ChangeEntity.get).invoke()

  def ended(changeId: String): ChangeRecord =
    eventually("the change ends", 120.seconds) {
      val c = change(changeId)
      Option.when(c.ended)(c)
    }

  def instance: InstanceState = kit.componentClient.forEventSourcedEntity(InstanceEntity.Id).call(InstanceEntity.get).invoke()

  def explain(c: ChangeRecord): String =
    c.outcome.toString + "\n" + c.steps.map(s => s"${s.n}. [${s.kind}] ${s.summary} ${s.detail.map(_.render.take(400)).getOrElse("")}").mkString("\n")

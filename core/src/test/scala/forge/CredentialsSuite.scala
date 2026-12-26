package forge

import ankka.agent.Json
import forge.domain.{Samples, Stage}
import forge.fakes.ChangeScripts

import ch.qos.logback.classic.{Logger, LoggerContext}
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.slf4j.LoggerFactory

import scala.jdk.CollectionConverters.*

/**
 * FR-058 and FR-059: after a change and a question, no configured credential appears in anything
 * the core stores, shows, deploys, writes to the repository, or gives a model.
 */
class CredentialsSuite extends ChangeScripts:

  test("no credential reaches a model, a page, a descriptor or the repository") {
    val carol = builder()
    val p = propose(carol, Samples.stock, "Run the stock room.")
    scriptBuilder(Map("src/lib.rs" -> "// one\n"))
    val changeId = confirm(carol, p)
    assertEquals(ended(changeId).outcome.map(_.result), Some(Stage.Done))
    model
      .expectToolCall("application_status", Json.obj())
      .expectToolCall("read_change", Json.obj("changeId" -> Json.str(changeId)))
      .expectText("All is well.")
    val talk = conversation(carol)
    say(carol, talk, "How is it doing?"): Unit

    val shown = Vector(
      "/api/instance", "/api/changes", s"/api/changes/$changeId", "/api/conversations", s"/api/conversations/$talk", s"/api/proposals/$p", "/auth/me"
    ).map(carol.get(_).body())
    val toModels    = model.requests.map(_.toString)
    val deployed    = controlPlane.applies.map(_.toString)
    val repository  = github.history("main") ++ github.head("main").toVector.flatMap(_.tree.values.map(String(_, "UTF-8")))
    val everything  = (shown ++ toModels ++ deployed ++ repository).mkString("\n")
    for secret <- config.secrets do
      assert(!everything.contains(secret), s"a configured credential appeared (${secret.take(6)}…)")
    // The application's model key is a reference, never a value.
    assert(controlPlane.applies.forall(a => !a.env.contains("ANTHROPIC_API_KEY")))
  }

/** FR-009 of spec 003: the core keeps no token it was called with, and writes none to its logs. */
class ActorCredentialsSuite extends ChangeScripts:

  test("a token the core was called with is in nothing it stored, answered or logged") {
    builder("carol"): Unit
    val smith = actorFor("carol")
    val root  = LoggerFactory.getILoggerFactory.asInstanceOf[LoggerContext].getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME): Logger
    val lines = ListAppender[ILoggingEvent]()
    lines.start()
    root.addAppender(lines)
    try
      val p = propose(smith, Samples.stock, "Run the stock room.")
      scriptBuilder(Map("src/lib.rs" -> "// two\n"))
      val changeId = confirm(smith, p, Some("utterance u-1"))
      ended(changeId): Unit
      // A refused one, too: a refusal is where a token is most likely to be written down.
      val scribe = actorFor("carol", azp = "scribe")
      val bad    = scribe.get("/api/instance").body()
      val answered = Vector(s"/api/changes/$changeId", "/api/changes", s"/api/proposals/$p", "/api/conversations", "/api/instance").map(smith.get(_).body())
      val stored   = Vector(change(changeId).toString, instance.toString)
      val logged   = lines.list.asScala.toVector.flatMap(e => e.getFormattedMessage +: Option(e.getThrowableProxy).map(_.getMessage).toVector)
      val toModels = model.requests.map(_.toString)
      val everything = ((bad +: answered) ++ stored ++ logged ++ toModels).mkString("\n")
      assert(logged.nonEmpty)
      for token <- Seq(smith.token, scribe.token); part <- token.split('.').drop(1) do
        assert(!everything.contains(part), "a token the core was called with appeared")
    finally root.detachAppender(lines): Unit
  }

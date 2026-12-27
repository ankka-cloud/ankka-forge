package forge.access

import forge.OidcConfig
import forge.fakes.{Logged, Moving, TestIdentity}

import scala.concurrent.duration.{DurationInt, DurationLong}

/** Who is a builder, asked of the identity provider (specs/004-builder-under-a-leave/research.md, R5 and R6). */
class BuilderDirectorySuite extends munit.FunSuite:

  private final class Asking:
    val identity  = TestIdentity()
    val clock     = Moving()
    val directory = IdentityProviderDirectory(
      Oidc(OidcConfig(identity.issuer, identity.backchannel, "ankka-forge", "forge-client-secret-value"), None, clock),
      "forge-builder",
      clock
    )
    identity.roles("carol") = Set("forge-builder")
    identity.roles("dave") = Set("forge-application-user")
    def of(subject: String): Standing = directory.standing(subject)
    def asked(subject: String): Int   = identity.asked.toArray.count(_ == subject)

  private def asking(name: String)(body: Asking => Unit): Unit = test(name) {
    val a = Asking()
    try body(a)
    finally a.identity.stop()
  }

  asking("a builder is one who may sign in and holds the role") { a =>
    a.identity.roles("dan") = Set("forge-builder")
    a.identity.disabled += "dan"
    assertEquals(a.of("carol"), Standing.Builder)
    assertEquals(a.of("dave"), Standing.NotBuilder)
    assertEquals(a.of("dan"), Standing.NotBuilder, "someone who may no longer sign in")
    assertEquals(a.of("nobody"), Standing.NotBuilder)
    assertEquals(a.of("../carol"), Standing.NotBuilder, "a subject is one part of a path, whatever it holds")
  }

  asking("a role held through a group or another role counts") { a =>
    a.identity.roles("gina") = Set.empty
    a.identity.through("gina") = Set("forge-builder")
    assertEquals(a.of("gina"), Standing.Builder)
  }

  asking("an answer is used for a minute and no longer") { a =>
    assertEquals(a.of("carol"), Standing.Builder)
    a.identity.roles("carol") = Set.empty
    a.identity.roles("dave") = Set("forge-builder")
    a.clock.pass(50)
    assertEquals(a.of("carol"), Standing.Builder)
    assertEquals(a.asked("carol"), 1)
    a.clock.pass(10)
    assertEquals(a.of("carol"), Standing.NotBuilder)
    assertEquals(a.asked("carol"), 2)
  }

  asking("an older answer never stands in for one that did not come, and no failure is remembered") { a =>
    assertEquals(a.of("carol"), Standing.Builder)
    a.clock.pass(61)
    for status <- Seq(500, 503) do
      a.identity.instead = Some(status)
      assertEquals(a.of("carol"), Standing.Unreachable)
    a.identity.instead = None
    assertEquals(a.of("carol"), Standing.Builder)
  }

  asking("an identity provider that is not there is unreachable") { a =>
    a.identity.stop()
    assertEquals(a.of("carol"), Standing.Unreachable)
  }

  asking("a core that may not ask is told so, and asks again after a few seconds") { a =>
    a.identity.mayAsk = Some(false)
    assertEquals(a.of("carol"), Standing.NotAllowed)
    assertEquals(a.directory.obstacle(), Some(Standing.NotAllowed))
    a.identity.mayAsk = Some(true)
    assertEquals(a.of("carol"), Standing.NotAllowed)
    a.clock.pass(6)
    assertEquals(a.of("carol"), Standing.Builder)
    assertEquals(a.directory.obstacle(), None)
  }

  asking("an identity provider that does not answer where the core asks is an obstacle, not an answer") { a =>
    assertEquals(a.directory.obstacle(), None)
    a.identity.instead = Some(404)
    assertEquals(a.directory.obstacle(), Some(Standing.Unreachable))
  }

  test("an identity provider served under a path is asked under it") {
    val identity = TestIdentity("/auth")
    val clock    = Moving()
    identity.roles("carol") = Set("forge-builder")
    val oidc = Oidc(OidcConfig(identity.issuer, identity.backchannel, "ankka-forge", "forge-client-secret-value"), None, clock)
    try assertEquals(IdentityProviderDirectory(oidc, "forge-builder", clock).standing("carol"), Standing.Builder)
    finally identity.stop()
  }

  asking("a client with no service account may not ask") { a =>
    a.identity.mayAsk = None
    assertEquals(a.of("carol"), Standing.NotAllowed)
  }

  asking("the core takes a token for itself once, and again when it is about to expire") { a =>
    a.of("carol"): Unit
    a.of("dave"): Unit
    assertEquals(a.identity.grants.size, 1)
    a.clock.pass(271)
    a.of("carol"): Unit
    assertEquals(a.identity.grants.size, 2)
  }

  asking("a token of the core's own that is no longer good is replaced") { a =>
    a.of("carol"): Unit
    a.identity.forgetGrants()
    assertEquals(a.of("dave"), Standing.NotBuilder)
    assertEquals(a.identity.grants.size, 2)
  }

  asking("calls made while a question is open share its answer, and one that hangs is given up") { a =>
    a.identity.hangs = true
    val started = System.nanoTime()
    val answers = java.util.concurrent.ConcurrentLinkedQueue[Standing]()
    val calls   = (1 to 8).map(_ => Thread.ofVirtual().start(() => answers.add(a.of("carol")): Unit))
    calls.foreach(_.join())
    assert((System.nanoTime() - started).nanos < 9.seconds, "each call waited for the one before it")
    assertEquals(answers.toArray.toSet, Set[AnyRef](Standing.Unreachable))
  }

  asking("no log line holds a token") { a =>
    val logged = Logged()
    try
      a.of("carol"): Unit
      a.identity.mayAsk = Some(false)
      a.of("dave"): Unit
      a.identity.instead = Some(503)
      a.of("erin"): Unit
      assert(logged.lines.exists(_.contains("503")), logged.lines.toString)
      for token <- a.identity.grants.toArray(Array.empty[String]); line <- logged.lines do
        assert(!line.contains(token.split('.').last), line)
    finally logged.stop()
  }

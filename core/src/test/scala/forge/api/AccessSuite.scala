package forge.api

import forge.fakes.ChangeScripts

import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}

/**
 * User Story 6, the core's half (SC-011): four people, and each can do exactly what their roles
 * allow. The application's half is the access check's own tests and the probe.
 */
class AccessSuite extends ChangeScripts:

  private def person(subject: String, roles: Set[String]): Browser =
    identity.roles(subject) = roles
    Browser().signIn(subject)

  private lazy val both    = person("carol", Set("forge-builder", "forge-application-user"))
  private lazy val builder = person("dana", Set("forge-builder"))
  private lazy val user    = person("erin", Set("forge-application-user"))
  private lazy val neither = person("frank", Set.empty)
  private lazy val nobody  = Browser()

  private val reads = Seq("/api/instance", "/api/conversations", "/api/changes")

  test("a builder, with or without the other role, can read and talk to the instance") {
    for b <- Seq(both, builder); path <- reads do assertEquals(b.get(path).statusCode(), 200, path)
    assertEquals(builder.post("/api/conversations").statusCode(), 201)
  }

  test("an application user who is not a builder is refused everything under /api, and gets their token") {
    for path <- reads do assertEquals(user.get(path).statusCode(), 403, path)
    assertEquals(user.post("/api/conversations").statusCode(), 403)
    assertEquals(user.get("/auth/token").statusCode(), 200)
    val me = json(user.get("/auth/me").body())
    assertEquals(me("builder").flatMap(_.asBoolean), Some(false))
    assertEquals(me("applicationUser").flatMap(_.asBoolean), Some(true))
  }

  test("a person with neither role is refused, and someone not signed in is asked to sign in") {
    for path <- reads do
      assertEquals(neither.get(path).statusCode(), 403, path)
      assertEquals(nobody.get(path).statusCode(), 401, path)
    assertEquals(nobody.get("/auth/token").statusCode(), 401)
  }

  test("a POST without the page's CSRF value is refused") {
    assertEquals(both.send("POST", "/api/conversations", csrf = false).statusCode(), 403)
    assertEquals(both.post("/api/conversations").statusCode(), 201)
  }

  test("a role withdrawn at the identity provider stops being honoured when the token is next refreshed") {
    identity.lifetimeSeconds = 31
    val gwen = person("gwen", Set("forge-builder"))
    assertEquals(gwen.get("/api/instance").statusCode(), 200)
    identity.roles("gwen") = Set.empty
    Thread.sleep(2000) // within 30 seconds of expiry the core refreshes before answering
    assertEquals(gwen.get("/api/instance").statusCode(), 403)
    identity.lifetimeSeconds = 300
  }

  test("the page and its assets are served to anyone; nothing else is") {
    val page = nobody.get("/")
    assertEquals(page.statusCode(), 200)
    assert(page.body().contains("/assets/app.js"))
    assertEquals(nobody.get("/assets/app.js").headers().firstValue("content-type").orElse(""), "text/javascript; charset=UTF-8")
    assertEquals(nobody.get("/assets/application.conf").statusCode(), 404)
  }

  test("a sign-in asked to return elsewhere returns home") {
    identity.atBrowser = "carol"
    val b     = Browser()
    val start = b.get("/auth/sign-in?return=//evil.example")
    val back  = HttpClient.newHttpClient().send(
      HttpRequest.newBuilder(URI.create(start.headers().firstValue("location").get())).build(),
      HttpResponse.BodyHandlers.ofString()
    )
    val done = b.get(back.headers().firstValue("location").get())
    assertEquals(done.headers().firstValue("location").orElse(""), "/")
  }

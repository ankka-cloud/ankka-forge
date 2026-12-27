package forge.fakes

import ankka.agent.{AgentRuntime, TestModelProvider}
import ankka.http.{Caller, HttpServer}
import ankka.runtime.{ProjectionRuntime, TimerRuntime}
import ankka.testkit.AnkkaTestKit
import forge.*
import forge.access.{IdentityProviderDirectory, Oidc}
import forge.template.Template

import java.net.{ServerSocket, URI}
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.time.{Clock, Duration}
import scala.concurrent.duration.{DurationInt, FiniteDuration}

/**
 * The whole core in one process, over real HTTP on loopback, against fakes of everything outside
 * it: GitHub, the control plane, the identity provider and the application. The model is scripted.
 */
trait ForgeFixture extends munit.FunSuite:

  override val munitTimeout: FiniteDuration = 5.minutes

  protected val model                   = TestModelProvider()
  protected lazy val identity           = TestIdentity()
  protected lazy val platform           = TestPlatform()
  /** The clock an answer about a person ages by. */
  protected val answersClock            = Moving()
  protected lazy val github             = FakeGitHub()
  protected lazy val controlPlane       = FakeControlPlane()
  protected lazy val application        = FakeApplication(controlPlane, "application", "application-proving-1")
  protected var kit: AnkkaTestKit       = null
  protected var baseUrl: String         = ""
  private val port: Int                 = { val s = new ServerSocket(0); try s.getLocalPort finally s.close() }

  /** Limits a suite can lower. */
  protected def limits: LimitsConfig = LimitsConfig(changeAttempts = 12, changeTokens = 15_000_000L, changeMinutes = 45, turnToolCalls = 30, turnSeconds = 120)

  protected def template: Template = Template.bundled

  /** How long a check run may take before it is a failed step; a suite can shorten it. */
  protected def waitCheckRun: FiniteDuration = 1.minute

  protected lazy val config: Config = Config(
    project = "shop",
    application = "application",
    provingEpoch = 1,
    github = GitHubConfig("forge-test", "application", "ghp_testtokentesttokentesttoken00", "forge-test", "ghp_registrytokenregistrytoken00"),
    controlPlane = "http://unused",
    deployToken = "ankka_0123456789abcdef_" + ("ab" * 32),
    oidc = OidcConfig(identity.issuer, identity.backchannel, "ankka-forge", "forge-client-secret-value"),
    builderRole = "forge-builder",
    applicationRole = "forge-application-user",
    publicUrl = s"http://127.0.0.1:$port",
    broker = None,
    modelKey = "sk-ant-test-model-key-value",
    models = Models("m", "m", "m"),
    applicationModel = None,
    applicationSecret = Some("forge-application"),
    limits = limits,
    sweepSample = 25,
    waitCheckRun = waitCheckRun,
    waitRollout = 1.minute,
    serviceTls = None,
    coreService = "forge",
    actors = Set("smith"),
    actingServices = Set(ActingServiceName("meetings", "smith"))
  )

  protected def pace: Wiring.Pace = Wiring.Pace(
    writing = 200.millis,
    checkRun = 200.millis,
    rollout = 200.millis,
    retry = 300.millis,
    toolPoll = 200.millis,
    heartbeat = 1.second,
    giveUpAfter = 3.seconds
  )

  /** Runs `body` with the core configured to admit `actors`: the routes read the configuration per call. */
  protected def admitting[A](actors: Set[String])(body: => A): A = configured(config.copy(actors = actors))(body)

  /** Runs `body` with the core configured otherwise, and nothing remembered about anyone. */
  protected def configured[A](as: Config)(body: => A): A =
    Wiring.set(wiring(as))
    try body
    finally Wiring.set(wiring(config))

  private val timers = TimerRuntime(pollInterval = 200.millis)

  private def wiring(config: Config): Wiring =
    val oidc = Oidc(config.oidc, None)
    Wiring(
      config = config,
      github = github,
      controlPlane = controlPlane,
      oidc = oidc,
      builders = IdentityProviderDirectory(oidc, config.builderRole, answersClock),
      application = application,
      template = template,
      models = Wiring.ModelProviders(model, model, model),
      clock = Clock.systemUTC(),
      timers = () => timers.timerScheduler,
      client = () => kit.componentClient,
      pace = pace
    )

  override def beforeAll(): Unit =
    Wiring.set(wiring(config))
    val server = HttpServer.at("127.0.0.1", port)(Forge.endpoints*)
    val agents = AgentRuntime.withDefaultModel(model, modelTimeout = 30.seconds)
    kit = AnkkaTestKit.start(
      Forge.components ++ Forge.wiredComponents ++ agents.descriptors,
      Seq(ProjectionRuntime(), timers, agents, server),
      settings = platform.settings
    )
    baseUrl = s"http://127.0.0.1:$port"

  override def afterAll(): Unit =
    if kit != null then kit.stop()
    identity.stop()
    platform.stop()

  override def beforeEach(context: BeforeEach): Unit = model.reset()

  // ── a browser ───────────────────────────────────────────────────────────

  private val http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(5)).build()

  /** Whoever calls the core for a person: their browser, or an actor with their token. */
  trait Client:
    def get(path: String): HttpResponse[String]
    def post(path: String, body: String = ""): HttpResponse[String]

  /** A program that calls the core with a person's token: no cookie, no CSRF value. */
  final class Actor(val token: String, scheme: String = "Bearer") extends Client:

    def request(path: String): HttpRequest.Builder =
      HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(Duration.ofSeconds(60)).header("Authorization", s"$scheme $token")

    def send(method: String, path: String, body: Option[String] = None, cookie: Option[String] = None): HttpResponse[String] =
      val b = request(path)
      cookie.foreach(b.header("Cookie", _))
      body.foreach(_ => b.header("Content-Type", "application/json"))
      http.send(b.method(method, body.fold(HttpRequest.BodyPublishers.noBody())(HttpRequest.BodyPublishers.ofString)).build(), HttpResponse.BodyHandlers.ofString())

    def get(path: String): HttpResponse[String]                     = send("GET", path)
    def post(path: String, body: String = ""): HttpResponse[String] = send("POST", path, Option(body).filter(_.nonEmpty))

  /**
   * A stream being read: every event so far, as its name and its JSON, and whether it has ended.
   * `close` drops the connection, as a network would.
   */
  final class Follower(response: HttpResponse[java.io.InputStream]):
    private val received       = java.util.concurrent.CopyOnWriteArrayList[(String, ankka.agent.Json)]()
    @volatile var ended        = false
    val status: Int            = response.statusCode()
    private val reading = Thread.ofVirtual().start { () =>
      val lines = java.io.BufferedReader(java.io.InputStreamReader(response.body(), "UTF-8"))
      var name  = ""
      var data  = Option.empty[String]
      try
        Iterator.continually(lines.readLine()).takeWhile(_ != null).foreach { line =>
          if line.startsWith("event:") then name = line.drop(6).trim
          else if line.startsWith("data:") then data = Some(line.drop(5))
          else if line.isEmpty then // the event is whole; its fields come in either order
            data.foreach(d => received.add(name -> ankka.agent.Json.parse(d).toOption.get))
            name = ""
            data = None
        }
        ended = true
      catch case _: java.io.IOException => ()
    }
    def events: Vector[(String, ankka.agent.Json)] = received.toArray(Array.empty[(String, ankka.agent.Json)]).toVector
    def named(name: String): Vector[ankka.agent.Json] = events.collect { case (`name`, j) => j }
    def steps: Vector[Int]     = named("step").flatMap(_("n")).flatMap(_.asDouble).map(_.toInt)
    def stages: Vector[String] = named("stage").flatMap(_("stage")).flatMap(_.asString)
    def outcome: Option[String] = named("outcome").headOption.flatMap(_("outcome")).flatMap(_("result")).flatMap(_.asString)
    def close(): Unit =
      response.body().close()
      reading.join(5000): Unit

  /** Follows `changeId` with whatever credentials `request` puts on the call. */
  def follow(changeId: String, after: Option[Int] = None)(credentials: HttpRequest.Builder => HttpRequest.Builder): Follower =
    val uri = URI.create(s"$baseUrl/api/changes/$changeId/steps${after.fold("")(n => s"?after=$n")}")
    Follower(http.send(credentials(HttpRequest.newBuilder(uri)).GET().build(), HttpResponse.BodyHandlers.ofInputStream()))

  /** An actor carrying a token of `subject` that names `azp`. */
  def actorFor(subject: String, azp: String = "smith", expiresIn: Long = 300): Actor =
    Actor(identity.token(subject, expiresIn = expiresIn, azp = Some(azp)))

  /** Every leave token a test called with, admitted or refused. */
  protected val leaveTokensUsed = java.util.concurrent.ConcurrentLinkedQueue[String]()

  /** A service of the installation that calls the core with a leave token, as `from` when that is another. */
  final class ActingService(val token: String, from: Caller) extends Client:
    leaveTokensUsed.add(token): Unit

    /** The credentials of a call: the token, and which workload sent it. */
    def credentials(b: HttpRequest.Builder): HttpRequest.Builder =
      val (name, value) = kit.asCaller(from)
      b.header("Authorization", s"Bearer $token").header(name, value)

    def send(method: String, path: String, body: Option[String] = None, headers: Map[String, String] = Map.empty): HttpResponse[String] =
      val b = credentials(HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(Duration.ofSeconds(60)))
      headers.foreach(b.header(_, _))
      body.foreach(_ => b.header("Content-Type", "application/json"))
      http.send(b.method(method, body.fold(HttpRequest.BodyPublishers.noBody())(HttpRequest.BodyPublishers.ofString)).build(), HttpResponse.BodyHandlers.ofString())

    def get(path: String): HttpResponse[String]                     = send("GET", path)
    def post(path: String, body: String = ""): HttpResponse[String] = send("POST", path, Option(body).filter(_.nonEmpty))

  val TheSmith: Caller.Service  = Caller.Service("meetings", "smith")
  val TheScribe: Caller.Service = Caller.Service("meetings", "scribe")

  /** `service` with a leave token of `person`'s, fresh from the platform. */
  def underLeave(person: String, service: Caller.Service = TheSmith, expiresIn: Long = 300): ActingService =
    ActingService(platform.leaveToken(person, service, identity.issuer, expiresIn), service)

  /** One person's browser: keeps the session cookie and the CSRF value. */
  final class Browser extends Client:
    var cookie: Option[String] = None
    var csrf: String           = ""

    def send(method: String, path: String, body: Option[String] = None, csrf: Boolean = true): HttpResponse[String] =
      val b = HttpRequest.newBuilder(URI.create(if path.startsWith("http") then path else baseUrl + path)).timeout(Duration.ofSeconds(60))
      cookie.foreach(c => b.header("Cookie", c))
      if csrf && this.csrf.nonEmpty then b.header("X-Forge-Csrf", this.csrf)
      body.foreach(_ => b.header("Content-Type", "application/json"))
      val response = http.send(b.method(method, body.fold(HttpRequest.BodyPublishers.noBody())(HttpRequest.BodyPublishers.ofString)).build(), HttpResponse.BodyHandlers.ofString())
      response.headers().allValues("set-cookie").forEach { c =>
        val pair = c.takeWhile(_ != ';')
        cookie = if pair.endsWith("=") then None else Some(pair)
      }
      response

    def get(path: String): HttpResponse[String]                      = send("GET", path)
    def post(path: String, body: String = ""): HttpResponse[String]  = send("POST", path, Option(body).filter(_.nonEmpty))

    /** Signs in as `subject`, following the redirects through the identity provider. */
    def signIn(subject: String): Browser =
      identity.atBrowser = subject
      val start = get("/auth/sign-in?return=/")
      val atIdp = start.headers().firstValue("location").get()
      val back  = http.send(HttpRequest.newBuilder(URI.create(atIdp)).GET().build(), HttpResponse.BodyHandlers.ofString())
      val done  = get(back.headers().firstValue("location").get())
      assertEquals(done.statusCode(), 303, done.body())
      val me = get("/auth/me")
      if me.statusCode() == 200 then
        csrf = ankka.agent.Json.parse(me.body()).toOption.flatMap(_("csrf")).flatMap(_.asString).getOrElse("")
      this

  def builder(subject: String = "carol"): Browser =
    identity.roles(subject) = Set("forge-builder", "forge-application-user")
    Browser().signIn(subject)

  def eventually[A](what: String, within: FiniteDuration = 60.seconds)(check: => Option[A]): A =
    kit.eventually(what, within)(check)

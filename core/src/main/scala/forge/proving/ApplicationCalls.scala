package forge.proving

import ankka.agent.Json
import ankka.sdk.{ServiceClients, ServiceIdentityMismatch, ServiceUnresolvable}

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** Which deployment a call goes to. */
enum Deployment:
  case Running, Proving

/** Who the core says it is calling as (research.md R7). */
enum CallAs:
  /** The core itself: admitted to routes that only read. */
  case Core
  /** A stand-in user, honoured by the proving copy only. */
  case StandIn(name: String)
  /** A caller with no credentials, at a route's own path: every route must refuse it with 401. */
  case Probe

final case class AppResponse(status: Int, contentType: String, body: String):
  def json: Option[Json] = Json.parse(body).toOption

final case class AppUnavailable(message: String) extends RuntimeException(message):
  override def fillInStackTrace(): Throwable = this

/** Calls to the application, as the core, through the platform's service client. */
trait ApplicationCalls:
  def call(
      to: Deployment,
      as: CallAs,
      method: String,
      path: String,
      query: Map[String, String] = Map.empty,
      body: Option[Json] = None
  ): AppResponse

object ApplicationCalls:
  val StandInHeader = "x-forge-stand-in"

  /** The forge's own endpoint in the application, open to the core alone (forge/src/api.rs). */
  val ForgePrefix = "/_forge"

  /** Where, under it, the application serves every route to the core. */
  val CallPrefix = s"$ForgePrefix/call"

  def headers(as: CallAs): Seq[(String, String)] = as match
    case CallAs.StandIn(name) => Seq(StandInHeader -> name)
    case CallAs.Core | CallAs.Probe => Nil

  /**
   * The path a call goes to. A route is served twice by one handler: at its own path, which the
   * platform opens to a person's verified token alone, and under the forge's prefix, which it
   * opens to the core alone. The core and its stand-in users go in by the second. The probe
   * goes to the first, with nothing, which is what must be refused.
   */
  def target(as: CallAs, path: String): String = as match
    case CallAs.Probe                                              => path
    case _ if path == ForgePrefix || path.startsWith(s"$ForgePrefix/") => path
    case _                                                         => CallPrefix + path

  def pathWithQuery(path: String, query: Map[String, String]): String =
    if query.isEmpty then path
    else
      path + "?" + query.toVector.sortBy(_._1)
        .map((k, v) => s"${URLEncoder.encode(k, StandardCharsets.UTF_8)}=${URLEncoder.encode(v, StandardCharsets.UTF_8)}")
        .mkString("&")

/**
 * The service client presents the core's certificate, so the platform and the application's access
 * check see the calling service as the core, established from the connection, not a header.
 */
final class ServiceClientCalls(services: () => ServiceClients, running: String, proving: String) extends ApplicationCalls:

  def call(
      to: Deployment,
      as: CallAs,
      method: String,
      path: String,
      query: Map[String, String],
      body: Option[Json]
  ): AppResponse =
    val name = to match
      case Deployment.Running => running
      case Deployment.Proving => proving
    try
      val response = services()(name).request(
        method,
        ApplicationCalls.pathWithQuery(ApplicationCalls.target(as, path), query),
        body.map(_.render.getBytes(StandardCharsets.UTF_8)),
        body.map(_ => "application/json"),
        ApplicationCalls.headers(as)
      )
      AppResponse(response.status, response.contentType, response.text)
    catch
      case failure: ServiceUnresolvable     => throw AppUnavailable(s"the application could not be reached: ${failure.reason}")
      case failure: ServiceIdentityMismatch => throw AppUnavailable(s"the application could not be verified: ${failure.detail}")
      case _: java.net.http.HttpTimeoutException => throw AppUnavailable("the application did not answer in time")
      case failure: java.io.IOException     => throw AppUnavailable(s"the application did not answer (${failure.getClass.getSimpleName})")

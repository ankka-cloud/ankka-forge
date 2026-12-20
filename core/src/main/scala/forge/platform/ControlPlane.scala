package forge.platform

import com.github.plokhotnyuk.jsoniter_scala.core.{readFromString, writeToString, JsonValueCodec}
import ankka.controlplane.api.*
import ankka.controlplane.api.Wire.given
import ankka.core.Codecs
import ankka.runtime.RotatingTls

import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Path
import java.time.Duration
import javax.net.ssl.SSLContext
import scala.concurrent.duration.DurationInt

/** The control plane, for the core's one project, as a member of the organization (research.md R4, R10). */
trait ControlPlane:
  def service(name: String): Option[ServiceStatus]
  def apply(descriptor: ServiceDescriptor): ServiceStatus
  def expose(name: String): ServiceStatus
  /** Stops a service without deleting it or its data: what "putting back" is when there is nothing to put back. */
  def pause(name: String): ServiceStatus
  def history(name: String): Vector[HistoryEntry]
  def setRegistry(server: String, username: String, password: String): Unit

/**
 * A request the control plane refused or could not answer. `unavailable` is retried; everything
 * else is an answer. The control plane's own words are kept, verbatim, because a builder is shown
 * them (spec, Edge Cases: "the instance reports what the platform said, verbatim").
 */
final case class ControlPlaneFailure(kind: String, status: Int, message: String)
    extends RuntimeException(s"the control plane: $message"):
  override def fillInStackTrace(): Throwable = this

object ControlPlaneFailure:
  val NotFound    = "not-found"
  val Conflict    = "conflict"
  val Refused     = "refused"
  val Invalid     = "invalid"
  val Unavailable = "unavailable"

/**
 * The control plane over HTTP with the wire types the CLI uses. In a cluster it is called at its
 * in-cluster address, presenting this service's certificate and accepting only the control plane's
 * (`ankka://platform/controlplane`), as ankka-cloud does; the client is rebuilt when cert-manager
 * renews either certificate.
 */
final class ControlPlaneClient(base: String, project: String, token: String, serviceTls: Option[Path])
    extends ControlPlane:

  private val tls = serviceTls.filter(_ => base.startsWith("https://")).map(dir => RotatingTls(dir, 1.minute))
  @volatile private var cached: Option[(SSLContext, HttpClient)] = None
  private lazy val plain = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()

  private def http: HttpClient =
    tls match
      case None => plain
      case Some(t) =>
        val context = t.contextRequiring(ControlPlaneClient.ControlPlaneUri)
        cached match
          case Some((c, client)) if c eq context => client
          case _ =>
            val fresh = HttpClient.newBuilder().sslContext(context).connectTimeout(Duration.ofSeconds(5)).build()
            cached = Some((context, fresh))
            fresh

  private val root = s"${base.stripSuffix("/")}/services/${segment(project)}"

  private def send(method: String, url: String, body: Option[String]): HttpResponse[String] =
    val builder = HttpRequest
      .newBuilder(URI.create(url))
      .timeout(Duration.ofSeconds(20))
      .header("Authorization", s"Bearer $token")
      .header("Accept", "application/json")
    val request = body match
      case Some(b) => builder.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(b))
      case None    => builder.method(method, HttpRequest.BodyPublishers.noBody())
    try http.send(request.build(), HttpResponse.BodyHandlers.ofString())
    catch
      case failure: java.io.IOException =>
        throw ControlPlaneFailure(
          ControlPlaneFailure.Unavailable,
          0,
          s"could not reach the control plane (${failure.getClass.getSimpleName})"
        )

  private def answer[A: JsonValueCodec](response: HttpResponse[String]): A =
    if response.statusCode() / 100 == 2 then readFromString[A](response.body())
    else throw ControlPlaneClient.failure(response)

  def service(name: String): Option[ServiceStatus] =
    val response = send("GET", s"$root/${segment(name)}", None)
    if response.statusCode() == 404 then None else Some(answer[ServiceStatus](response))

  def apply(descriptor: ServiceDescriptor): ServiceStatus =
    answer[ServiceStatus](send("PUT", s"$root/${segment(descriptor.name)}", Some(writeToString(descriptor))))

  def expose(name: String): ServiceStatus =
    answer[ServiceStatus](send("POST", s"$root/${segment(name)}/expose", None))

  def pause(name: String): ServiceStatus =
    answer[ServiceStatus](send("POST", s"$root/${segment(name)}/pause", None))

  def history(name: String): Vector[HistoryEntry] =
    answer[Vector[HistoryEntry]](send("GET", s"$root/${segment(name)}/history", None))

  def setRegistry(server: String, username: String, password: String): Unit =
    val response = send(
      "PUT",
      s"${base.stripSuffix("/")}/projects/${segment(project)}/registry",
      Some(writeToString(SetRegistry(server, username, password)))
    )
    if response.statusCode() / 100 != 2 then throw ControlPlaneClient.failure(response)

  private def segment(value: String): String = java.net.URLEncoder.encode(value, UTF_8).replace("+", "%20")

object ControlPlaneClient:
  /** Who the control plane is, as its certificate names it. */
  val ControlPlaneUri = "ankka://platform/controlplane"

  private final case class Problem(status: Int = 0, error: String = "")
  private given JsonValueCodec[Problem] = Codecs.make

  def failure(response: HttpResponse[String]): ControlPlaneFailure =
    val message =
      try readFromString[Problem](response.body()).error
      catch case _: Exception => response.body().take(300)
    val kind = response.statusCode() match
      case 404             => ControlPlaneFailure.NotFound
      case 409             => ControlPlaneFailure.Conflict
      case 400             => ControlPlaneFailure.Invalid
      case 401 | 403       => ControlPlaneFailure.Refused
      case s if s >= 500   => ControlPlaneFailure.Unavailable
      case _               => ControlPlaneFailure.Refused
    ControlPlaneFailure(kind, response.statusCode(), if message.nonEmpty then message else s"HTTP ${response.statusCode()}")

  /** A rollout is done when the platform says Ready, confirmed, at the generation the apply returned. */
  def readyAt(status: ServiceStatus, generation: Long): Boolean =
    status.lifecycle == ServiceLifecycle.Ready && status.confirmed && status.generation >= generation

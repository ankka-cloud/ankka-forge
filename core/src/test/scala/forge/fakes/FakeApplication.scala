package forge.fakes

import ankka.agent.Json
import forge.proving.*

import scala.collection.mutable

/**
 * The application, as the core calls it: request 1 of the reference journey (stock), one store per
 * deployment, behind the same access rules as `forge/src/access.rs`. What a version does is decided by
 * the image the fake control plane last applied to that deployment, so a test can deploy a broken
 * version and see the core put the previous one back.
 */
final class FakeApplication(controlPlane: FakeControlPlane, running: String, proving: String) extends ApplicationCalls:

  final case class Call(to: Deployment, as: CallAs, method: String, path: String, status: Int)

  private val stores = mutable.Map[Deployment, mutable.Map[String, Int]](
    Deployment.Running -> mutable.Map.empty,
    Deployment.Proving -> mutable.Map.empty
  )
  val calls: mutable.Buffer[Call] = mutable.ArrayBuffer.empty

  /** A version that cannot read what an earlier one stored, on a deployment: its reads answer 500. */
  @volatile var unreadable: (Deployment, String) => Boolean = (_, _) => false
  /** A version with a route that answers a caller with no credentials. */
  @volatile var leaky: String => Boolean = _ => false
  /** A version whose receive does nothing: it fails its acceptance checks. */
  @volatile var forgetful: String => Boolean = _ => false

  /** How long every call takes, for a turn that must reach its deadline. */
  @volatile var delayMs: Long = 0

  def reset(): Unit =
    delayMs = 0
    unreadable = (_, _) => false
    leaky = _ => false
    forgetful = _ => false

  private def image(to: Deployment): String =
    controlPlane.status(if to == Deployment.Running then running else proving).map(_.image).getOrElse("")

  /** Puts a record straight into a deployment's store, as a person would have through the application. */
  def store(to: Deployment, id: String, stock: Int): Unit = synchronized(stores(to)(id) = stock)
  def stored(to: Deployment): Map[String, Int] = synchronized(stores(to).toMap)

  private val item = """/items/([^/?]+)""".r
  private val stock = """/items/([^/?]+)/stock""".r

  def call(to: Deployment, as: CallAs, method: String, path: String, query: Map[String, String], body: Option[Json]): AppResponse =
    if delayMs > 0 then Thread.sleep(delayMs)
    synchronized {
      val response = answer(to, as, method, path, body)
      calls += Call(to, as, method, path, response.status)
      response
    }

  private def json(status: Int, j: Json) = AppResponse(status, "application/json", j.render)
  private def text(status: Int, t: String) = AppResponse(status, "text/plain", t)

  private def answer(to: Deployment, as: CallAs, method: String, path: String, body: Option[Json]): AppResponse =
    val img = image(to)
    if img.isEmpty then throw AppUnavailable(s"nothing is deployed to $to")
    if path == "/_forge/spec" then
      return json(200, Json.obj(
        "template" -> Json.str("1"),
        "sdk" -> Json.str("0.22.0"),
        "routes" -> Json.Arr(Vector(
          Json.obj("method" -> Json.str("POST"), "path" -> Json.str("/items/{itemId}/stock"), "streaming" -> Json.bool(false), "changes" -> Json.bool(true)),
          Json.obj("method" -> Json.str("GET"), "path" -> Json.str("/items/{itemId}"), "streaming" -> Json.bool(false), "changes" -> Json.bool(false)),
          Json.obj("method" -> Json.str("GET"), "path" -> Json.str("/items"), "streaming" -> Json.bool(false), "changes" -> Json.bool(false)),
          Json.obj("method" -> Json.str("GET"), "path" -> Json.str("/low-stock"), "streaming" -> Json.bool(false), "changes" -> Json.bool(false))
        )),
        "components" -> Json.Arr(Vector.empty),
        "topics" -> Json.obj("consumes" -> Json.Arr(Vector.empty), "produces" -> Json.Arr(Vector.empty))
      ))
    // The access check, as forge/src/access.rs decides it.
    val changing = method != "GET"
    as match
      case CallAs.Probe =>
        if leaky(img) && path == "/items" then return json(200, Json.Arr(Vector.empty))
        return text(401, "no credentials")
      case CallAs.StandIn(_) if to == Deployment.Running => return text(403, "stand-in users are honoured by the proving copy only")
      case CallAs.Core if changing                        => return text(403, "the forge may only read")
      case _ => ()
    val s = stores(to)
    (method, path) match
      case ("POST", stock(id)) =>
        val q = body.flatMap(_("quantity")).flatMap(_.asDouble).map(_.toInt).getOrElse(0)
        if q < 1 then text(400, "receive at least one")
        else
          if !forgetful(img) then s(id) = s.getOrElse(id, 0) + q
          AppResponse(204, "", "")
      case ("GET", "/items") =>
        json(200, Json.Arr(s.toVector.sortBy(_._1).map((id, n) => Json.obj("id" -> Json.str(id), "stock" -> Json.num(n)))))
      case ("GET", "/low-stock") =>
        json(200, Json.Arr(s.toVector.filter(_._2 < 3).sortBy(_._1).map((id, n) => Json.obj("id" -> Json.str(id), "stock" -> Json.num(n)))))
      case ("GET", item(id)) =>
        if unreadable(to, img) then text(500, "replay of event 1 failed: missing required field")
        else s.get(id).fold(text(404, "no such item"))(n => json(200, Json.obj("id" -> Json.str(id), "stock" -> Json.num(n))))
      case _ => text(404, "no such route")

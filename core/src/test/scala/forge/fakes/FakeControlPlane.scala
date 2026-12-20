package forge.fakes

import ankka.controlplane.api.*
import forge.platform.{ControlPlane, ControlPlaneFailure}

import scala.collection.mutable

/**
 * An installation's control plane in memory: an apply makes a new generation, which reads as
 * rolling out for a few reads and then ready, unless the test says the image never becomes ready.
 */
final class FakeControlPlane extends ControlPlane:

  final case class Applied(name: String, image: String, generation: Long, env: Map[String, String])

  private val statuses = mutable.Map.empty[String, ServiceStatus]
  private val reads    = mutable.Map.empty[String, Int]
  val applies: mutable.Buffer[Applied]    = mutable.ArrayBuffer.empty
  val calls: mutable.Buffer[String]       = mutable.ArrayBuffer.empty
  val registry: mutable.Buffer[String]    = mutable.ArrayBuffer.empty

  /** An image that never becomes ready: its rollout reads Failed with this detail. */
  @volatile var failing: String => Option[String] = _ => None
  @volatile var readsUntilReady: Int              = 1
  @volatile var unavailable: Boolean              = false
  /** Holds a service's rollout until released: a test's way of stopping a change in a stage. */
  @volatile var held: Set[String]                 = Set.empty
  /** Holds the rollout of these images, wherever they are applied. */
  @volatile var heldImages: Set[String]           = Set.empty
  /** Refuses to expose until released. */
  @volatile var exposeHeld: Boolean               = false

  private def guard(): Unit =
    if unavailable then throw ControlPlaneFailure(ControlPlaneFailure.Unavailable, 0, "could not reach the control plane (in the test)")

  def service(name: String): Option[ServiceStatus] = synchronized {
    guard()
    calls += s"get $name"
    statuses.get(name).map { s =>
      if s.lifecycle == ServiceLifecycle.UpdateInProgress then
        val n = reads.getOrElse(name, 0) + 1
        reads(name) = n
        val next =
          failing(s.image) match
            case Some(detail) => s.copy(lifecycle = ServiceLifecycle.Failed, detail = Some(detail))
            case None if n >= readsUntilReady && !held.contains(name) && !heldImages.contains(s.image) => s.copy(lifecycle = ServiceLifecycle.Ready, readyInstances = 1)
            case None => s
        statuses(name) = next
        next
      else s
    }
  }

  def apply(descriptor: ServiceDescriptor): ServiceStatus = synchronized {
    guard()
    val generation = statuses.get(descriptor.name).map(_.generation + 1).getOrElse(1L)
    val env = descriptor.service.env.flatMap(e => e.value.map(e.name -> _)).toMap
    applies += Applied(descriptor.name, descriptor.service.image, generation, env)
    calls += s"apply ${descriptor.name} ${descriptor.service.image}"
    reads(descriptor.name) = 0
    val status = statuses.get(descriptor.name) match
      case Some(s) => s.copy(lifecycle = ServiceLifecycle.UpdateInProgress, generation = generation, image = descriptor.service.image, paused = false, detail = None)
      case None => ServiceStatus(descriptor.name, "shop", ServiceLifecycle.UpdateInProgress, generation, descriptor.service.image, 0, 1, hosting = "process")
    statuses(descriptor.name) = status
    status
  }

  def expose(name: String): ServiceStatus = synchronized {
    guard()
    if exposeHeld then throw ControlPlaneFailure(ControlPlaneFailure.Unavailable, 0, "held by the test")
    calls += s"expose $name"
    val s = statuses.getOrElse(name, throw ControlPlaneFailure(ControlPlaneFailure.NotFound, 404, s"service '$name' not found"))
    val exposed = s.copy(exposed = true, hostname = Some(s"https://$name-shop.example"))
    statuses(name) = exposed
    exposed
  }

  def pause(name: String): ServiceStatus = synchronized {
    guard()
    calls += s"pause $name"
    val s = statuses.getOrElse(name, throw ControlPlaneFailure(ControlPlaneFailure.NotFound, 404, s"service '$name' not found"))
    val paused = s.copy(paused = true, lifecycle = ServiceLifecycle.Paused)
    statuses(name) = paused
    paused
  }

  def history(name: String): Vector[HistoryEntry] = synchronized {
    applies.filter(_.name == name).map(a => HistoryEntry("applied", a.generation)).toVector
  }

  def setRegistry(server: String, username: String, password: String): Unit = synchronized {
    guard()
    registry += s"$server $username"
  }

  def appliesTo(name: String): Vector[Applied] = synchronized(applies.filter(_.name == name).toVector)
  def status(name: String): Option[ServiceStatus] = synchronized(statuses.get(name))

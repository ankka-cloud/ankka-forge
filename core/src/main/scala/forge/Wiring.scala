package forge

import ankka.agent.ModelProvider
import ankka.sdk.{ComponentClient, TimerScheduler}
import forge.access.{BuilderDirectory, Oidc}
import forge.github.GitHub
import forge.platform.ControlPlane
import forge.proving.ApplicationCalls
import forge.template.Template

import java.time.Clock
import scala.concurrent.duration.{DurationInt, FiniteDuration}

/**
 * What the core's components need that is not a component: the configuration, the clients of the
 * outside world, the template, the models and the timer scheduler. The runtime creates the
 * components, so they read their collaborators from here, as ankka-cloud's do; `Forge.services`
 * sets it before the service starts, and a test sets it with fakes.
 */
final class Wiring(
    val config: Config,
    val github: GitHub,
    val controlPlane: ControlPlane,
    val oidc: Oidc,
    val builders: BuilderDirectory,
    val application: ApplicationCalls,
    val template: Template,
    val models: Wiring.ModelProviders,
    val clock: Clock,
    val timers: () => TimerScheduler,
    val client: () => ComponentClient,
    val pace: Wiring.Pace = Wiring.Pace()
)

object Wiring:

  /**
   * A follower's stream: how often it reads the change, how long it may be quiet before it says it is
   * still open, and how long one opened with a session is held.
   */
  final case class Follow(
      tick: FiniteDuration = 500.millis,
      quiet: FiniteDuration = 15.seconds,
      longest: FiniteDuration = 60.minutes
  )

  final case class ModelProviders(builder: ModelProvider, conversation: ModelProvider, judge: ModelProvider)

  /**
   * How often the change workflow looks again while it waits: for the agent, for a check run, for a
   * rollout, and before retrying a dependency it could not reach. Tests go faster.
   */
  final case class Pace(
      writing: FiniteDuration = 3.seconds,
      checkRun: FiniteDuration = 10.seconds,
      rollout: FiniteDuration = 5.seconds,
      retry: FiniteDuration = 10.seconds,
      toolPoll: FiniteDuration = 2.seconds,
      heartbeat: FiniteDuration = 5.seconds,
      giveUpAfter: FiniteDuration = 10.minutes,
      follow: Follow = Follow()
  )

  @volatile private var wired: Option[Wiring] = None

  def set(w: Wiring): Unit = wired = Some(w)

  def current: Wiring =
    wired.getOrElse(throw IllegalStateException("the forge's components were created before Wiring.set"))

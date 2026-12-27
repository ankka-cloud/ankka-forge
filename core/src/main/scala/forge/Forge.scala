package forge

import ankka.agent.{AgentRuntime, AnthropicProvider, ModelProvider}
import ankka.core.ComponentDescriptor
import ankka.http.{EndpointClients, HttpEndpoint, HttpServer}
import ankka.runtime.{Ankka, AnkkaService, ProjectionRuntime, ServiceBuilder, TimerRuntime}
import ankka.sdk.ComponentClient
import forge.access.{IdentityProviderDirectory, Oidc}
import forge.agents.{Builder, Conversation, Judge}
import forge.api.{AuthEndpoint, ForgeApi, PageEndpoint}
import forge.application.*
import forge.github.GitHubClient
import forge.platform.ControlPlaneClient
import forge.proving.ServiceClientCalls
import forge.template.Template

import java.time.Clock
import scala.concurrent.duration.{DurationInt, FiniteDuration}

/** The whole core in one place: every component, the endpoints, and what they are wired to. */
object Forge:

  val components: Seq[ComponentDescriptor] = Seq(
    InstanceEntity.descriptor,
    ProposalEntity.descriptor,
    ChangeEntity.descriptor,
    WorkspaceEntity.descriptor,
    ConversationEntity.descriptor,
    TurnEntity.descriptor,
    SessionEntity.descriptor,
    OwnerIndexEntity.descriptor,
    ChangeWorkflow.descriptor,
    TurnWorkflow.descriptor,
    Heartbeat.descriptor,
    Deadline.descriptor,
    Conversation.descriptor,
    Judge.descriptor
  )

  /** Components that need the wiring to describe themselves (the Builder reads its model from it). */
  def wiredComponents: Seq[ComponentDescriptor] = Seq(Builder.descriptor)

  val endpoints: Seq[EndpointClients => HttpEndpoint] = Seq(
    _ => PageEndpoint(),
    clients => AuthEndpoint(clients),
    clients => ForgeApi(clients)
  )

  /** The models: one each for the Builder, the Conversation and the judge, all with the core's key. */
  def models(config: Config): Wiring.ModelProviders =
    val defaults = AnthropicProvider.Defaults(maxTokens = 32000L)
    def provider(name: String): ModelProvider = AnthropicProvider.withApiKey(config.modelKey, name, defaults)
    Wiring.ModelProviders(
      forge.agents.LoggingModel(provider(config.models.builder), "builder"),
      forge.agents.LoggingModel(provider(config.models.conversation), "conversation"),
      forge.agents.LoggingModel(provider(config.models.judge), "judge")
    )

  /**
   * Builds the service. `service` is filled once it has started, for what needs the running
   * service: the component client, the service client to the application.
   */
  def builder(
      wiring: Wiring,
      timers: TimerRuntime,
      agents: AgentRuntime,
      server: HttpServer
  ): ServiceBuilder =
    Wiring.set(wiring)
    Ankka.service
      .registerAll(components ++ wiredComponents ++ agents.descriptors)
      .withExtension(ProjectionRuntime())
      .withExtension(timers)
      .withExtension(agents)
      .withExtension(server)

  /** The production wiring, from the configuration. */
  def start(config: Config, runtime: com.typesafe.config.Config): AnkkaService =
    @volatile var running: Option[AnkkaService] = None
    def service = running.getOrElse(throw IllegalStateException("the service has not started"))
    val timers = TimerRuntime()
    val models = Forge.models(config)
    val oidc   = Oidc(config.oidc, config.serviceTls)
    val wiring = Wiring(
      config = config,
      github = GitHubClient(config.github),
      controlPlane = ControlPlaneClient(config.controlPlane, config.project, config.deployToken, config.serviceTls),
      oidc = oidc,
      builders = IdentityProviderDirectory(oidc, config.builderRole, Clock.systemUTC()),
      application = ServiceClientCalls(() => service.services, config.application, config.provingService),
      template = Template.bundled,
      models = models,
      clock = Clock.systemUTC(),
      timers = () => timers.timerScheduler,
      client = () => service.componentClient
    )
    // The Builder's session is replayed to the model on every call: compaction keeps it bounded.
    val agents = AgentRuntime.withDefaultModel(models.conversation, modelTimeout = Forge.ModelTimeout).withCompaction()
    val started = builder(wiring, timers, agents, HttpServer.of(endpoints*)).start(config = runtime)
    running = Some(started)
    started

  /** One model call may take this long; the platform's default is two minutes. */
  val ModelTimeout: FiniteDuration = 10.minutes

package forge

import com.typesafe.config.Config as TypesafeConfig

import java.nio.file.{Path, Paths}
import scala.concurrent.duration.{DurationInt, FiniteDuration}

/**
 * Everything the core is told from outside (contracts/configuration.md). Values come from the
 * environment; the credentials come from the Secret `forge-secrets` through the descriptor's
 * `secretKeyRef`s, under the names below. Nothing here is ever written into an entity, a step, a
 * tool result or an answer (FR-058, FR-059): it is handed to the clients that need it.
 */
final case class Config(
    project: String,
    application: String,
    provingEpoch: Int,
    github: GitHubConfig,
    controlPlane: String,
    deployToken: String,
    oidc: OidcConfig,
    builderRole: String,
    applicationRole: String,
    publicUrl: String,
    broker: Option[String],
    modelKey: String,
    models: Models,
    applicationModel: Option[String],
    applicationSecret: Option[String],
    limits: LimitsConfig,
    sweepSample: Int,
    waitCheckRun: FiniteDuration,
    waitRollout: FiniteDuration,
    serviceTls: Option[Path],
    coreService: String,
    /** The programs that may call the core for a builder, by the identity provider's client id. */
    actors: Set[String] = Set.empty,
    /** The services that may read the core for a builder, under a leave the builder gave them. */
    actingServices: Set[ActingServiceName] = Set.empty
):
  /** The proving copy's service name, for this epoch. */
  def provingService: String = s"$application-proving-$provingEpoch"

  /** Every value that must never appear in anything the core stores or shows. */
  def secrets: Vector[String] =
    Vector(github.token, github.registryToken, deployToken, modelKey, oidc.clientSecret).filter(_.nonEmpty)

final case class GitHubConfig(
    owner: String,
    repository: String,
    token: String,
    registryUser: String,
    registryToken: String,
    api: String = "https://api.github.com"
):
  def image(commit: String): String = s"ghcr.io/${owner.toLowerCase}/${repository.toLowerCase}:$commit"

final case class OidcConfig(
    issuer: String,
    backchannel: String,
    clientId: String,
    clientSecret: String
)

/** A service of the installation, as the platform names it: its project and its name. */
final case class ActingServiceName(project: String, service: String):
  override def toString: String = s"$project/$service"

object ActingServiceName:
  private val Part = "[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?"

  def parse(text: String): Option[ActingServiceName] = text.split("/", -1) match
    case Array(project, service) if project.matches(Part) && service.matches(Part) => Some(ActingServiceName(project, service))
    case _                                                                          => None

final case class Models(builder: String, conversation: String, judge: String)

final case class LimitsConfig(
    changeAttempts: Int,
    changeTokens: Long,
    changeMinutes: Int,
    turnToolCalls: Int,
    turnSeconds: Int
)

final case class ConfigProblem(problems: Vector[String])
    extends RuntimeException(problems.mkString("the forge cannot start:\n  - ", "\n  - ", ""))

object Config:

  /** The names of the credentials in the environment, each set from a key of `forge-secrets`. */
  object Secret:
    val GitHubToken      = "FORGE_GITHUB_TOKEN"      // github-token
    val RegistryToken    = "FORGE_REGISTRY_TOKEN"    // registry-token
    val DeployToken      = "FORGE_DEPLOY_TOKEN"      // deploy-token
    val ModelKey         = "FORGE_MODEL_KEY"         // model-key
    val OidcClientSecret = "FORGE_OIDC_CLIENT_SECRET" // oidc-client-secret

  val DefaultModel = "claude-opus-5-5"

  /**
   * Reads the environment and the runtime's configuration (loaded with `ClusterConfig.load`, so
   * the certificate directory of the cluster overlay is present). Fails naming every missing value.
   */
  def from(env: Map[String, String], runtime: TypesafeConfig): Config =
    val missing = Vector.newBuilder[String]
    def required(name: String): String =
      env.get(name).map(_.trim).filter(_.nonEmpty).getOrElse {
        missing += s"$name is not set"
        ""
      }
    def optional(name: String): Option[String] = env.get(name).map(_.trim).filter(_.nonEmpty)
    def int(name: String, default: Int): Int =
      optional(name).map { v =>
        v.toIntOption.getOrElse {
          missing += s"$name is '$v', not a whole number"
          default
        }
      }.getOrElse(default)
    def long(name: String, default: Long): Long =
      optional(name).map { v =>
        v.toLongOption.getOrElse {
          missing += s"$name is '$v', not a whole number"
          default
        }
      }.getOrElse(default)

    val serviceTls =
      if runtime.hasPath("ankka.tls.service-directory") then
        Option(runtime.getString("ankka.tls.service-directory")).filter(_.nonEmpty).map(Paths.get(_))
      else None

    def listed(name: String): Vector[String] =
      optional(name).toVector.flatMap(_.split(',')).map(_.trim).filter(_.nonEmpty)

    val config = Config(
      project = required("FORGE_PROJECT"),
      application = optional("FORGE_APPLICATION").getOrElse("application"),
      provingEpoch = int("FORGE_PROVING_EPOCH", 1),
      github = GitHubConfig(
        owner = required("FORGE_GITHUB_OWNER"),
        repository = required("FORGE_GITHUB_REPOSITORY"),
        token = required(Secret.GitHubToken),
        registryUser = required("FORGE_GITHUB_REGISTRY_USER"),
        registryToken = required(Secret.RegistryToken),
        api = optional("FORGE_GITHUB_API").getOrElse("https://api.github.com")
      ),
      controlPlane =
        optional("FORGE_CONTROL_PLANE").getOrElse("https://ankka-controlplane.ankka-controlplane.svc:9000"),
      deployToken = required(Secret.DeployToken),
      oidc = OidcConfig(
        issuer = required("FORGE_ISSUER"),
        backchannel =
          optional("FORGE_OIDC_BACKCHANNEL").getOrElse("https://ankka-keycloak-service.ankka-auth.svc:8443"),
        clientId = optional("FORGE_OIDC_CLIENT").getOrElse("ankka-forge"),
        clientSecret = required(Secret.OidcClientSecret)
      ),
      builderRole = optional("FORGE_BUILDER_ROLE").getOrElse("forge-builder"),
      applicationRole = optional("FORGE_APPLICATION_ROLE").getOrElse("forge-application-user"),
      publicUrl = required("FORGE_PUBLIC_URL").stripSuffix("/"),
      broker = optional("FORGE_BROKER"),
      modelKey = required(Secret.ModelKey),
      models = Models(
        builder = optional("FORGE_MODEL_BUILDER").getOrElse(DefaultModel),
        conversation = optional("FORGE_MODEL_CONVERSATION").getOrElse(DefaultModel),
        judge = optional("FORGE_MODEL_JUDGE").getOrElse(DefaultModel)
      ),
      applicationModel = optional("FORGE_APPLICATION_MODEL"),
      applicationSecret = optional("FORGE_APPLICATION_SECRET") match
        case Some("none") => None
        case Some(name)   => Some(name)
        case None         => Some("forge-application"),
      limits = LimitsConfig(
        changeAttempts = int("FORGE_CHANGE_MAX_ATTEMPTS", 12),
        changeTokens = long("FORGE_CHANGE_MAX_TOKENS", 15000000L),
        changeMinutes = int("FORGE_CHANGE_MAX_MINUTES", 45),
        turnToolCalls = int("FORGE_TURN_MAX_TOOL_CALLS", 30),
        turnSeconds = int("FORGE_TURN_MAX_SECONDS", 600)
      ),
      sweepSample = int("FORGE_SWEEP_SAMPLE", 25),
      waitCheckRun = int("FORGE_WAIT_CHECK_RUN_MINUTES", 15).minutes,
      waitRollout = int("FORGE_WAIT_ROLLOUT_MINUTES", 8).minutes,
      serviceTls = serviceTls,
      coreService = optional("FORGE_CORE_SERVICE").getOrElse("forge"),
      actors = listed("FORGE_ACTORS").toSet,
      actingServices = listed("FORGE_ACTING_SERVICES").flatMap { entry =>
        val named = ActingServiceName.parse(entry)
        if named.isEmpty then missing += s"FORGE_ACTING_SERVICES names '$entry', which is not a <project>/<service>"
        named
      }.toSet
    )
    if config.project.nonEmpty && !config.project.matches("[a-z]([-a-z0-9]*[a-z0-9])?") then
      missing += s"FORGE_PROJECT '${config.project}' is not a project id"
    if !config.application.matches("[a-z]([-a-z0-9]{0,40}[a-z0-9])?") then
      missing += s"FORGE_APPLICATION '${config.application}' is not a service name of at most 42 characters"
    config.actors.filterNot(_.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")).foreach { a =>
      missing += s"FORGE_ACTORS names '$a', which is not a client id"
    }
    // The page's own tokens name the core's client: listed, they would act with no CSRF value.
    if config.actors.contains(config.oidc.clientId) then
      missing += s"FORGE_ACTORS names '${config.oidc.clientId}', the core's own client"
    if config.limits.turnSeconds >= 870 then
      missing += "FORGE_TURN_MAX_SECONDS must be below 870: a turn's agent call is cut off at ankka.ask-timeout (15 minutes)"
    val problems = missing.result()
    if problems.nonEmpty then throw ConfigProblem(problems)
    config

package forge.platform

import com.github.plokhotnyuk.jsoniter_scala.core.{readFromString, writeToString}
import ankka.controlplane.api.*
import ankka.controlplane.api.Wire.given
import forge.Config
import forge.access.Oidc

/**
 * The descriptors the core applies: the same image twice, as the proving copy and as the running
 * application, differing only in name and environment (contracts/application-template.md,
 * "Environment"). Nothing here is a secret. The application's model key is a reference to a Secret
 * the operator made, which reaches the sidecar and never the application's process (FR-058a).
 */
object Descriptors:

  /** The protocol the template's SDK speaks (ankka 0.22.0). */
  val Protocol = "1.24"

  /** The name the application gives the installation's identity provider (forge/src/access.rs). */
  val Users = "users"

  enum Target:
    case Proving, Running

  /**
   * Whose tokens the platform verifies for the application's routes. The sidecar beside the
   * application fetches the provider's keys itself, the first time a token needs them, at the
   * address the core reaches the provider on, trusting the service authority mounted in every
   * platform container. It follows a change of keys by itself, so nothing is re-applied for one.
   */
  def issuer(config: Config): Vector[EnvVar] =
    def value(n: String, v: String) = EnvVar(s"ANKKA_AUTH_${Users.toUpperCase}_$n", value = Some(v))
    val keys = Oidc.keysUrl(config.oidc)
    Vector(
      EnvVar("ANKKA_AUTH_ISSUERS", value = Some(Users)),
      value("ISSUER", config.oidc.issuer),
      value("JWKS_URL", keys),
      value("AUDIENCE", config.oidc.clientId),
      // An access token, not an ID or refresh token presented in its place.
      value("TYP", "Bearer")
    ) ++ config.serviceTls.filter(_ => keys.startsWith("https://")).map(dir => value("CA", dir.resolve("ca.crt").toString))

  def compose(config: Config, target: Target, commit: String): ServiceDescriptor =
    val (name, mode, prefix) = target match
      case Target.Proving => (config.provingService, "proving", s"proving.${config.provingEpoch}.")
      case Target.Running => (config.application, "running", "")
    def value(n: String, v: String) = EnvVar(n, value = Some(v))
    val env = Vector(
      value("FORGE_MODE", mode),
      value("FORGE_PROJECT", config.project),
      value("FORGE_CORE", config.coreService),
      value("FORGE_APPLICATION_ROLE", config.applicationRole),
      value("FORGE_TOPIC_PREFIX", prefix)
    ) ++ issuer(config) ++
      config.applicationSecret.map(s => EnvVar("ANTHROPIC_API_KEY", secretKeyRef = Some(SecretKeyRef(s, "model-key")))) ++
      config.applicationModel.map(m => value("ANKKA_MODEL_NAME", m)) ++
      config.broker.map(b => value("ANKKA_KAFKA_BOOTSTRAP_SERVERS", b))
    ServiceDescriptor(
      name,
      ServiceSpec(
        image = config.github.image(commit),
        env = env,
        labels = Map("forge.role" -> (if target == Target.Proving then "proving" else "running")),
        hosting = ServiceSpec.Process,
        protocol = Some(Protocol)
      )
    )

  def toJson(descriptor: ServiceDescriptor): String = writeToString(descriptor)
  def fromJson(json: String): ServiceDescriptor     = readFromString[ServiceDescriptor](json)

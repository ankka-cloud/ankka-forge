package forge.platform

import com.github.plokhotnyuk.jsoniter_scala.core.{readFromString, writeToString}
import ankka.controlplane.api.*
import ankka.controlplane.api.Wire.given
import forge.Config

/**
 * The descriptors the core applies: the same image twice, as the proving copy and as the running
 * application, differing only in name and environment (contracts/application-template.md,
 * "Environment"). Nothing here is a secret. The application's model key is a reference to a Secret
 * the operator made, which reaches the sidecar and never the application's process (FR-058a).
 */
object Descriptors:

  /** The protocol the template's SDK speaks (ankka 0.22.0). */
  val Protocol = "1.24"

  enum Target:
    case Proving, Running

  def compose(config: Config, target: Target, commit: String, keysJson: String): ServiceDescriptor =
    val (name, mode, prefix) = target match
      case Target.Proving => (config.provingService, "proving", s"proving.${config.provingEpoch}.")
      case Target.Running => (config.application, "running", "")
    def value(n: String, v: String) = EnvVar(n, value = Some(v))
    val env = Vector(
      value("FORGE_MODE", mode),
      value("FORGE_PROJECT", config.project),
      value("FORGE_CORE", config.coreService),
      value("FORGE_ISSUER", config.oidc.issuer),
      value("FORGE_AUDIENCE", config.oidc.clientId),
      value("FORGE_APPLICATION_ROLE", config.applicationRole),
      value("FORGE_JWKS", keysJson),
      value("FORGE_TOPIC_PREFIX", prefix)
    ) ++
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

  /** The same descriptor with the identity provider's keys replaced, for a keys-only re-apply. */
  def withKeys(descriptor: ServiceDescriptor, keysJson: String): ServiceDescriptor =
    descriptor.copy(service =
      descriptor.service.copy(env = descriptor.service.env.map(e =>
        if e.name == "FORGE_JWKS" then e.copy(value = Some(keysJson)) else e
      ))
    )

  def keysOf(descriptor: ServiceDescriptor): Option[String] =
    descriptor.service.env.find(_.name == "FORGE_JWKS").flatMap(_.value)

  def toJson(descriptor: ServiceDescriptor): String = writeToString(descriptor)
  def fromJson(json: String): ServiceDescriptor     = readFromString[ServiceDescriptor](json)

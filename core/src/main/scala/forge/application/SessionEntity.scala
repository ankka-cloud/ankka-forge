package forge.application

import ankka.core.*
import ankka.core.Serializers.given
import ankka.sdk.*

import java.time.Instant

/** A sign-in that has started and not yet come back from the identity provider. */
final case class PendingSignIn(state: String, nonce: String, verifier: String, returnTo: String, at: Instant)

/**
 * A signed-in person's session, keyed by the random id in their cookie (data-model.md). The tokens
 * are the person's and the only credentials the core stores; nothing shows them except the page's
 * "copy my token", to that person.
 */
final case class Session(
    subject: Option[String] = None,
    name: Option[String] = None,
    roles: Vector[String] = Vector.empty,
    accessToken: Option[String] = None,
    refreshToken: Option[String] = None,
    idToken: Option[String] = None,
    expiresAt: Option[Instant] = None,
    csrf: String = "",
    pending: Option[PendingSignIn] = None,
    startedAt: Option[Instant] = None
):
  def signedIn: Boolean = subject.isDefined && accessToken.isDefined

final case class Established(
    subject: String,
    name: Option[String],
    roles: Vector[String],
    accessToken: String,
    refreshToken: Option[String],
    idToken: Option[String],
    expiresAt: Instant,
    csrf: String,
    at: Instant
)

final case class Refreshed(
    roles: Vector[String],
    accessToken: String,
    refreshToken: Option[String],
    expiresAt: Instant
)

final class SessionEntity extends KeyValueEntity[Session]:

  def emptyState: Session = Session()

  def begin(pending: PendingSignIn): Effect[Done] =
    effects.updateState(currentState.copy(pending = Some(pending))).thenReply(_ => Done)

  def establish(e: Established): Effect[Done] =
    effects
      .updateState(
        Session(Some(e.subject), e.name, e.roles, Some(e.accessToken), e.refreshToken, e.idToken, Some(e.expiresAt), e.csrf, None, Some(e.at))
      )
      .thenReply(_ => Done)

  def refreshed(r: Refreshed): Effect[Done] =
    if !currentState.signedIn then effects.error("not signed in", ErrorCode.NotFound)
    else
      effects
        .updateState(
          currentState.copy(
            roles = r.roles,
            accessToken = Some(r.accessToken),
            refreshToken = r.refreshToken.orElse(currentState.refreshToken),
            expiresAt = Some(r.expiresAt)
          )
        )
        .thenReply(_ => Done)

  def end(): Effect[Done] = effects.updateState(Session()).thenReply(_ => Done)

  def get: ReadOnlyEffect[Session] = effects.reply(currentState)

object SessionEntity
    extends KeyValueEntity.Companion[SessionEntity, Session](
      componentId = ComponentId("session"),
      stateSerializer = Codecs.serializer[Session]("session")
    ):
  given Serializer[PendingSignIn] = Codecs.serializer[PendingSignIn]("pending-sign-in")
  given Serializer[Established]   = Codecs.serializer[Established]("session-established")
  given Serializer[Refreshed]     = Codecs.serializer[Refreshed]("session-refreshed")

  def create(context: KeyValueEntityContext) = new SessionEntity

  val begin     = command("begin")(_.begin)
  val establish = command("establish")(_.establish)
  val refreshed = command("refreshed")(_.refreshed)
  val end       = command("end")(_.end())
  val get       = query("get")(_.get)

package forge.access

import ankka.http.{HttpProblem, RequestContext, VerifiedLeave}
import forge.{ActingServiceName, Config}

import java.time.Instant
import scala.util.control.NonFatal

/**
 * Who is calling the core, for the length of one call: a builder at the page, an actor carrying a
 * builder's token, which names it, or an acting service under a builder's leave. `actor` is the
 * program or the service, as the token names it; it and `expiresAt` are absent for a session.
 */
final case class Caller(
    subject: String,
    name: String,
    roles: Set[String],
    actor: Option[String] = None,
    expiresAt: Option[Instant] = None
)

/**
 * The one place that decides whether a call to the API is admitted (spec 003, research.md R3). A
 * call with an `Authorization` header is decided by its token alone, so a refused token is not
 * rescued by a session beside it; any other call is decided by the session. A call the platform
 * found to be made under a leave is decided by the leave alone (spec 004, research.md R3).
 *
 * A token is checked and dropped: it is given to no component, kept nowhere and never logged, and a
 * refusal repeats none of it.
 */
final class Callers(sessions: Sessions, oidc: Oidc, builders: BuilderDirectory, config: Config):

  /** A builder, or a 401 or 403. A `changing` call on a session must also carry its CSRF value. */
  def builder(request: RequestContext, changing: Boolean = false): Caller =
    request.leave match
      case Some(leave) => byLeave(leave, changing)
      case None =>
        request.header("Authorization") match
          case Some(credentials) => byToken(credentials)
          case None =>
            val p = sessions.builder(request, changing)
            Caller(p.subject, p.name, p.roles)

  /**
   * The platform has verified the leave's token and that the service it names sent it, and refuses a
   * route that changes anything before a handler runs; a changing call is refused here as well, so
   * that nothing rests on one check.
   */
  private def byLeave(leave: VerifiedLeave, changing: Boolean): Caller =
    if changing || !leave.acting.readOnly then throw HttpProblem.forbidden("the leave is read only")
    val service = ActingServiceName(leave.acting.project, leave.acting.service)
    if !config.actingServices.contains(service) then
      throw HttpProblem.forbidden(s"this instance does not admit the acting service $service")
    if leave.issuer != config.oidc.issuer then
      throw HttpProblem.forbidden("the leave was given by a person this instance's identity provider does not know")
    builders.standing(leave.subject) match
      case Standing.Builder =>
        Caller(leave.subject, leave.name.getOrElse(leave.subject), Set(config.builderRole), Some(service.toString), Some(leave.expiresAt))
      case Standing.NotBuilder  => throw HttpProblem.forbidden("the person does not have the builder role")
      case Standing.NotAllowed  => throw HttpProblem.forbidden("this instance admits no leave: it may not ask its identity provider about roles")
      case Standing.Unreachable => throw HttpProblem(503, "the identity provider could not be asked")

  private def byToken(credentials: String): Caller =
    val token = credentials.trim.split("\\s+", 2) match
      case Array(scheme, value) if scheme.equalsIgnoreCase("Bearer") => value
      case _                                                         => refused()
    // Asked for first, so that an identity provider that cannot be reached is not reported as a bad token.
    try oidc.keysJson(): Unit
    catch case NonFatal(_) => throw HttpProblem.unauthorized("the token could not be checked")
    val identity =
      try oidc.verifyAccessToken(token)
      catch
        case f: OidcFailure => throw HttpProblem.unauthorized(f.message)
        case NonFatal(_)    => refused()
    val actor = identity.actor.getOrElse(throw HttpProblem.forbidden("the token names no actor"))
    if !config.actors.contains(actor) then
      throw HttpProblem.forbidden(s"this instance does not admit the actor ${actor.take(64)}")
    if !identity.roles.contains(config.builderRole) then
      throw HttpProblem.forbidden("you do not have the builder role")
    Caller(identity.subject, identity.name.getOrElse(identity.subject), identity.roles, Some(actor), Some(identity.expiresAt))

  private def refused(): Nothing = throw HttpProblem.unauthorized("the token was refused")

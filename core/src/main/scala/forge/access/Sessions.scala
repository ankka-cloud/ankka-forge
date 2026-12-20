package forge.access

import ankka.core.EntityId
import ankka.http.{HttpProblem, RequestContext}
import ankka.sdk.ComponentClient
import forge.Config
import forge.application.{Refreshed, Session, SessionEntity}

import java.time.Clock

/** A signed-in person, as a request to the core sees them. */
final case class Person(sessionId: String, subject: String, name: String, roles: Set[String], csrf: String, accessToken: String):
  def builder(config: Config): Boolean         = roles.contains(config.builderRole)
  def applicationUser(config: Config): Boolean = roles.contains(config.applicationRole)

/**
 * Who is calling the core, decided in the handler (research.md R8): reading a session is I/O, and an
 * ACL may do none. A session's access token is refreshed when it is near expiry, and the roles are
 * read from the refreshed token, so a withdrawn role stops being honoured within one token's life.
 */
final class Sessions(client: ComponentClient, oidc: Oidc, config: Config, clock: Clock):

  private def entity(id: String) = client.forKeyValueEntity(EntityId(id))

  def sessionId(request: RequestContext): Option[String] =
    request.header("Cookie").toVector
      .flatMap(_.split(';').toVector.map(_.trim))
      .collectFirst { case c if c.startsWith(s"${Sessions.Cookie}=") => c.drop(Sessions.Cookie.length + 1) }
      .filter(_.matches("[A-Za-z0-9_-]{20,100}"))

  def raw(id: String): Session = entity(id).call(SessionEntity.get).invoke()

  /** The person signed in on this request, or a 401. */
  def person(request: RequestContext): Person =
    val id      = sessionId(request).getOrElse(throw HttpProblem.unauthorized("sign in"))
    val session = raw(id)
    if !session.signedIn then throw HttpProblem.unauthorized("sign in")
    val fresh =
      if session.expiresAt.exists(_.isAfter(clock.instant().plusSeconds(30))) then session
      else refresh(id, session)
    Person(id, fresh.subject.get, fresh.name.getOrElse(fresh.subject.get), fresh.roles.toSet, fresh.csrf, fresh.accessToken.get)

  /** A person with the builder role, or a 401 or 403; a `POST` must also carry the session's CSRF value. */
  def builder(request: RequestContext, changing: Boolean = false): Person =
    val p = person(request)
    if !p.builder(config) then throw HttpProblem.forbidden("you do not have the builder role")
    if changing && !request.header(Sessions.CsrfHeader).contains(p.csrf) then
      throw HttpProblem.forbidden("the request did not carry the page's CSRF value")
    p

  private def refresh(id: String, session: Session): Session =
    session.refreshToken match
      case None =>
        entity(id).call(SessionEntity.end).invoke(): Unit
        throw HttpProblem.unauthorized("your sign-in has ended; sign in again")
      case Some(token) =>
        val tokens =
          try oidc.refresh(token)
          catch
            case _: OidcFailure =>
              entity(id).call(SessionEntity.end).invoke(): Unit
              throw HttpProblem.unauthorized("your sign-in has ended; sign in again")
        val identity = oidc.verifyAccessToken(tokens.accessToken)
        entity(id).call(SessionEntity.refreshed)
          .invoke(Refreshed(identity.roles.toVector.sorted, tokens.accessToken, tokens.refreshToken, tokens.expiresAt)): Unit
        session.copy(
          roles = identity.roles.toVector.sorted,
          accessToken = Some(tokens.accessToken),
          refreshToken = tokens.refreshToken.orElse(session.refreshToken),
          expiresAt = Some(tokens.expiresAt)
        )

object Sessions:
  val Cookie     = "forge_session"
  val CsrfHeader = "X-Forge-Csrf"

  def cookie(id: String, secure: Boolean, maxAgeSeconds: Long): String =
    s"$Cookie=$id; Path=/; HttpOnly; SameSite=Lax; Max-Age=$maxAgeSeconds${if secure then "; Secure" else ""}"

  def clearing(secure: Boolean): String = cookie("", secure, 0)

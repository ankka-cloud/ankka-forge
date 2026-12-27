package forge.api

import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import ankka.core.{Codecs, EntityId}
import ankka.http.{Acl, AuthDecision, Caller, EndpointClients, HttpEndpoint, HttpProblem, Principal, Respond}
import forge.Wiring
import forge.access.{Oidc, OidcFailure, Sessions}
import forge.application.{Established, InstanceEntity, PendingSignIn, SessionEntity}

final case class Me(subject: String, name: String, builder: Boolean, applicationUser: Boolean, csrf: String)
final case class TokenView(accessToken: String, expiresAt: String, application: Option[String])

object AuthWire:
  given JsonValueCodec[Me]        = Wire.make
  given JsonValueCodec[TokenView] = Wire.make

/** Who may reach the core: the installation's gateway, and, off a cluster, this machine. */
object CoreAccess:
  val acl: Acl = Acl.AllowIf(r => r.caller == Caller.Gateway || r.caller == Caller.Local)

  /**
   * Who may reach the API: as above, and a service acting for a person under a leave. Admitting it by
   * who the person is, not as the service it is, is what has the platform hold it to a leave that
   * only reads: it refuses every route but a `GET` before a handler runs (spec 004, research.md R2).
   */
  val api: Acl = Acl.anyOf(
    acl,
    Acl.Authenticate(_.leave match
      case Some(leave) => AuthDecision.Allow(Principal(leave.subject, leave.name))
      case None        => AuthDecision.Unauthenticated("realm=\"ankka-forge\"")
    )
  )

/** Sign-in through the installation's identity provider (contracts/core-api.md, "Sign-in"). */
final class AuthEndpoint(clients: EndpointClients) extends HttpEndpoint("/auth"):
  import AuthWire.given

  val acl: Acl = CoreAccess.acl

  private def w        = Wiring.current
  private def sessions = new Sessions(clients.componentClient, w.oidc, w.config, w.clock)
  private def session(id: String) = clients.componentClient.forKeyValueEntity(EntityId(id))
  private def secure   = w.config.publicUrl.startsWith("https://")
  private def callback = s"${w.config.publicUrl}/auth/callback"

  /** Only a path on this site, so a sign-in cannot be used to send someone elsewhere. */
  private def safeReturn(path: Option[String]): String =
    path.filter(p => p.startsWith("/") && !p.startsWith("//") && !p.contains("\\")).getOrElse("/")

  get("/sign-in") { () =>
    val id       = Oidc.randomToken()
    val state    = Oidc.randomToken()
    val nonce    = Oidc.randomToken()
    val verifier = Oidc.randomToken()
    session(id).call(SessionEntity.begin).invoke(PendingSignIn(state, nonce, verifier, safeReturn(query.optional[String]("return")), w.clock.instant())): Unit
    Respond((), 303, Vector(
      "Location"   -> w.oidc.authorizationUrl(callback, state, nonce, verifier),
      "Set-Cookie" -> Sessions.cookie(id, secure, 600)
    ))
  }

  get("/callback") { () =>
    val id      = sessions.sessionId(request).getOrElse(throw HttpProblem.badRequest("the sign-in has no session; start again"))
    val pending = sessions.raw(id).pending.getOrElse(throw HttpProblem.badRequest("no sign-in is in progress; start again"))
    query.optional[String]("error").foreach(e => throw HttpProblem.forbidden(s"the identity provider refused: $e"))
    if !query.optional[String]("state").contains(pending.state) then throw HttpProblem.badRequest("the sign-in's state does not match; start again")
    val code = query.optional[String]("code").getOrElse(throw HttpProblem.badRequest("no code"))
    val tokens =
      try w.oidc.exchange(code, callback, pending.verifier, pending.nonce)
      catch case f: OidcFailure => throw HttpProblem.forbidden(f.message)
    val identity = w.oidc.verifyAccessToken(tokens.accessToken)
    // A fresh session id once signed in, so an id seen before sign-in is worth nothing after it.
    val signedIn = Oidc.randomToken()
    session(signedIn).call(SessionEntity.establish).invoke(
      Established(identity.subject, identity.name, identity.roles.toVector.sorted, tokens.accessToken, tokens.refreshToken,
        tokens.idToken, tokens.expiresAt, Oidc.randomToken(), w.clock.instant())
    ): Unit
    session(id).call(SessionEntity.end).invoke(): Unit
    Respond((), 303, Vector(
      "Location"   -> pending.returnTo,
      "Set-Cookie" -> Sessions.cookie(signedIn, secure, 36000)
    ))
  }

  post("/sign-out") { () =>
    val idToken = sessions.sessionId(request).flatMap { id =>
      val s = sessions.raw(id)
      session(id).call(SessionEntity.end).invoke(): Unit
      s.idToken
    }
    Respond((), 303, Vector(
      "Location"   -> w.oidc.endSessionUrl(idToken, w.config.publicUrl + "/"),
      "Set-Cookie" -> Sessions.clearing(secure)
    ))
  }

  get("/me") { () =>
    val p = sessions.person(request)
    Me(p.subject, p.name, p.builder(w.config), p.applicationUser(w.config), p.csrf)
  }

  /** The person's own token, for calling the application: shown to them and to nobody else. */
  get("/token") { () =>
    val p       = sessions.person(request)
    val session = sessions.raw(p.sessionId)
    val address = clients.componentClient.forEventSourcedEntity(InstanceEntity.Id).call(InstanceEntity.get).invoke().address
    TokenView(p.accessToken, session.expiresAt.map(_.toString).getOrElse(""), address)
  }

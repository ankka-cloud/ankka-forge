package forge.access

import com.github.plokhotnyuk.jsoniter_scala.core.{readFromString, JsonValueCodec}
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.source.ImmutableJWKSet
import com.nimbusds.jose.proc.{JWSVerificationKeySelector, SecurityContext}
import com.nimbusds.jwt.{JWTClaimsSet, JWTParser}
import com.nimbusds.jwt.proc.{BadJWTException, DefaultJWTClaimsVerifier, DefaultJWTProcessor, ExpiredJWTException}
import ankka.core.Codecs
import forge.OidcConfig

import java.io.FileInputStream
import java.net.{URI, URLEncoder}
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.security.{KeyStore, MessageDigest, SecureRandom}
import java.security.cert.CertificateFactory
import java.time.{Clock, Duration, Instant}
import java.util.Base64
import java.util.concurrent.{ExecutionException, TimeUnit, TimeoutException}
import javax.net.ssl.{SSLContext, TrustManagerFactory}
import scala.jdk.CollectionConverters.*

/**
 * A person, as their verified token says. `actor` is the client the token was issued to (`azp`),
 * as the identity provider states it.
 */
final case class Identity(subject: String, name: Option[String], roles: Set[String], actor: Option[String], expiresAt: Instant)

/** What the token endpoint returned, and when the access token expires. */
final case class Tokens(accessToken: String, refreshToken: Option[String], idToken: Option[String], expiresAt: Instant)

final case class OidcFailure(message: String, outage: Boolean = false) extends RuntimeException(message):
  override def fillInStackTrace(): Throwable = this

/**
 * The installation's identity provider, for signing people in to the core's page and checking
 * their tokens (research.md R8). The browser goes to the public issuer; the core reaches the
 * provider at its in-cluster address, trusting the service authority whose root is mounted in its
 * container, and says on each token request which public address it stands for, so tokens carry the
 * issuer every browser sees.
 */
final class Oidc(config: OidcConfig, serviceTls: Option[Path], clock: Clock = Clock.systemUTC()):

  private val issuer      = URI.create(config.issuer)
  private val realmPath   = issuer.getPath.stripSuffix("/")
  private val backchannel = s"${config.backchannel.stripSuffix("/")}$realmPath/protocol/openid-connect"
  private val front       = s"${config.issuer.stripSuffix("/")}/protocol/openid-connect"

  private val http: HttpClient =
    val builder = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
    serviceTls.map(_.resolve("ca.crt")).filter(Files.exists(_)).filter(_ => backchannel.startsWith("https://")) match
      case Some(ca) => builder.sslContext(Oidc.trusting(ca)).build()
      case None     => builder.build()

  // ── keys ──────────────────────────────────────────────────────────────────

  @volatile private var keys: Option[(String, JWKSet, Instant)] = None
  // The last fetch that failed, and when: it is not tried again for `Oidc.RetryKeysAfter`, so calls
  // made while the provider is down do not each wait for it in turn.
  @volatile private var failed: Option[(OidcFailure, Instant)] = None

  /** The realm's public keys, as JSON, fetched at most every five minutes. */
  def keysJson(): String = loadKeys()._1

  private def loadKeys(): (String, JWKSet) = synchronized {
    keys match
      case Some((json, set, at)) if at.plusSeconds(300).isAfter(clock.instant()) => (json, set)
      case cached =>
        // Tolerate an outage for as long as the keys we have are an hour old.
        def tolerated(failure: OidcFailure): (String, JWKSet) = cached match
          case Some((json, set, at)) if at.plusSeconds(3600).isAfter(clock.instant()) => (json, set)
          case _ => throw failure
        try
          failed match
            case Some((failure, at)) if at.plus(Oidc.RetryKeysAfter).isAfter(clock.instant()) => throw Oidc.Remembered(failure)
            case _ => ()
          val response = http.send(
            forwarded(HttpRequest.newBuilder(URI.create(Oidc.keysUrl(config))).timeout(Duration.ofSeconds(10)).GET()).build(),
            HttpResponse.BodyHandlers.ofString()
          )
          if response.statusCode() != 200 then throw OidcFailure(s"the identity provider's keys answered ${response.statusCode()}")
          val set = JWKSet.parse(response.body())
          // Only the public parts, whatever was served.
          val json = set.toPublicJWKSet.toString
          keys = Some((json, set.toPublicJWKSet, clock.instant()))
          failed = None
          (json, set.toPublicJWKSet)
        catch
          case Oidc.Remembered(failure) => if failure.outage then tolerated(failure) else throw failure
          case failure: OidcFailure =>
            failed = Some((failure, clock.instant()))
            throw failure
          case failure: java.io.IOException =>
            val unreachable = OidcFailure(s"could not reach the identity provider (${failure.getClass.getSimpleName})", outage = true)
            failed = Some((unreachable, clock.instant()))
            tolerated(unreachable)
  }

  // ── verifying ─────────────────────────────────────────────────────────────

  private def processor(audience: String): DefaultJWTProcessor[SecurityContext] =
    val p = new DefaultJWTProcessor[SecurityContext]()
    p.setJWSKeySelector(new JWSVerificationKeySelector(JWSAlgorithm.RS256, new ImmutableJWKSet[SecurityContext](loadKeys()._2)))
    val verifier = new DefaultJWTClaimsVerifier[SecurityContext](
      audience,
      new JWTClaimsSet.Builder().issuer(config.issuer).build(),
      Set("sub", "exp").asJava
    )
    verifier.setMaxClockSkew(60)
    p.setJWTClaimsSetVerifier(verifier)
    p

  /**
   * A person's access token, checked: signature, issuer, audience (this client), expiry. A refusal
   * is in fixed words, never the library's, which can quote what the token claims. It says which
   * claim was wrong only when the signature was good, which is what the library checks first.
   */
  def verifyAccessToken(token: String): Identity =
    try Oidc.identity(processor(config.clientId).process(token, null))
    catch
      case failure: OidcFailure => throw failure
      case _: ExpiredJWTException => throw OidcFailure("the token has expired")
      case _: BadJWTException if !JWTParser.parse(token).getJWTClaimsSet.getAudience.contains(config.clientId) =>
        throw OidcFailure("the token is not for this instance")
      case _: Exception => throw OidcFailure("the token was refused")

  private def verifyIdToken(token: String, nonce: String): Unit =
    val claims =
      try processor(config.clientId).process(token, null)
      catch case failure: Exception => throw OidcFailure(s"the ID token was refused: ${failure.getMessage}")
    if claims.getStringClaim("nonce") != nonce then throw OidcFailure("the ID token's nonce does not match")

  // ── signing in ────────────────────────────────────────────────────────────

  /** Where to send the browser to sign in: the public issuer, with PKCE (S256), state and nonce. */
  def authorizationUrl(redirectUri: String, state: String, nonce: String, verifier: String): String =
    s"$front/auth?" + Oidc.query(
      "response_type"         -> "code",
      "client_id"             -> config.clientId,
      "redirect_uri"          -> redirectUri,
      "scope"                 -> "openid",
      "state"                 -> state,
      "nonce"                 -> nonce,
      "code_challenge"        -> Oidc.challenge(verifier),
      "code_challenge_method" -> "S256"
    )

  def exchange(code: String, redirectUri: String, verifier: String, nonce: String): Tokens =
    val tokens = tokenRequest(
      "grant_type"    -> "authorization_code",
      "code"          -> code,
      "redirect_uri"  -> redirectUri,
      "code_verifier" -> verifier
    )
    tokens.idToken.foreach(verifyIdToken(_, nonce))
    tokens

  def refresh(refreshToken: String): Tokens =
    tokenRequest("grant_type" -> "refresh_token", "refresh_token" -> refreshToken)

  def endSessionUrl(idToken: Option[String], postLogoutRedirect: String): String =
    s"$front/logout?" + Oidc.query(
      (Vector("client_id" -> config.clientId, "post_logout_redirect_uri" -> postLogoutRedirect) ++
        idToken.map("id_token_hint" -> _))*
    )

  private final case class TokenResponse(
      access_token: String,
      expires_in: Long = 300,
      refresh_token: Option[String] = None,
      id_token: Option[String] = None
  )
  private given JsonValueCodec[TokenResponse] = Codecs.make

  // ── asking about people ───────────────────────────────────────────────────

  // `/admin` goes before the realm, after any path the identity provider itself is served under.
  private val admin =
    val at = realmPath.lastIndexOf("/realms/").max(0)
    s"${config.backchannel.stripSuffix("/")}${realmPath.take(at)}/admin${realmPath.drop(at)}"

  /** A token for the core itself, by its own client's service account. */
  def ownToken(): Tokens = tokenRequest(Oidc.AskWithin, "grant_type" -> "client_credentials")

  /** What the identity provider's admin API answers at `path` in this realm: the status and the body. */
  def ask(path: String, own: Tokens): (Int, String) =
    val request = forwarded(
      HttpRequest.newBuilder(URI.create(s"$admin$path")).header("Accept", "application/json").header("Authorization", s"Bearer ${own.accessToken}")
    ).GET().build()
    val response = send(request, Oidc.AskWithin)
    response.statusCode() -> response.body()

  /** Sends, and gives up when the whole answer has not come `within`: a request's own timeout ends with its headers. */
  private def send(request: HttpRequest, within: Duration): HttpResponse[String] =
    val answer = http.sendAsync(request, HttpResponse.BodyHandlers.ofString())
    try answer.get(within.toMillis, TimeUnit.MILLISECONDS)
    catch
      case failure: (ExecutionException | TimeoutException) =>
        answer.cancel(true): Unit
        val why = Option(failure.getCause).getOrElse(failure).getClass.getSimpleName
        throw OidcFailure(s"could not reach the identity provider ($why)", outage = true)

  private def tokenRequest(form: (String, String)*): Tokens = tokenRequest(Duration.ofSeconds(15), form*)

  private def tokenRequest(within: Duration, form: (String, String)*): Tokens =
    val all = form ++ Seq("client_id" -> config.clientId, "client_secret" -> config.clientSecret)
    val request = forwarded(
      HttpRequest
        .newBuilder(URI.create(s"$backchannel/token"))
        .header("Content-Type", "application/x-www-form-urlencoded")
        .header("Accept", "application/json")
    ).POST(HttpRequest.BodyPublishers.ofString(Oidc.query(all*))).build()
    val response = send(request, within)
    if response.statusCode() != 200 then
      // The body is Keycloak's error, such as invalid_grant; it carries no credential.
      throw OidcFailure(s"the identity provider refused the request (${response.statusCode()}): ${response.body().take(200)}", outage = response.statusCode() >= 500)
    val t = readFromString[TokenResponse](response.body())
    Tokens(t.access_token, t.refresh_token, t.id_token, clock.instant().plusSeconds(t.expires_in))

  /**
   * Asked at its in-cluster address, the provider would name itself by that address and sign tokens
   * with an issuer no browser and no application expects; these headers say which address the
   * request stands for (ankka's CLAUDE.md, "Keycloak's issuer depends on who asks").
   */
  private def forwarded(builder: HttpRequest.Builder): HttpRequest.Builder =
    val target = URI.create(backchannel)
    if target.getAuthority == issuer.getAuthority then builder
    else
      val port = if issuer.getPort > 0 then issuer.getPort else if issuer.getScheme == "https" then 443 else 80
      builder
        .header("X-Forwarded-Proto", issuer.getScheme)
        .header("X-Forwarded-Host", issuer.getHost)
        .header("X-Forwarded-Port", port.toString)

object Oidc:
  /** How long a failed fetch of the keys is remembered before the provider is asked again. */
  val RetryKeysAfter: Duration = Duration.ofSeconds(5)

  /** How long one question about a person may take. */
  val AskWithin: Duration = Duration.ofSeconds(5)

  private final case class Remembered(failure: OidcFailure) extends scala.util.control.ControlThrowable


  /** Where the identity provider's public keys are, at the address it is reached on in the cluster. */
  def keysUrl(config: OidcConfig): String =
    val realm = URI.create(config.issuer).getPath.stripSuffix("/")
    s"${config.backchannel.stripSuffix("/")}$realm/protocol/openid-connect/certs"

  private val random = new SecureRandom()

  def randomToken(): String =
    val bytes = new Array[Byte](32)
    random.nextBytes(bytes)
    Base64.getUrlEncoder.withoutPadding.encodeToString(bytes)

  def challenge(verifier: String): String =
    Base64.getUrlEncoder.withoutPadding.encodeToString(
      MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(UTF_8))
    )

  def identity(claims: JWTClaimsSet): Identity =
    val roles =
      Option(claims.getJSONObjectClaim("realm_access"))
        .flatMap(m => Option(m.get("roles")))
        .collect { case list: java.util.List[?] => list.asScala.map(_.toString).toSet }
        .getOrElse(Set.empty)
    val name = Option(claims.getStringClaim("name")).orElse(Option(claims.getStringClaim("preferred_username")))
    Identity(claims.getSubject, name, roles, Option(claims.getStringClaim("azp")).filter(_.nonEmpty), claims.getExpirationTime.toInstant)

  def query(pairs: (String, String)*): String =
    pairs.map((k, v) => s"${URLEncoder.encode(k, UTF_8)}=${URLEncoder.encode(v, UTF_8)}").mkString("&")

  /** A TLS context that trusts one authority: the service authority's root, mounted in the pod. */
  def trusting(caFile: Path): SSLContext =
    val in = new FileInputStream(caFile.toFile)
    val certificates =
      try CertificateFactory.getInstance("X.509").generateCertificates(in).asScala.toVector
      finally in.close()
    val store = KeyStore.getInstance(KeyStore.getDefaultType)
    store.load(null, null)
    certificates.zipWithIndex.foreach((c, i) => store.setCertificateEntry(s"ca-$i", c))
    val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm)
    trust.init(store)
    val context = SSLContext.getInstance("TLS")
    context.init(null, trust.getTrustManagers, null)
    context

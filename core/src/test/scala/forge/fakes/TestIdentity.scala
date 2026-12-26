package forge.fakes

import com.nimbusds.jose.{JWSAlgorithm, JWSHeader}
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.{JWKSet, RSAKey}
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jwt.{JWTClaimsSet, SignedJWT}
import com.sun.net.httpserver.{HttpExchange, HttpServer}

import java.net.{InetSocketAddress, URLDecoder, URLEncoder}
import java.nio.charset.StandardCharsets.UTF_8
import java.util.{Date, UUID}
import scala.collection.mutable
import scala.jdk.CollectionConverters.*

/**
 * An identity provider in the test: a realm with one RSA key, an authorization endpoint that signs
 * in whoever the test says is at the browser, and a token endpoint for codes and refreshes. A role
 * withdrawn here is withdrawn from the next token, as in Keycloak.
 */
final class TestIdentity:
  @volatile private var key: RSAKey = new RSAKeyGenerator(2048).keyID("test-key").generate()

  /** A new signing key, as when a realm's keys are rotated. */
  def rotate(): Unit = key = new RSAKeyGenerator(2048).keyID(s"test-key-${System.nanoTime()}").generate()
  private val server      = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
  val port: Int           = server.getAddress.getPort
  val issuer: String      = s"http://127.0.0.1:$port/realms/ankka"
  val backchannel: String = s"http://127.0.0.1:$port"

  /** Roles by subject. */
  val roles: mutable.Map[String, Set[String]] = mutable.Map.empty
  @volatile var atBrowser: String = ""
  @volatile var lifetimeSeconds: Long = 300

  private final case class Grant(subject: String, nonce: String)
  private val codes    = mutable.Map.empty[String, Grant]
  private val refreshes = mutable.Map.empty[String, String]

  def keys: String = new JWKSet(key.toPublicJWK).toString

  def token(subject: String, audience: String = "ankka-forge", nonce: Option[String] = None, expiresIn: Long = lifetimeSeconds, azp: Option[String] = None): String =
    val claims = new JWTClaimsSet.Builder()
      .issuer(issuer)
      .subject(subject)
      .audience(audience)
      .expirationTime(new Date(System.currentTimeMillis() + expiresIn * 1000))
      .issueTime(new Date())
      .claim("typ", "Bearer")
      .claim("name", subject.capitalize)
      .claim("realm_access", Map("roles" -> roles.getOrElse(subject, Set.empty).toList.asJava).asJava)
    nonce.foreach(n => claims.claim("nonce", n))
    azp.foreach(a => claims.claim("azp", a))
    val jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID).build(), claims.build())
    jwt.sign(new RSASSASigner(key))
    jwt.serialize()

  /** Tokens the core cannot verify, by what is wrong with each (features/core/access.feature). */
  def faulty(subject: String, azp: String): Vector[(String, String)] =
    val other = TestIdentity()
    val foreign =
      try
        other.roles(subject) = roles.getOrElse(subject, Set.empty)
        other.token(subject, azp = Some(azp))
      finally other.stop()
    Vector(
      "has expired"                      -> token(subject, expiresIn = -120, azp = Some(azp)),
      "is malformed"                     -> "not.a.token",
      "another identity provider issued" -> foreign,
      "was issued for another instance"  -> token(subject, audience = "another-forge", azp = Some(azp))
    )

  private def form(body: String): Map[String, String] =
    body.split('&').filter(_.contains('=')).map { kv =>
      val Array(k, v) = kv.split("=", 2)
      URLDecoder.decode(k, UTF_8) -> URLDecoder.decode(v, UTF_8)
    }.toMap

  private def reply(ex: HttpExchange, status: Int, body: String, headers: (String, String)*): Unit =
    headers.foreach((k, v) => ex.getResponseHeaders.add(k, v))
    val bytes = body.getBytes(UTF_8)
    ex.sendResponseHeaders(status, if bytes.isEmpty then -1 else bytes.length.toLong)
    if bytes.nonEmpty then ex.getResponseBody.write(bytes)
    ex.close()

  private val base = "/realms/ankka/protocol/openid-connect"

  server.createContext(s"$base/certs", ex => reply(ex, 200, keys, "Content-Type" -> "application/json"))

  server.createContext(s"$base/auth", ex =>
    val q = form(Option(ex.getRequestURI.getRawQuery).getOrElse(""))
    val code = UUID.randomUUID().toString
    synchronized(codes(code) = Grant(atBrowser, q.getOrElse("nonce", "")))
    val to = s"${q("redirect_uri")}?code=$code&state=${URLEncoder.encode(q("state"), UTF_8)}"
    reply(ex, 302, "", "Location" -> to)
  )

  server.createContext(s"$base/token", ex =>
    val f = form(String(ex.getRequestBody.readAllBytes(), UTF_8))
    val subject = f.get("grant_type") match
      case Some("authorization_code") => synchronized(codes.remove(f.getOrElse("code", ""))).map(g => g.subject -> Some(g.nonce))
      case Some("refresh_token")      => synchronized(refreshes.get(f.getOrElse("refresh_token", ""))).map(_ -> None)
      case _                          => None
    subject match
      case None => reply(ex, 400, """{"error":"invalid_grant"}""", "Content-Type" -> "application/json")
      case Some((sub, nonce)) =>
        val refresh = UUID.randomUUID().toString
        synchronized(refreshes(refresh) = sub)
        val body =
          s"""{"access_token":"${token(sub)}","expires_in":$lifetimeSeconds,"refresh_token":"$refresh","id_token":"${token(sub, nonce = nonce)}","token_type":"Bearer"}"""
        reply(ex, 200, body, "Content-Type" -> "application/json")
  )

  server.createContext(s"$base/logout", ex => reply(ex, 200, "signed out"))

  server.start()

  def stop(): Unit = server.stop(0)

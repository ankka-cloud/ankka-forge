package forge.fakes

import ankka.http.Caller
import com.nimbusds.jose.{JWSAlgorithm, JWSHeader}
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.{JWKSet, RSAKey}
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jwt.{JWTClaimsSet, SignedJWT}
import com.sun.net.httpserver.HttpServer
import com.typesafe.config.{Config, ConfigFactory}

import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets.UTF_8
import java.util.Date
import scala.jdk.CollectionConverters.*

/**
 * The platform an instance runs on, as far as a leave needs it: it signs leave tokens, and serves the
 * key the runtime under test verifies them with. The runtime's own check is what admits one, so a
 * token here can be made wrong in any way.
 */
final class TestPlatform:
  private val key: RSAKey   = new RSAKeyGenerator(2048).keyID("platform-key").generate()
  private val other: RSAKey = new RSAKeyGenerator(2048).keyID("platform-key").generate()
  private val server        = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0)
  val issuer: String        = s"http://127.0.0.1:${server.getAddress.getPort}"

  server.createContext("/.well-known/jwks.json", ex =>
    val body = new JWKSet(key.toPublicJWK).toString.getBytes(UTF_8)
    ex.sendResponseHeaders(200, body.length.toLong)
    ex.getResponseBody.write(body)
    ex.close()
  )
  server.start()

  def stop(): Unit = server.stop(0)

  /** What tells the runtime which platform's tokens to believe. */
  def settings: Config = ConfigFactory.parseMap(
    Map("ankka.machines.issuer" -> issuer, "ankka.machines.jwks-url" -> s"$issuer/.well-known/jwks.json").asJava
  )

  /** A token under a leave `person`, known to `personIssuer`, gave `service`. */
  def leaveToken(
      person: String,
      service: Caller.Service,
      personIssuer: String,
      expiresIn: Long = 300,
      allows: String = "read",
      forged: Boolean = false
  ): String =
    val claims = new JWTClaimsSet.Builder()
      .issuer(issuer)
      .subject(person)
      .audience("ankka")
      .expirationTime(new Date(System.currentTimeMillis() + expiresIn * 1000))
      .issueTime(new Date())
      .claim("typ", "Bearer")
      .claim("name", person.capitalize)
      .claim("act", Map("sub" -> s"service:${service.project}/${service.name}").asJava)
      .claim("ankka_leave", Map("id" -> "l-1", "reference" -> "meeting m-1", "allows" -> allows, "issuer" -> personIssuer).asJava)
    val jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("platform-key").build(), claims.build())
    jwt.sign(new RSASSASigner(if forged then other else key))
    jwt.serialize()

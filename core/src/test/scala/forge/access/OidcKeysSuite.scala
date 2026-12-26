package forge.access

import com.sun.net.httpserver.HttpServer
import forge.OidcConfig

import java.net.InetSocketAddress
import java.time.{Clock, Instant, ZoneOffset}
import java.util.concurrent.atomic.AtomicInteger

/** The identity provider's keys: a fetch that failed is not repeated by every call that needs them. */
class OidcKeysSuite extends munit.FunSuite:

  private val none = """{"keys":[]}"""

  /** A provider that counts how often its keys are asked for, answering as `answer` says. */
  private final class Provider:
    val asked = AtomicInteger()
    @volatile var answer: (Int, String) = 200 -> none
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/realms/r/protocol/openid-connect/certs", ex =>
      asked.incrementAndGet(): Unit
      val (status, body) = answer
      ex.sendResponseHeaders(status, body.length.toLong)
      ex.getResponseBody.write(body.getBytes("UTF-8"))
      ex.close()
    )
    server.start()
    private val address = s"http://127.0.0.1:${server.getAddress.getPort}"
    def stop(): Unit = server.stop(0)
    def oidc(clock: Clock): Oidc = Oidc(OidcConfig(s"$address/realms/r", address, "ankka-forge", "secret"), None, clock)

  private final class Moving(var now: Instant = Instant.parse("2026-12-26T10:00:00Z")) extends Clock:
    override def instant(): Instant                      = now
    override def getZone: java.time.ZoneId               = ZoneOffset.UTC
    override def withZone(zone: java.time.ZoneId): Clock = this

  test("a failed fetch is remembered for a few seconds, then tried again") {
    val provider = Provider()
    val clock    = Moving()
    val oidc     = provider.oidc(clock)
    provider.answer = 503 -> "down"

    val first = intercept[OidcFailure](oidc.keysJson())
    assertEquals(intercept[OidcFailure](oidc.keysJson()), first)
    assertEquals(provider.asked.get, 1, "the second call did not ask the provider")

    clock.now = clock.now.plus(Oidc.RetryKeysAfter).plusSeconds(1)
    provider.answer = 200 -> none
    assertEquals(oidc.keysJson(), none)
    assertEquals(provider.asked.get, 2)
    provider.stop()
  }

  test("an outage with keys in hand is answered from them, without asking again at once") {
    val provider = Provider()
    val clock    = Moving()
    val oidc     = provider.oidc(clock)
    assertEquals(oidc.keysJson(), none)
    provider.stop()

    clock.now = clock.now.plusSeconds(301) // the keys are due to be read again, and nothing answers
    assertEquals(oidc.keysJson(), none)
    assertEquals(oidc.keysJson(), none)
    clock.now = clock.now.plusSeconds(3600)
    assert(intercept[OidcFailure](oidc.keysJson()).outage)
    assertEquals(provider.asked.get, 1)
  }

package forge.application

import forge.domain.{Samples, Stage}
import forge.fakes.ChangeScripts

import scala.concurrent.duration.DurationInt

/** The running application keeps verifying people after the identity provider's keys change. */
class KeysRefreshSuite extends ChangeScripts:

  test("new keys are applied to the running application once, keeping its image") {
    val carol = builder()
    val p = propose(carol, Samples.stock, "Run the stock room.")
    scriptBuilder(Map("src/components.ts" -> "// one\n"))
    assertEquals(ended(confirm(carol, p)).outcome.map(_.result), Some(Stage.Done))
    val image   = instance.running.get.image
    val applies = controlPlane.appliesTo("application").size

    identity.rotate()
    Thread.sleep(300)
    // The core caches the provider's keys for five minutes; a fresh client reads them now.
    forge.Wiring.set(forge.Wiring(config, github, controlPlane, forge.access.Oidc(config.oidc, None), application, template,
      forge.Wiring.current.models, java.time.Clock.systemUTC(), forge.Wiring.current.timers, forge.Wiring.current.client, pace))
    KeysRefresh.arm(1000, 200.millis)
    val applied = eventually("the new keys are applied") {
      Option.when(controlPlane.appliesTo("application").size > applies)(controlPlane.appliesTo("application").last)
    }
    assertEquals(applied.image, image)
    assertEquals(applied.env("FORGE_JWKS"), identity.keys)
    eventually("the version records the descriptor that runs") {
      Option.when(forge.platform.Descriptors.keysOf(forge.platform.Descriptors.fromJson(instance.running.get.descriptor)).contains(identity.keys))(())
    }
    // The next refresh finds nothing to do.
    KeysRefresh.arm(2000, 200.millis)
    Thread.sleep(2000)
    assertEquals(controlPlane.appliesTo("application").size, applies + 1)
  }

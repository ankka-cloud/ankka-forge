package forge

import ankka.runtime.ClusterConfig
import com.typesafe.config.ConfigFactory
import forge.platform.Startup

/**
 * Runs the core. Refuses to start, naming every missing value, without the configuration it cannot
 * do without (contracts/configuration.md). The configuration is loaded with the platform's cluster
 * overlay, so the certificate directory is known.
 */
@main def runForge(): Unit =
  val runtime = ClusterConfig.load(sys.env, ConfigFactory.defaultApplication())
  val config  = Config.from(sys.env, runtime)
  val service = Forge.start(config, runtime)
  Thread.ofVirtual().start(() => Startup.run(Wiring.current, service.componentClient)): Unit
  sys.addShutdownHook(service.terminate())
  scala.concurrent.Await
    .result(service.whenTerminated, scala.concurrent.duration.Duration.Inf): Unit

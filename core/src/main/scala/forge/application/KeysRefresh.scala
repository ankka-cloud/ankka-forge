package forge.application

import ankka.core.*
import ankka.core.Serializers.given
import ankka.sdk.*
import forge.Wiring
import forge.platform.Descriptors
import org.slf4j.LoggerFactory

import java.security.MessageDigest
import scala.concurrent.duration.{DurationInt, FiniteDuration}

/**
 * The application verifies people's tokens against the identity provider's keys, which the core
 * puts in its environment (research.md R6). When the provider's keys change, the running
 * application is applied again with the new ones, once: the generation it had is recorded first, so
 * a repeat after a restart sees the apply has happened. A change in progress is left alone: it
 * applies the current keys itself.
 */
final class KeysRefresh(context: TimedActionContext) extends TimedAction:
  private val log = LoggerFactory.getLogger(getClass)

  def refresh(n: Int): Effect =
    val w        = Wiring.current
    val client   = context.componentClient
    val instance = client.forEventSourcedEntity(InstanceEntity.Id).call(InstanceEntity.get).invoke()
    try
      if instance.changeInProgress.isEmpty then
        instance.running.foreach { running =>
          val keys       = w.oidc.keysJson()
          val descriptor = Descriptors.fromJson(running.descriptor)
          if !Descriptors.keysOf(descriptor).contains(keys) then
            val keysId = KeysRefresh.id(keys)
            val status = w.controlPlane.service(w.config.application)
            val recorded = instance.keysApply.find(k => k.deployment == "running" && k.keysId == keysId)
            val fresh    = Descriptors.withKeys(descriptor, keys)
            recorded match
              case Some(k) if status.exists(_.generation > k.generationBefore) => () // applied before a restart
              case _ =>
                val before = status.map(_.generation).getOrElse(0L)
                client.forEventSourcedEntity(InstanceEntity.Id).call(InstanceEntity.startKeysApply)
                  .invoke(KeysApply("running", keysId, before)): Unit
                w.controlPlane.apply(fresh): Unit
            client.forEventSourcedEntity(InstanceEntity.Id).call(InstanceEntity.keysApplied)
              .invoke(KeysDone("running", Some(Descriptors.toJson(fresh)), w.clock.instant())): Unit
            log.info(s"the identity provider's keys changed; the running application was applied with them ($keysId)")
        }
    catch case e: Exception => log.warn(s"refreshing the identity provider's keys: ${e.getMessage}")
    KeysRefresh.arm(n + 1)
    effects.done()

object KeysRefresh extends TimedAction.Companion[KeysRefresh](ComponentId("keys-refresh")):
  val Every: FiniteDuration = 10.minutes

  def id(keys: String): String =
    MessageDigest.getInstance("SHA-256").digest(keys.getBytes("UTF-8")).take(8).map("%02x".format(_)).mkString

  def arm(n: Int, after: FiniteDuration = Every): Unit =
    Wiring.current.timers().createSingleTimer(s"keys-refresh-$n", after, refresh.deferred(n))

  def create(context: TimedActionContext) = new KeysRefresh(context)
  val refresh = handler("refresh")(_.refresh)

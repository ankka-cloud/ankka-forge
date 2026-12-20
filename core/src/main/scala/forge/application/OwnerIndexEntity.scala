package forge.application

import ankka.core.*
import ankka.core.Serializers.given
import ankka.sdk.*

/**
 * One builder's conversations, newest first, keyed by their subject. An exact list rather than a
 * view: a builder who has just started a conversation sees it at once, and there are few.
 */
final case class OwnerIndex(conversations: Vector[String] = Vector.empty)

final class OwnerIndexEntity extends KeyValueEntity[OwnerIndex]:
  def emptyState: OwnerIndex = OwnerIndex()

  def add(conversationId: String): Effect[Done] =
    if currentState.conversations.contains(conversationId) then effects.reply(Done)
    else effects.updateState(OwnerIndex((conversationId +: currentState.conversations).take(OwnerIndexEntity.Kept))).thenReply(_ => Done)

  def get: ReadOnlyEffect[OwnerIndex] = effects.reply(currentState)

object OwnerIndexEntity
    extends KeyValueEntity.Companion[OwnerIndexEntity, OwnerIndex](
      componentId = ComponentId("owner-index"),
      stateSerializer = Codecs.serializer[OwnerIndex]("owner-index")
    ):
  val Kept = 100
  def create(context: KeyValueEntityContext) = new OwnerIndexEntity
  val add = command("add")(_.add)
  val get = query("get")(_.get)

package forge.application

import ankka.core.*
import ankka.core.Serializers.given
import ankka.sdk.*
import forge.template.Template

/**
 * The agent's staged edits for one change: what `write_file` and `delete_file` record, and what
 * `check` turns into one commit. Nothing reaches GitHub until then. `None` is a deletion.
 */
final case class Workspace(staged: Map[String, Option[String]] = Map.empty, revision: Long = 0)

final case class StageFile(path: String, content: Option[String])

/** What a commit took, so only exactly that is cleared: an edit staged meanwhile is kept. */
final case class Committed(files: Map[String, Option[String]])

enum WorkspaceEvent:
  case Staged(path: String, content: Option[String])
  case Cleared(paths: Vector[String])

final class WorkspaceEntity extends EventSourcedEntity[Workspace, WorkspaceEvent]:
  import WorkspaceEvent.*

  def emptyState: Workspace = Workspace()

  def applyEvent(event: WorkspaceEvent): Workspace = event match
    case Staged(path, content) => Workspace(currentState.staged.updated(path, content), currentState.revision + 1)
    case Cleared(paths)        => Workspace(currentState.staged -- paths, currentState.revision + 1)

  /** Refused outside the agent's paths (FR-022): the tool and this entity both refuse. */
  def stage(s: StageFile): Effect[Done] =
    val path = Template.normalise(s.path)
    if !Template.isAgentPath(path) then
      effects.error(s"'${s.path}' is not yours to write: only paths under src/ and tests/ are, and src/main.rs is the forge's", ErrorCode.Forbidden)
    else if s.content.exists(_.length > WorkspaceEntity.MaxFileChars) then
      effects.error(s"'$path' is longer than ${WorkspaceEntity.MaxFileChars} characters", ErrorCode.BadRequest)
    else if currentState.staged.get(path).contains(s.content) then effects.reply(Done)
    else effects.persist(Staged(path, s.content)).thenReply(_ => Done)

  def clear(c: Committed): Effect[Done] =
    val paths = c.files.collect { case (p, v) if currentState.staged.get(p).contains(v) => p }.toVector
    if paths.isEmpty then effects.reply(Done) else effects.persist(Cleared(paths)).thenReply(_ => Done)

  def get: ReadOnlyEffect[Workspace] = effects.reply(currentState)

object WorkspaceEntity
    extends EventSourcedEntity.Companion[WorkspaceEntity, Workspace, WorkspaceEvent](
      componentId = ComponentId("workspace"),
      stateSerializer = Codecs.serializer[Workspace]("workspace"),
      eventSerializer = Codecs.serializer[WorkspaceEvent]("workspace-event")
    ):
  val MaxFileChars = 200_000

  given Serializer[StageFile] = Codecs.serializer[StageFile]("stage-file")
  given Serializer[Committed] = Codecs.serializer[Committed]("committed-files")

  def create(context: EventSourcedEntityContext) = new WorkspaceEntity

  val stage = command("stage")(_.stage)
  val clear = command("clear")(_.clear)
  val get   = query("get")(_.get)

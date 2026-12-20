package forge.agents

import ankka.agent.*
import org.slf4j.LoggerFactory

import scala.concurrent.{ExecutionContext, Future}

/**
 * A model provider that says what each call asked for and got back: the tool results sent, the
 * tools the model then asked for with their argument names, the stop reason, the tokens and the
 * time. Never the full text of either side, which can hold the application's data; what the agent
 * saw is in its session.
 */
final class LoggingModel(inner: ModelProvider, role: String) extends ModelProvider:
  private val log = LoggerFactory.getLogger(s"forge.model.$role")
  private given ExecutionContext = ExecutionContext.parasitic

  def name: String      = inner.name
  def modelName: String = inner.modelName

  def complete(request: ModelRequest): Future[ModelResponse] =
    val started = System.currentTimeMillis()
    request.messages.lastOption.foreach {
      case ChatMessage.ToolResults(results) =>
        results.foreach(r => log.info(s"result of ${r.name}${if r.isError then " (error)" else ""}: ${r.content.take(300).replace('\n', ' ')}"))
      case _ => ()
    }
    inner.complete(request).transform { outcome =>
      val took = System.currentTimeMillis() - started
      outcome match
        case scala.util.Success(r) =>
          val calls = r.toolCalls.map { c =>
            val keys = c.arguments match
              case Json.Obj(fields) => fields.map((k, v) => s"$k:${kind(v)}").mkString(",")
              case other            => kind(other)
            s"${c.name}($keys)"
          }
          log.info(s"$modelName answered in ${took}ms, stop ${r.stopReason}, ${r.usage.inputTokens} in / ${r.usage.outputTokens} out, text ${r.text.length} chars, tools: ${calls.mkString(" ").ifEmpty("none")}")
        case scala.util.Failure(e) =>
          log.warn(s"$modelName failed after ${took}ms: ${e.getClass.getSimpleName}: ${e.getMessage}")
      outcome
    }

  private def kind(j: Json): String = j match
    case Json.Str(s)  => s"string(${s.length})"
    case Json.Obj(f)  => s"object(${f.size})"
    case Json.Arr(v)  => s"array(${v.size})"
    case Json.Num(_)  => "number"
    case Json.Bool(_) => "boolean"
    case Json.Null    => "null"

  extension (s: String) private def ifEmpty(other: String): String = if s.isEmpty then other else s

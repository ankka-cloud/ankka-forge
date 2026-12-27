package forge.access

import com.github.plokhotnyuk.jsoniter_scala.core.{readFromString, JsonValueCodec}
import ankka.core.Codecs
import org.slf4j.LoggerFactory

import java.net.URLEncoder
import java.nio.charset.StandardCharsets.UTF_8
import java.time.{Clock, Duration, Instant}
import java.util.concurrent.{CompletableFuture, ConcurrentHashMap}
import scala.util.control.NonFatal

/** What the identity provider says of a person, when their own token does not (spec 004). */
enum Standing:
  /** They may sign in, and hold the builder role. */
  case Builder
  /** Not known, no longer able to sign in, or without the role. */
  case NotBuilder
  /** The identity provider did not answer. */
  case Unreachable
  /** The identity provider does not let the core ask. */
  case NotAllowed

/** Who is a builder, by subject. */
trait BuilderDirectory:
  def standing(subject: String): Standing

  /**
   * Why the core cannot ask, or `None` when it can. Asked with a question that is always answered,
   * because "no such person" and "no such address" are both a 404.
   */
  def obstacle(): Option[Standing]

object BuilderDirectory:
  /** How long an answer is used: a role withdrawn is refused, and one given is admitted, within this. */
  val AnswerFor: Duration = Duration.ofSeconds(60)

  /** How long a refusal to let the core ask is used, so that fixing it takes effect at once. */
  val NotAllowedFor: Duration = Duration.ofSeconds(5)

  /** The most people remembered at once. */
  val MostRemembered: Int = 1000

/**
 * Asks the identity provider, as the core's own client, and remembers what it said for a minute
 * (specs/004-builder-under-a-leave/research.md, R5 and R6). A question that got no answer is never
 * remembered, and an older answer never stands in for one: what cannot be found out is refused.
 */
final class IdentityProviderDirectory(oidc: Oidc, builderRole: String, clock: Clock) extends BuilderDirectory:
  import BuilderDirectory.*
  import Standing.*

  /** What a core that may read people always gets an answer to. */
  private val Always = "/users/count"

  private val log = LoggerFactory.getLogger(classOf[BuilderDirectory])

  private final case class Person(enabled: Boolean = false)
  private final case class Role(name: String = "")
  private given JsonValueCodec[Person]                 = Codecs.make
  private given roles: JsonValueCodec[Vector[Role]]    = Codecs.make

  private final case class Remembered(standing: Standing, at: Instant):
    def holds(now: Instant): Boolean = standing match
      case Builder | NotBuilder => at.plus(AnswerFor).isAfter(now)
      case NotAllowed           => at.plus(NotAllowedFor).isAfter(now)
      case Unreachable          => false

  private val answers    = ConcurrentHashMap[String, Remembered]()
  private val questions  = ConcurrentHashMap[String, CompletableFuture[Standing]]()
  @volatile private var own: Option[Tokens] = None

  def standing(subject: String): Standing =
    remembered(subject).getOrElse {
      // Calls that arrive while a question is open share its answer, rather than each waiting in turn.
      val mine = CompletableFuture[Standing]()
      questions.putIfAbsent(subject, mine) match
        case null =>
          try
            val answer = remembered(subject).getOrElse(asked(subject))
            mine.complete(answer): Unit
            answer
          finally
            mine.complete(Unreachable): Unit
            questions.remove(subject, mine): Unit
        case open => open.join()
    }

  def obstacle(): Option[Standing] =
    Some(asking(answered(Always, retry = true)(_ => NotBuilder))).filter(s => s == Unreachable || s == NotAllowed)

  private def remembered(subject: String): Option[Standing] =
    Option(answers.get(subject)).filter(_.holds(clock.instant())).map(_.standing)

  private def asked(subject: String): Standing =
    // An answer is as old as its question.
    val at     = clock.instant()
    val answer = asking(ask(subject))
    if answer != Unreachable then remember(subject, Remembered(answer, at))
    answer

  private def asking(question: => Standing): Standing =
    val answer =
      try question
      catch
        case failure: OidcFailure =>
          log.warn("could not ask the identity provider about roles: {}", failure.message)
          if failure.outage then Unreachable else NotAllowed
        case NonFatal(failure) =>
          log.warn("could not read the identity provider's answer about roles: {}", failure.getClass.getSimpleName)
          Unreachable
    if answer == NotAllowed then own = None
    answer

  private def ask(subject: String): Standing =
    val person = s"/users/${URLEncoder.encode(subject, UTF_8).replace("+", "%20")}"
    answered(person, retry = true) { found =>
      if !readFromString[Person](found).enabled then NotBuilder
      else
        answered(s"$person/role-mappings/realm/composite", retry = true) { held =>
          if readFromString[Vector[Role]](held).exists(_.name == builderRole) then Builder else NotBuilder
        }
    }

  private def answered(path: String, retry: Boolean)(read: String => Standing): Standing =
    oidc.ask(path, ownToken()) match
      case (200, body) => read(body)
      case (404, _) if path == Always =>
        log.warn("the identity provider has nothing at the address the core asks about roles")
        Unreachable
      case (404, _) => NotBuilder
      // A token taken before the provider restarted or changed its keys: once more, with a new one.
      case (401, _) if retry =>
        own = None
        answered(path, retry = false)(read)
      case (status @ (401 | 403), _) =>
        log.warn("the identity provider does not let the core ask about roles ({})", status)
        NotAllowed
      case (status, _) =>
        log.warn("the identity provider answered {} about a person's roles", status)
        Unreachable

  private def ownToken(): Tokens =
    own.filter(_.expiresAt.minusSeconds(30).isAfter(clock.instant())).getOrElse {
      val fresh = oidc.ownToken()
      own = Some(fresh)
      fresh
    }

  private def remember(subject: String, answer: Remembered): Unit =
    val now = clock.instant()
    answers.values.removeIf(!_.holds(now)): Unit
    if answers.size < MostRemembered then answers.put(subject, answer): Unit

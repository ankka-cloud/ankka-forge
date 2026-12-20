package forge.agents

import com.github.plokhotnyuk.jsoniter_scala.core.{readFromArray, JsonValueCodec}
import ankka.core.Codecs

/**
 * The platform's guidance for writing TypeScript services, at the platform version the core was
 * built with (research.md R11): seven skills' rules, always in the Builder's instructions, and the
 * reference pages behind them, read on demand with `read_guidance`.
 */
object Guidance:

  final case class Page(page: String, title: String, bytes: Int)
  final case class Index(version: String, pages: Vector[Page])
  private given JsonValueCodec[Index] = Codecs.make

  val Skills: Vector[String] =
    Vector("ankka", "ankka-typescript", "ankka-entities", "ankka-views-consumers", "ankka-workflows", "ankka-agents", "ankka-endpoints")

  private def resource(name: String): Option[Array[Byte]] =
    Option(getClass.getClassLoader.getResourceAsStream(name)).map { in =>
      try in.readAllBytes()
      finally in.close()
    }

  lazy val index: Index =
    resource("guidance/index.json").map(readFromArray[Index](_)).getOrElse(Index("unknown", Vector.empty))

  /** The rules of every skill, stripped of their front matter. */
  lazy val skills: String =
    Skills.flatMap(s => resource(s"guidance/skills/$s.md").map(b => stripFrontMatter(String(b, "UTF-8")))).mkString("\n\n---\n\n")

  def page(name: String): Either[String, String] =
    val clean = name.trim.stripPrefix("/").stripPrefix("references/")
    if !index.pages.exists(_.page == clean) then Left(s"there is no page '$name'. ${listing}")
    else resource(s"guidance/pages/$clean").map(b => String(b, "UTF-8")).toRight(s"the page '$name' is missing from this build")

  def listing: String =
    s"The pages (ankka ${index.version}):\n" + index.pages.map(p => s"- ${p.page}: ${p.title}").mkString("\n")

  private def stripFrontMatter(text: String): String =
    if text.startsWith("---") then
      val end = text.indexOf("\n---", 3)
      if end > 0 then text.substring(end + 4).trim else text
    else text

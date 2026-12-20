package forge.template

import com.github.plokhotnyuk.jsoniter_scala.core.{readFromArray, JsonValueCodec}
import ankka.core.Codecs

import java.nio.charset.StandardCharsets

/**
 * The application's template as the core carries it: the files of ../application-template, packed
 * into the core's resources by project/TemplatePack.scala with their git blob SHAs and owners
 * (contracts/application-template.md). The core writes these files as the application's first
 * commit, refuses the agent any path it does not own, and compares a commit's protected blobs with
 * these SHAs before deploying it.
 */
final case class TemplateFile(path: String, sha: String, owner: String):
  def isProtected: Boolean = owner == "protected"

final case class Manifest(files: Vector[TemplateFile])

final class Template private (val files: Vector[TemplateFile], read: String => Array[Byte]):

  def content(path: String): Array[Byte] = read(path)
  def text(path: String): String         = String(read(path), StandardCharsets.UTF_8)

  /** Every protected path and the blob SHA the template has for it. */
  val protectedBlobs: Map[String, String] = files.filter(_.isProtected).map(f => f.path -> f.sha).toMap

  /** A path the forge owns: the template's protected files, and anything outside the agent's paths. */
  def isProtected(path: String): Boolean = !Template.isAgentPath(path)

  def isAgentPath(path: String): Boolean = Template.isAgentPath(path)

object Template:
  private given JsonValueCodec[Manifest] = Codecs.make

  /** The entry point, which is the forge's though it is under `src/`. */
  val EntryPoint = "src/main.rs"

  /** The only paths the agent's tools accept (contracts/application-template.md, "Layout"). */
  def isAgentPath(path: String): Boolean =
    val clean = normalise(path)
    clean.nonEmpty && !clean.split('/').exists(p => p == ".." || p == "." || p.isEmpty) &&
      clean != EntryPoint && (clean.startsWith("src/") || clean.startsWith("tests/"))

  /** A path as a repository path: no leading `./` or `/`. */
  def normalise(path: String): String = path.trim.stripPrefix("./").stripPrefix("/")

  /** The core's own path, written by the core for each change. */
  val PurposePath = "PURPOSE.md"

  /** The template packed into the core's resources. */
  lazy val bundled: Template =
    val loader = getClass.getClassLoader
    def resource(name: String): Array[Byte] =
      val stream = Option(loader.getResourceAsStream(name))
        .getOrElse(throw IllegalStateException(s"the core was built without $name"))
      try stream.readAllBytes()
      finally stream.close()
    val manifest = readFromArray[Manifest](resource("template/manifest.json"))
    new Template(manifest.files, path => resource(s"template/files/$path"))

  /** A template from given files, for tests. */
  def of(files: Map[String, String]): Template =
    val entries = files.toVector.sortBy(_._1).map { (path, text) =>
      val owner = if isAgentPath(path) then "agent" else if path == PurposePath then "core" else "protected"
      TemplateFile(path, blobSha(text.getBytes(StandardCharsets.UTF_8)), owner)
    }
    new Template(entries, path => files(path).getBytes(StandardCharsets.UTF_8))

  /** The git blob SHA of some content, as GitHub reports it in a tree. */
  def blobSha(bytes: Array[Byte]): String =
    val digest = java.security.MessageDigest.getInstance("SHA-1")
    digest.update(s"blob ${bytes.length}\u0000".getBytes(StandardCharsets.US_ASCII))
    digest.update(bytes)
    digest.digest().map("%02x".format(_)).mkString

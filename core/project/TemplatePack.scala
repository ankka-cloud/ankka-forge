import sbt.*
import sbt.Keys.*

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Packs ../application-template into the core's resources under `template/`, with
 * `template/manifest.json`: every path, its git blob SHA, and who owns it
 * (contracts/application-template.md). The core writes these files as the application's first
 * commit, and compares a commit's protected blobs against these SHAs before deploying it.
 */
object TemplatePack {

  /** Paths the agent may write. Everything else the template holds is protected. */
  def owner(path: String): String =
    if (path != "src/main.rs" && (path.startsWith("src/") || path.startsWith("tests/"))) "agent"
    else if (path == "PURPOSE.md") "core"
    else "protected"

  private val excluded = Set("target", ".DS_Store")

  def gitBlobSha(bytes: Array[Byte]): String = {
    val digest = MessageDigest.getInstance("SHA-1")
    digest.update(s"blob ${bytes.length}\u0000".getBytes(StandardCharsets.US_ASCII))
    digest.update(bytes)
    digest.digest().map("%02x".format(_)).mkString
  }

  private def quote(s: String): String =
    "\"" + s.flatMap {
      case '"'          => "\\\""
      case '\\'         => "\\\\"
      case c if c < ' ' => f"\\u${c.toInt}%04x"
      case c            => c.toString
    } + "\""

  val task: Def.Initialize[Task[Seq[File]]] = Def.task {
    val source = baseDirectory.value / ".." / "application-template"
    val out    = (Compile / resourceManaged).value / "template"
    IO.delete(out)
    if (!source.exists()) sys.error(s"no application template at $source")
    val files = (source ** "*").get
      .filter(_.isFile)
      .flatMap(f => IO.relativize(source, f).map(rel => rel -> f))
      .filterNot { case (rel, _) => rel.split('/').exists(excluded.contains) }
      .sortBy(_._1)
    val copied = files.map { case (rel, f) =>
      val target = out / "files" / rel
      IO.copyFile(f, target)
      target
    }
    val entries = files.map { case (rel, f) =>
      val bytes = IO.readBytes(f)
      s"""    {"path": ${quote(rel)}, "sha": "${gitBlobSha(bytes)}", "owner": "${owner(rel)}"}"""
    }
    val manifest = out / "manifest.json"
    IO.write(manifest, entries.mkString("{\n  \"files\": [\n", ",\n", "\n  ]\n}\n"))
    manifest +: copied
  }
}

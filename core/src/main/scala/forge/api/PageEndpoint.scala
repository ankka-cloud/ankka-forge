package forge.api

import ankka.http.{Acl, Bytes, HttpEndpoint, HttpProblem, Html}

/** The page and its two assets, from the core's image, with no build step (research.md R15). */
final class PageEndpoint extends HttpEndpoint("/"):

  val acl: Acl = CoreAccess.acl

  private def resource(name: String): Option[Array[Byte]] =
    Option(getClass.getClassLoader.getResourceAsStream(s"page/$name")).map { in =>
      try in.readAllBytes()
      finally in.close()
    }

  private val types = Map("js" -> "text/javascript; charset=UTF-8", "css" -> "text/css; charset=UTF-8", "svg" -> "image/svg+xml")

  get("/") { () =>
    Html(resource("index.html").map(String(_, "UTF-8")).getOrElse("<!doctype html><title>forge</title>"))
  }

  get("/assets/{file}") { (file: String) =>
    if !file.matches("[a-z][a-z0-9-]*\\.(js|css|svg)") then throw HttpProblem.notFound("no such file")
    val ext = file.substring(file.lastIndexOf('.') + 1)
    Bytes(types(ext), resource(file).getOrElse(throw HttpProblem.notFound("no such file")))
  }

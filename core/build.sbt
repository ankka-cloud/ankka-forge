// The forge's core: one ankka service that holds the conversation, writes the application through
// its agent, and deploys it. See specs/001-describe-build-deploy/plan.md.
//
// The ankka release this build depends on. The application's template (../application-template)
// and the agent's guidance (src/main/resources/guidance) are taken from the same release; upgrading
// is changing this and re-running tools/render-template.sh and tools/fetch-guidance.sh.
//
// There is no `version` here: sbt-dynver derives it from the nearest tag (`v0.1.0` is 0.1.0; a commit
// past it, or a tree with a changed file, is a -SNAPSHOT).
val ankkaVersion = "0.22.0"

lazy val root = project
  .in(file("."))
  .enablePlugins(JavaAppPackaging, DockerPlugin)
  .settings(
    name         := "ankka-forge",
    organization := "cloud.ankka",
    scalaVersion := "3.9.0",
    // ankka's libraries are published here, not to Maven Central.
    resolvers += "ankka" at "https://maven.ankka.cloud",
    scalacOptions ++= Seq("-deprecation", "-feature", "-Wunused:all"),
    libraryDependencies ++= Seq(
      "cloud.ankka" %% "ankka-sdk"              % ankkaVersion,
      "cloud.ankka" %% "ankka-runtime"          % ankkaVersion,
      "cloud.ankka" %% "ankka-http"             % ankkaVersion,
      "cloud.ankka" %% "ankka-agent"            % ankkaVersion,
      // The control plane's wire types: the core is a client of the control plane.
      "cloud.ankka" %% "ankka-controlplane-api" % ankkaVersion,
      // Verifying the identity provider's tokens: the library the control plane verifies with.
      "com.nimbusds" % "nimbus-jose-jwt" % "10.9.1",
      // Publishing and reading the proving copy's topics during checks, when a broker is configured.
      "org.apache.kafka"        % "kafka-clients" % "4.1.0",
      "cloud.ankka" %% "ankka-testkit" % ankkaVersion % Test,
      "org.scalameta"           %% "munit"         % "1.3.6"      % Test,
      // A real broker for the topic steps' own test.
      "org.testcontainers" % "kafka" % "1.21.4" % Test
    ),
    // The test kit starts a throwaway Postgres in Docker; a forked JVM keeps its lifecycle out of
    // sbt's own process.
    Test / fork              := true,
    Test / parallelExecution := false,

    // The application's template and its manifest, packed into the core's resources (T006).
    Compile / resourceGenerators += TemplatePack.task.taskValue,

    Docker / packageName := "ankka-forge",
    dockerRepository     := sys.env.get("DOCKER_REPOSITORY"),
    dockerBaseImage      := "eclipse-temurin:21-jre",
    dockerUpdateLatest   := true,
    dockerExposedPorts   := Seq(9000, 7626, 17355),
    // A Docker tag may not contain '+', and a dynver snapshot version does.
    Docker / version     := version.value.replace('+', '-'),
    dockerLabels ++= Map(
      // Links the package on ghcr.io to the repository.
      "org.opencontainers.image.source"      -> "https://github.com/ankka-cloud/ankka-forge",
      "org.opencontainers.image.licenses"    -> "Apache-2.0",
      "org.opencontainers.image.title"       -> "ankka-forge",
      "org.opencontainers.image.description" -> "The core of an ankka-forge instance: it writes, proves and deploys its own application."
    )
  )

// ../deploy/service.json with the image this build names and the ankka version it is built against
// written in. The placeholders in angle brackets are the installation's, and are left for the
// operator. The release attaches this file to the tag's page.
lazy val deployDescriptor = taskKey[File]("Renders ../deploy/service.json into target/deploy")
deployDescriptor := {
  val out   = target.value / "deploy" / "service.json"
  val image = (Docker / dockerAlias).value.toString
  val text  = IO
    .read(baseDirectory.value.getParentFile / "deploy" / "service.json")
    .replace("${IMAGE}", image)
    .replace("${ANKKA_VERSION}", ankkaVersion)
  if (text.contains("${")) sys.error("deploy/service.json has a placeholder the build does not fill")
  IO.write(out, text)
  out
}

// The platform's database schema, taken out of the ankka-runtime artifact into target/ddl, where
// docker-compose.yml mounts it as Postgres' init directory. `sbt schema` after every ankka upgrade.
lazy val schema = taskKey[File]("Writes ankka's database schema from the runtime artifact into target/ddl")
schema := {
  val log = streams.value.log
  val jar = (Compile / dependencyClasspath).value
    .map(_.data)
    .find(f => f.getName.startsWith("ankka-runtime_") && f.getName.endsWith(".jar"))
    .getOrElse(sys.error("ankka-runtime is not on the classpath"))
  val out = target.value / "ddl"
  IO.delete(out)
  IO.createDirectory(out)
  IO.unzip(jar, out, (entry: String) => entry.startsWith("ankka/ddl/") && entry.endsWith(".sql"))
  val files = (out / "ankka" / "ddl").listFiles().toList.sortBy(_.getName)
  files.foreach(f => IO.move(f, out / f.getName))
  IO.delete(out / "ankka")
  log.info(s"schema: ${files.map(_.getName).mkString(", ")} -> $out")
  out
}

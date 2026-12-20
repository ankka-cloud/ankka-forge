// Packaging the core as a container image (`sbt Docker/publishLocal`).
addSbtPlugin("com.github.sbt" % "sbt-native-packager" % "1.11.7")
// The version comes from the git tag, never a file.
addSbtPlugin("com.github.sbt" % "sbt-dynver" % "5.1.1")

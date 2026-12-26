package forge

import com.typesafe.config.ConfigFactory

/** `FORGE_ACTORS` (specs/003-acting-for-a-person/contracts/configuration.md). */
class ConfigSuite extends munit.FunSuite:

  private val env = Map(
    "FORGE_PROJECT"               -> "shop",
    "FORGE_GITHUB_OWNER"          -> "acme",
    "FORGE_GITHUB_REPOSITORY"     -> "application",
    "FORGE_GITHUB_REGISTRY_USER"  -> "acme",
    "FORGE_ISSUER"                -> "https://id.example/realms/ankka",
    "FORGE_PUBLIC_URL"            -> "https://forge.example",
    Config.Secret.GitHubToken      -> "a",
    Config.Secret.RegistryToken    -> "b",
    Config.Secret.DeployToken      -> "c",
    Config.Secret.ModelKey         -> "d",
    Config.Secret.OidcClientSecret -> "e"
  )

  private def actors(value: String, more: (String, String)*): Set[String] =
    Config.from(env ++ more + ("FORGE_ACTORS" -> value), ConfigFactory.empty()).actors

  test("no actor is admitted unless one is listed") {
    assertEquals(Config.from(env, ConfigFactory.empty()).actors, Set.empty[String])
    assertEquals(actors(""), Set.empty[String])
    assertEquals(actors(" , "), Set.empty[String])
  }

  test("actors are separated by commas, and the space around them is ignored") {
    assertEquals(actors("ankka-smith, scribe_2.x"), Set("ankka-smith", "scribe_2.x"))
  }

  test("a name that is not a client id stops the core") {
    for bad <- Seq("-smith", "smith scribe", "a" * 65, "smith,sm/ith") do
      assert(intercept[ConfigProblem](actors(bad)).problems.exists(_.startsWith("FORGE_ACTORS")), bad)
  }

  test("the core's own client cannot be an actor") {
    assert(intercept[ConfigProblem](actors("ankka-forge")).problems.exists(_.contains("own client")))
    assert(intercept[ConfigProblem](actors("smith,pages", "FORGE_OIDC_CLIENT" -> "pages")).problems.exists(_.contains("own client")))
  }

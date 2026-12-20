package forge.proving

import ankka.core.ErrorCode
import ankka.testkit.EventSourcedTestKit
import forge.application.{StageFile, WorkspaceEntity}
import forge.fakes.FakeGitHub
import forge.template.Template

import java.nio.charset.StandardCharsets.UTF_8

/** FR-022: the agent cannot write the forge's files, and a commit that changed them is never deployed. */
class ProtectedPathsSuite extends munit.FunSuite:

  private val template = Template.of(Map(
    "forge/access.ts"          -> "// the access check\n",
    ".github/workflows/ci.yml" -> "name: ci\n",
    "package.json"             -> "{}\n",
    "src/components.ts"        -> "export const components = []\n"
  ))

  private def repository(): (FakeGitHub, String) =
    val gh = FakeGitHub()
    gh.createRepository(): Unit
    val head = gh.ref("main").get
    val tree = gh.createTree(gh.commit(head).tree, template.files.map(f => f.path -> Some(template.content(f.path))).toMap)
    val sha  = gh.createCommit("The forge's template", tree, Vector(head))
    gh.updateRef("main", sha)
    (gh, sha)

  private def commitOn(gh: FakeGitHub, parent: String, changes: Map[String, Option[String]]): String =
    val tree = gh.createTree(gh.commit(parent).tree, changes.view.mapValues(_.map(_.getBytes(UTF_8))).toMap)
    gh.createCommit("an edit", tree, Vector(parent))

  test("a commit that only touches the agent's paths passes") {
    val (gh, main) = repository()
    val edit = commitOn(gh, main, Map("src/components.ts" -> Some("// mine\n"), "test/a.test.ts" -> Some("// a test\n")))
    assertEquals(ProtectedPaths.problems(gh, template, edit, Some(main)), Vector.empty)
  }

  test("a commit that changes, or removes, a protected file fails, naming it") {
    val (gh, main) = repository()
    val changed = commitOn(gh, main, Map("forge/access.ts" -> Some("// open to everyone\n")))
    assertEquals(ProtectedPaths.problems(gh, template, changed, Some(main)), Vector("the protected file 'forge/access.ts' differs from the forge's template"))
    val removed = commitOn(gh, main, Map(".github/workflows/ci.yml" -> None))
    assertEquals(ProtectedPaths.problems(gh, template, removed, Some(main)), Vector("the protected file '.github/workflows/ci.yml' is missing"))
  }

  test("a commit that adds a file outside the agent's paths fails, naming it") {
    val (gh, main) = repository()
    val added = commitOn(gh, main, Map(".github/workflows/deploy.yml" -> Some("name: deploy\n")))
    assertEquals(ProtectedPaths.problems(gh, template, added, Some(main)), Vector("'.github/workflows/deploy.yml' is outside the paths the agent may write, and it changed"))
  }

  test("the agent's tools refuse any path outside src/ and test/") {
    val kit = EventSourcedTestKit.of(WorkspaceEntity, "c-1")
    for path <- Seq("forge/access.ts", ".github/workflows/ci.yml", "package.json", "src/../forge/access.ts", "/etc/passwd", "PURPOSE.md") do
      val refused = kit.call(WorkspaceEntity.stage)(StageFile(path, Some("x")))
      assertEquals(refused.error.code, ErrorCode.Forbidden, path)
    val accepted = kit.call(WorkspaceEntity.stage)(StageFile("./src/a.ts", Some("x")))
    assertEquals(accepted.events.size, 1)
    assertEquals(kit.currentState.staged.keySet, Set("src/a.ts"))
  }

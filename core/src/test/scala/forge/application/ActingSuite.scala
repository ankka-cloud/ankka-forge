package forge.application

/** What an act is recorded as made through (spec 003, data-model.md, "Acting"). */
class ActingSuite extends munit.FunSuite:

  test("the words after a person's name stay on one line, and the record keeps the reference as given") {
    val acting = Acting.of(Some("smith"), Some(" yes,\n  build that ")).toOption.flatten.get
    assertEquals(acting.reference, Some("yes,\n  build that"))
    assertEquals(acting.words, " through smith (reference: yes, build that)")
    assertEquals(Acting("smith").words, " through smith")
  }

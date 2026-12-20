package forge.domain

import forge.domain.Samples.*

class DifferenceSuite extends munit.FunSuite:

  test("a first proposal adds every operation and every check is new") {
    val d = Difference.between(None, stock)
    assertEquals(d.operations.added, stock.operations.map(_.id))
    assertEquals(d.checks.`new`, stock.checks.map(_.id))
    assertEquals(d.checks.unchanged, Vector.empty)
  }

  test("an identical purpose leaves every check unchanged") {
    val d = Difference.between(Some(stock), stock.copy(revision = 2))
    assert(d.isEmpty)
    assertEquals(d.checks.unchanged, stock.checks.map(_.id))
  }

  test("a check whose words are the same but whose operation changed is altered") {
    val altered = stock.copy(operations = stock.operations.map(o => if o.id == "low-stock" then o.copy(does = "Now different.") else o))
    val d       = Difference.between(Some(stock), altered)
    assertEquals(d.operations.altered, Vector("low-stock"))
    assertEquals(d.checks.altered, Vector("low-stock-listing"))
    assertEquals(d.checks.unchanged, Vector("receive-then-read"))
  }

  test("a removed operation and its check are removed; a new check is new") {
    val next = stock.copy(
      operations = stock.operations.filterNot(_.id == "low-stock"),
      checks = Vector(receiveThenRead, receiveThenRead.copy(id = "another", title = "Another"))
    )
    val d = Difference.between(Some(stock), next)
    assertEquals(d.operations.removed, Vector("low-stock"))
    assertEquals(d.checks.removed, Vector("low-stock-listing"))
    assertEquals(d.checks.`new`, Vector("another"))
    assertEquals(d.checks.unchanged, Vector("receive-then-read"))
  }

  test("a check whose steps changed is altered") {
    val changed = receiveThenRead.copy(title = "Renamed")
    val d       = Difference.between(Some(stock), stock.copy(checks = Vector(changed, lowListing)))
    assertEquals(d.checks.altered, Vector("receive-then-read"))
  }

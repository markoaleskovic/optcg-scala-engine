package optcg.cards

import optcg.model.*
import optcg.driver.cardText

// The card catalog (4g): every known card by card number, checked when it's built
class CatalogTest extends munit.FunSuite:

  def leader(id: String) = Leader(id, s"Leader $id", Set(Color.Red), life = 5, power = 5000)
  def char(id: String)   = Character(id, s"Card $id", Set(Color.Red), cost = 1, power = 1000)
  def catalog(sets: CardSet*): Catalog = Catalog.from(sets.toList).fold(e => fail(s"catalog errors: $e"), identity)

  test("the catalog builds from the sets, and finds every card by its number"):
    val c = Sets.catalog.fold(e => fail(s"catalog errors: $e"), identity)
    assert(ExampleSet.set.cards.nonEmpty)
    for card <- ExampleSet.set.cards do assertEquals(c.find(card.id), Some(card))
    assertEquals(c.cards, Sets.all.flatMap(_.cards))
    assertEquals(c.find("OP99-999"), None)

  test("Leaders are in the catalog like any other card"):
    val c = catalog(CardSet("A", "A", List(leader("A-001"), char("A-002"))))
    assertEquals(c.find("A-001"), Some(leader("A-001")))

  test("a card number used twice is reported once, with every set that uses it"):
    val twice = Catalog.from(List(CardSet("A", "A", List(char("A-001"), char("A-002"))),
                                  CardSet("B", "B", List(char("A-001")))))
    assertEquals(twice, Left(List(CatalogError.DuplicateCardNumber("A-001", List("A", "B")))))
    val inOneSet = Catalog.from(List(CardSet("A", "A", List(char("A-001"), char("A-001")))))
    assertEquals(inOneSet, Left(List(CatalogError.DuplicateCardNumber("A-001", List("A", "A")))))

  test("card numbers look like printed ones: no '_' (art variants), spaces or lowercase"):
    for ok <- List("OP12-061", "P-093", "ST10-010", "EB04-058", "R-01") do assert(Catalog.isCardNumber(ok), ok)
    for bad <- List("OP12-061_p1", "OP12 061", "op12-061", "OP12", "-061", "OP12-") do assert(!Catalog.isCardNumber(bad), bad)
    assertEquals(Catalog.from(List(CardSet("A", "A", List(char("A-001_p1"))))),
                 Left(List(CatalogError.BadCardNumber("A-001_p1", "A"))))

  test("every problem is reported at once, malformed numbers first"):
    val errors = Catalog.from(List(CardSet("A", "A", List(char("A-001"), char("bad"), char("A-001")))))
    assertEquals(errors, Left(List(CatalogError.BadCardNumber("bad", "A"), CatalogError.DuplicateCardNumber("A-001", List("A", "A")))))

  test("every card in the catalog has its text rendered without gaps"):
    for card <- Sets.all.flatMap(_.cards); line <- cardText(card) do
      assert(line.nonEmpty && !line.contains("<missing"), s"${card.id}: $line")

  test("a Catalog only comes from Catalog.from"):
    assert(compileErrors("Catalog(Nil, Map.empty)").nonEmpty)

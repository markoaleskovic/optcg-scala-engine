package optcg.cards

import optcg.model.*
import optcg.engine.{DeckError, ValidDeck}
import DeckListError.*

// Deck lists in the simulator's text format (4g): "countxCARDNUMBER" per line, looked up in the catalog
class DeckListTest extends munit.FunSuite:

  // A deck list as the first simulator exports it (51 cards: the Leader and 50)
  val pasted = """1xOP12-061
4xOP16-064
4xOP12-108
4xOP16-078
4xP-093
4xST10-010
4xP-088
4xEB04-058
4xEB04-038
4xOP16-065
4xOP15-078
4xOP12-115
2xOP07-076
1xOP17-114
3xOP09-077"""

  // A catalog with those card numbers and placeholder cards (only the numbers matter here)
  val numbers = List("OP16-064", "OP12-108", "OP16-078", "P-093", "ST10-010", "P-088", "EB04-058", "EB04-038",
                     "OP16-065", "OP15-078", "OP12-115", "OP07-076", "OP17-114", "OP09-077", "OP01-016")
  def char(n: String) = Character(n, s"Card $n", Set(Color.Purple), cost = 1, power = 1000)
  val leader = Leader("OP12-061", "A Leader", Set(Color.Purple), life = 4, power = 5000)
  val otherLeader = Leader("OP01-001", "Another Leader", Set(Color.Purple), life = 5, power = 5000)
  val catalog: Catalog = Catalog.from(List(CardSet("T", "Test", leader :: otherLeader :: numbers.map(char))))
    .fold(e => fail(s"catalog errors: $e"), identity)

  def parsed(text: String): Deck = DeckList.parse(text, catalog).fold(e => fail(s"deck list errors: $e"), identity)
  def errors(text: String): List[DeckListError] = DeckList.parse(text, catalog).fold(identity, d => fail(s"parsed: $d"))

  test("a simulator deck list becomes the deck: the Leader, then every copy from the catalog"):
    val d = parsed(pasted)
    assertEquals(d.leader, leader)
    assertEquals(d.cards.size, 50)
    assertEquals(d.cards.count(_.id == "OP09-077"), 3)
    assertEquals(d.cards.take(4), List.fill(4)(char("OP16-064")))
    assert(DeckList.load(pasted, catalog).isRight)

  test("the Leader is found by kind, not by position"):
    val leaderLast = pasted.split("\n").toList match
      case first :: rest => (rest :+ first).mkString("\n")
      case Nil           => ""
    assertEquals(parsed(leaderLast).leader, leader)

  test("art variants (_p1, _p2, …) are the same card; copies add up by card number (2-14-2)"):
    val d = parsed("1xOP12-061\n2xOP01-016\n2xOP01-016_p1\n1xOP16-064_p2")
    assertEquals(d.cards.count(_.id == "OP01-016"), 4)
    assertEquals(d.cards.last, char("OP16-064"))
    val five = "1xOP12-061\n3xOP01-016\n2xOP01-016_p1"
    assert(DeckList.load(five, catalog).left.exists(_.contains(DeckError.TooManyCopies("OP01-016", 5, 4))))

  test("lenient where it's harmless: blank lines, Windows line ends, spaces around x, X, lowercase numbers"):
    val d = parsed("\r\n 1 x OP12-061 \r\n\r\n4X op16-064\r\n")
    assertEquals((d.leader, d.cards), (leader, List.fill(4)(char("OP16-064"))))

  test("unknown card numbers and malformed lines are reported with their line numbers, all at once"):
    assertEquals(errors("1xOP12-061\n4xOP99-999\nfour x OP16-064\n0xOP16-064\n4xOP16-064\n2xNOPE-1_p1"),
                 List(UnknownCard(2, "OP99-999"), BadLine(3, "four x OP16-064"), BadLine(4, "0xOP16-064"), UnknownCard(6, "NOPE-1")))

  test("exactly one Leader, listed once"):
    assertEquals(errors("4xOP16-064"), List(NoLeader))
    assertEquals(errors("1xOP12-061\n1xOP01-001\n4xOP16-064"), List(SeveralLeaders(List("OP12-061", "OP01-001"))))
    assertEquals(errors("4xOP16-064\n2xOP12-061"), List(LeaderCount(2, 2)))
    // an unknown line could be the Leader, so its absence isn't reported on top
    assertEquals(errors("4xOP16-064\n1xOP99-001"), List(UnknownCard(2, "OP99-001")))

  test("load adds the deck construction checks (5-1-2) after parsing"):
    val short = "1xOP12-061\n4xOP16-064"
    assertEquals(DeckList.load(short, catalog), Left(List(DeckError.WrongSize(4))))
    assertEquals(DeckList.load("4xOP16-064", catalog), Left(List(NoLeader)))

  test("write gives the same format back, and parsing it gives the same deck"):
    val d = parsed(pasted)
    assertEquals(DeckList.write(d), pasted + "\n")
    assertEquals(parsed(DeckList.write(d)), d)

  test("the sample deck file is a legal deck with every card of the example set"):
    val text = java.nio.file.Files.readString(java.nio.file.Path.of("decks/sample-red.txt"))
    val cards = Sets.catalog.fold(e => fail(s"catalog errors: $e"), identity)
    val deck = DeckList.load(text, cards).fold(e => fail(s"sample deck: $e"), _.deck)
    assertEquals((deck.leader :: deck.cards).map(_.id).distinct.toSet, ExampleSet.set.cards.map(_.id).toSet)

  test("every kind of problem has a readable message"):
    assertEquals(describeDeckProblem(DeckListError.NoLeader), "no Leader in the list")
    assertEquals(describeDeckProblem(DeckListError.SeveralLeaders(List("A-1", "B-1"))), "more than one Leader: A-1, B-1")
    assertEquals(describeDeckProblem(DeckListError.LeaderCount(2, 3)), "line 2: the Leader is listed 3 times; it must be 1")
    assertEquals(describeDeckProblem(DeckError.WrongSize(49)), "the deck has 49 cards; it must have 50 (5-1-2)")
    assertEquals(describeDeckProblem(DeckError.WrongColor("G-1", Set(Color.Green, Color.Red))), "G-1 is red/green, not the Leader's color (5-1-2-2)")
    assertEquals(describeDeckProblem(DeckError.TooManyCopies("R-01", 5, 4)), "5 copies of R-01; at most 4 (5-1-2-3)")
    assertEquals(describeDeckProblem(DeckError.TooManyCopies("R-02", 3, 2)), "3 copies of R-02; its text allows at most 2 (5-1-2-4)")
    assertEquals(describeDeckProblem(DeckError.NotAllowed("R-03", "LDR")), "R-03 can't be in a deck with the Leader LDR (its text, 5-1-2-4)")
    assertEquals(describeCatalogProblem(CatalogError.DuplicateCardNumber("A-1", List("A", "B"))), "A-1 is in the catalog twice (sets A, B)")
    assertEquals(describeCatalogProblem(CatalogError.BadCardNumber("a_1", "A")), "a_1 (set A) doesn't look like a card number")

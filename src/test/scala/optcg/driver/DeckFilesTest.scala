package optcg.driver

import optcg.model.*
import optcg.engine.DeckError
import optcg.cards.{Catalog, CatalogError, DeckListError, Sets}
import java.nio.file.{Files, Path}

// The driver's command line and deck files (4g): `scala-cli run . -- [seed] [deck] [deck]`
class DeckFilesTest extends munit.FunSuite:

  val catalog: Catalog = Sets.catalog.fold(e => fail(s"catalog errors: $e"), identity)
  val sampleText: String = Files.readString(Path.of(DefaultDeck))
  def file(text: String): String =
    val f = Files.createTempFile("deck", ".txt")
    Files.writeString(f, text)
    f.toFile.deleteOnExit()
    f.toString

  test("arguments: an optional seed and up to two deck files, in any order"):
    assertEquals(parseArgs(Nil), Right(GameArgs(11L, Nil)))
    assertEquals(parseArgs(List("7")), Right(GameArgs(7L, Nil)))
    assertEquals(parseArgs(List("a.txt", "7", "b.txt")), Right(GameArgs(7L, List("a.txt", "b.txt"))))
    assertEquals(parseArgs(List("7", "8")), Left(Usage))
    assertEquals(parseArgs(List("a", "b", "c")), Left(Usage))

  test("no deck file: the sample deck for both; one: both players use it; two: P1's, then P2's"):
    assertEquals((GameArgs(1, Nil).p1Deck, GameArgs(1, Nil).p2Deck), (DefaultDeck, DefaultDeck))
    assertEquals((GameArgs(1, List("a")).p1Deck, GameArgs(1, List("a")).p2Deck), ("a", "a"))
    assertEquals((GameArgs(1, List("a", "b")).p1Deck, GameArgs(1, List("a", "b")).p2Deck), ("a", "b"))

  test("the sample deck file loads for both players"):
    val Right((d1, d2)) = readDecks(GameArgs(1, Nil), catalog): @unchecked
    assertEquals((d1.deck.cards.size, d1), (50, d2))

  test("two deck files: each player gets their own"):
    val other = sampleText.replace("6xR-19", "5xR-19").replace("2xR-02", "3xR-02") // still 50 cards
    assert(other != sampleText)
    val Right((d1, d2)) = readDecks(GameArgs(1, List(DefaultDeck, file(other))), catalog): @unchecked
    assertEquals((d1.deck.cards.count(_.id == "R-19"), d2.deck.cards.count(_.id == "R-19")), (6, 5))

  test("every problem, in every file, is listed with its file before the game starts"):
    val broken = file("1xLDR-R\n4xR-01\nfour x R-02\n2xOP99-999")
    val result = readDecks(GameArgs(1, List(broken, "no/such/file.txt")), catalog)
    assertEquals(result, Left(List(
      s"$broken: line 3: \"four x R-02\" isn't countxCARDNUMBER (like 4xOP12-108)",
      s"$broken: line 4: OP99-999 isn't in the card catalog",
      "no/such/file.txt: can't read the file no/such/file.txt")))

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

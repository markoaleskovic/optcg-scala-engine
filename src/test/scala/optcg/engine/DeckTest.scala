package optcg.engine

import optcg.model.*
import Color.{Red, Green}

class DeckTest extends EngineSuite:

  def card(id: String, colors: Color*): Character = Character(id, id, colors.toSet, cost = 1, power = 1000)
  def redGreenLeader: Leader = leader.copy(colors = Set(Red, Green))
  def withCards(cards: List[DeckCard]): Deck = mixedDeck.copy(cards = cards)

  // mixedDeck's last card (index 49) has only 2 copies, so replacing it never
  // pushes another card number over the limit.
  val lastIndex = 49

  test("the test deck is legal"):
    assertEquals(deckErrors(mixedDeck), Nil)
    assert(ValidDeck.from(mixedDeck).isRight)

  test("a deck must have exactly 50 cards"):
    assertEquals(deckErrors(withCards(mixedDeck.cards.tail)), List(DeckError.WrongSize(49)))
    assertEquals(deckErrors(withCards(card("NEW", Red) :: mixedDeck.cards)), List(DeckError.WrongSize(51)))

  test("at most 4 cards with the same card number, reported once"):
    val first = mixedDeck.cards.head
    val five = mixedDeck.cards.updated(lastIndex, first)
    assertEquals(deckErrors(withCards(five)), List(DeckError.TooManyCopies(first.id, 5, 4)))

  test("copies are counted by card number, not by name"):
    val renamed = mixedDeck.cards.head match
      case c: Character => c.copy(name = "Alternate art")
      case other        => fail(s"expected a character, got $other")
    val five = mixedDeck.cards.updated(lastIndex, renamed)
    assertEquals(deckErrors(withCards(five)), List(DeckError.TooManyCopies(renamed.id, 5, 4)))

  test("cards must be the leader's color"):
    val off = mixedDeck.cards.updated(lastIndex, card("G1", Green))
    assertEquals(deckErrors(withCards(off)), List(DeckError.WrongColor("G1", Set(Green))))

  test("an off-color card is reported once, however many copies"):
    val off = mixedDeck.cards.take(46) ++ List.fill(4)(card("G1", Green))
    assertEquals(deckErrors(withCards(off)), List(DeckError.WrongColor("G1", Set(Green))))

  test("a multicolor card needs all its colors on the leader"):
    val cards = mixedDeck.cards.updated(lastIndex, card("RG", Red, Green))
    assertEquals(deckErrors(Deck(leader, cards)), List(DeckError.WrongColor("RG", Set(Red, Green))))
    assertEquals(deckErrors(Deck(redGreenLeader, cards)), Nil)

  test("a multicolor leader accepts cards of either color"):
    val cards = mixedDeck.cards.updated(lastIndex - 1, card("G1", Green)).updated(lastIndex, card("G2", Green))
    assertEquals(deckErrors(Deck(redGreenLeader, cards)), Nil)

  test("all errors are reported together, in a stable order"):
    val first = mixedDeck.cards.head
    val bad = card("G1", Green) :: mixedDeck.cards.updated(lastIndex, first)
    val expected = List(
      DeckError.WrongSize(51),
      DeckError.WrongColor("G1", Set(Green)),
      DeckError.TooManyCopies(first.id, 5, 4)
    )
    assertEquals(deckErrors(withCards(bad)), expected)
    assertEquals(ValidDeck.from(withCards(bad)), Left(expected))

  // compileErrors type-checks the snippet at compile time and returns the errors.
  // The checks match the error text, so a typo in the snippet can't make them pass.

  test("a leader can't be put in a deck"):
    assert(compileErrors("Deck(leader, List(leader))").contains("Character | optcg.model.Event | optcg.model.Stage"))

  test("a ValidDeck can only come from validation"):
    assert(compileErrors("valid(mixedDeck).deck").isEmpty) // control: the snippet setup itself compiles
    assert(compileErrors("ValidDeck(mixedDeck)").contains("does not take parameters"))
    assert(compileErrors("valid(mixedDeck).copy(deck = mixedDeck)").contains("private method copy"))

  // --- Deck-construction text (5-1-2-4) ---

  test("a card that allows any number of copies can have more than 4; the others still can't"):
    val swarm = card("SW").copy(deckRules = List(DeckRule.CopyLimit(None)))
    val cards = mixedDeck.cards.take(40) ++ List.fill(10)(swarm)
    assertEquals(deckErrors(withCards(cards)), Nil)
    assertEquals(copyLimit(swarm), None)
    assertEquals(copyLimit(card("X")), Some(MaxCopies))

  test("a card with its own lower limit: more copies than that is reported with the limit"):
    val few = card("FEW").copy(deckRules = List(DeckRule.CopyLimit(Some(2))))
    val cards = mixedDeck.cards.take(47) ++ List.fill(3)(few)
    assertEquals(deckErrors(withCards(cards)), List(DeckError.TooManyCopies("FEW", 3, 2)))

  test("a Leader's \"can't include\" text excludes the matching cards, once per card number (5-1-2-4-1)"):
    val strict = leader.copy(deckRules = List(DeckRule.CantInclude(List(Predicate.CostAtMost(1)))))
    val deck = Deck(strict, mixedDeck.cards)
    val cheap = mixedDeck.cards.distinctBy(_.id).filter(c => optcg.engine.costOf(c).exists(_ <= 1)).map(_.id)
    assert(cheap.nonEmpty)
    assertEquals(deckErrors(deck), cheap.map(DeckError.NotAllowed(_, strict.id)))
    assertEquals(deckErrors(Deck(strict.copy(deckRules = Nil), mixedDeck.cards)), Nil)

  test("deck-construction problems come after size, colors and copies"):
    val strict = leader.copy(deckRules = List(DeckRule.CantInclude(List(Predicate.Named("G1")))))
    val bad = card("G1", Green) :: mixedDeck.cards
    assertEquals(deckErrors(Deck(strict, bad)).map(_.getClass.getSimpleName),
                 List("WrongSize", "WrongColor", "NotAllowed"))

  test("a Leader's exclusion needs every condition: \"Characters with a cost of 1 or less\" leaves cheap Events allowed"):
    val strict = leader.copy(deckRules = List(DeckRule.CantInclude(List(Predicate.OfCategory(Category.Character), Predicate.CostAtMost(1)))))
    val distinct = mixedDeck.cards.distinctBy(_.id)
    val cheapChars = distinct.collect { case c: Character if c.cost <= 1 => c.id }
    assert(cheapChars.nonEmpty && distinct.exists { case e: Event => e.cost <= 1; case _ => false })
    assertEquals(deckErrors(Deck(strict, mixedDeck.cards)), cheapChars.map(DeckError.NotAllowed(_, strict.id)))

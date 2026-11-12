package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import Predicate.*
import GameEvent.{DeckShuffled, LookedAtTop, PlacedOnDeck, RevealedToHand, TrashedFromDeck}

// Deck effects: searching ("look at 5, add 1, the rest to the bottom in any order") and trashing
// from the top. The deck is secret (3-2-2); looked-at cards stay in it while the player decides
// (11-3-2); deck to hand is revealed (11-2-1); choosing nothing is allowed (8-4-4-2); the owner
// orders cards placed together (3-1-7), one at a time (3-2-3).
class DeckEffectTest extends EngineSuite:

  // distinct named cards, so positions in the deck are easy to check
  def c(name: String, types: List[CardType] = Nil): Character =
    Character(name, name, Set(Color.Red), cost = 1, power = 1000, types = types)
  val navy = List(CardType.Navy)
  val (a, b, n1, d, e, f, g) = (c("A"), c("B"), c("N1", navy), c("D"), c("E"), c("F"), c("G"))
  val deck = List(a, b, n1, d, e, f, g) // top first

  def search(take: Take = Take(1, List(HasType(CardType.Navy))), restTo: Placement = Placement.Bottom, n: Int = 5): Effect =
    Effect.LookAtTop(n, take, restTo)

  // P1 is about to play a card whose [On Play] is `effect`, with `cards` as their deck
  def start(effect: Effect, cards: List[Card] = deck): GameState =
    val card = Character("EFF", "Effect", Set(Color.Red), cost = 1, power = 2000, abilities = List(Ability(Timing.OnPlay, effect)))
    midGame(p1 = player(hand = List(card)).copy(deck = cards))

  def play(effect: Effect, cards: List[Card] = deck): GameState = run(start(effect, cards), Action.PlayCharacter("EFF"))

  def names(cards: List[Card]): List[String] = cards.map(_.name)

  // --- Searching ---

  test("look at 5: only matching cards can be taken, and taking none is always allowed (8-4-4-2)"):
    val s = play(search())
    assertEquals(s.pending.map(_.decider), Some(P1))
    assertEquals(choices(s), List(Action.Pick(2), Action.DoneSelecting)) // N1 is the 3rd card
    assertEquals(p1(s).deck, deck) // still in the deck while looked at (11-3-2)

  test("taking a card reveals it into the hand; then the owner orders the rest to the bottom, one at a time"):
    val s0 = play(search())
    assertEquals(events(s0, Action.Pick(2)), List(RevealedToHand(P1, List(n1))))
    val s1 = run(s0, Action.Pick(2))
    assertEquals(names(p1(s1).hand), List("N1"))
    // the rest (A, B, D, E) wait on top to be placed
    assertEquals(choices(s1), List(Action.PlaceNext(0), Action.PlaceNext(1), Action.PlaceNext(2), Action.PlaceNext(3)))
    // order chosen: E, then A, then D; B is last, so it ends at the very bottom
    val done = run(s1, Action.PlaceNext(3), Action.PlaceNext(0), Action.PlaceNext(1))
    assertEquals(done.pending, None)
    assertEquals(names(p1(done).deck), List("F", "G", "E", "A", "D", "B"))

  test("the cards really go to the bottom: the next draws are the cards that were below them"):
    val s = run(play(search()), Action.Pick(2), Action.PlaceNext(0), Action.PlaceNext(0), Action.PlaceNext(0))
    val afterDraw = run(s, Action.EndTurn, Action.EndTurn) // P1's next Draw Phase
    assertEquals(p1(afterDraw).hand.map(_.name).last, "F")

  test("declining (none taken) puts all 5 at the bottom"):
    val s = run(play(search()), Action.DoneSelecting)
    assertEquals(s.pending.map(_.question.getClass.getSimpleName), Some("PlaceCards"))
    assertEquals(p1(s).hand, Nil)

  test("no matching card: the take question still comes, with only Done (C10)"):
    val s0 = play(search(take = Take(1, List(HasType(CardType.ImpelDown)))))
    assertEquals(choices(s0), List(Action.DoneSelecting))
    val s = run(s0, Action.DoneSelecting)
    assertEquals(choices(s).size, 5)
    assert(choices(s).forall(_.isInstanceOf[Action.PlaceNext]))

  test("identical cards are still asked about: skipping would tell the other player (C10)"):
    val same = List.fill(5)(a) ++ List(b)
    val s0 = run(play(search(take = Take(0)), cards = same), Action.DoneSelecting)
    assertEquals(s0.pending.map(_.question.getClass.getSimpleName), Some("PlaceCards"))
    val s = run(s0, List.fill(4)(Action.PlaceNext(0))*) // the 5th, the last one left, goes by itself
    assertEquals(s.pending, None)
    assertEquals(names(p1(s).deck), List("B", "A", "A", "A", "A", "A"))

  test("the rest can go to the top in any order: the last one placed ends on top"):
    val s = run(play(search(take = Take(0), restTo = Placement.Top, n = 3)), Action.DoneSelecting, Action.PlaceNext(2), Action.PlaceNext(0))
    // A, B, N1 looked at; placed N1, then A, then B (last, automatically): B on top
    assertEquals(names(p1(s).deck).take(3), List("B", "A", "N1"))
    assertEquals(names(p1(s).deck).drop(3), List("D", "E", "F", "G"))

  test("the rest can go to the trash"):
    val s0 = play(search(restTo = Placement.Trash))
    assertEquals(events(s0, Action.Pick(2)).last, TrashedFromDeck(P1, List(a, b, d, e)))
    val s = run(s0, Action.Pick(2))
    assertEquals(names(p1(s).trash), List("A", "B", "D", "E"))
    assertEquals(names(p1(s).deck), List("F", "G"))

  test("every card stays in exactly one zone while the player decides"):
    val counts = List(play(search()), run(play(search()), Action.Pick(2)), run(play(search()), Action.Pick(2), Action.PlaceNext(0)))
      .map(s => p1(s).hand.size + p1(s).deck.size + p1(s).board.size + p1(s).trash.size)
    assertEquals(counts.distinct.size, 1)

  test("a deck smaller than n: look at what's there"):
    val s = play(search(n = 5), cards = List(a, n1))
    assertEquals(s.pending.map(_.question).collect { case q: Question.Search => q.looked.size }, Some(2))

  test("taking the last card of the deck loses the game at once (9-1-2)"):
    val s = run(play(search(), cards = List(n1)), Action.Pick(0))
    assertEquals(s.result, Some(GameResult.Winner(P2)))
    assertEquals(s.pending, None)

  test("the rest of the effect continues after the placing"):
    val s0 = play(Effect.All(List(search(take = Take(0), n = 2), Effect.Draw(1))))
    assertEquals(p1(s0).hand, Nil)
    val s = run(s0, Action.DoneSelecting, Action.PlaceNext(1))
    assertEquals(names(p1(s).hand), List("N1")) // A, B went to the bottom; the draw takes the new top
    assertEquals(names(p1(s).deck).takeRight(2), List("B", "A"))

  test("searching with \"other than [X]\" and a category"):
    val ev = Event("EV", "Event", Set(Color.Red), cost = 1)
    val s = play(search(take = Take(2, List(OfCategory(Category.Character), Not(Named("B"))))), cards = List(a, b, ev, d))
    assertEquals(choices(s), List(Action.Pick(0), Action.Pick(3), Action.DoneSelecting))

  test("the search reports what was looked at and placed (which cards stay hidden)"):
    val played = stepWithEvents(start(search(take = Take(0), n = 2), cards = List(a, b, d)), Action.PlayCharacter("EFF"))
      .fold(err => fail(err.toString), identity)
    assert(played.events.contains(LookedAtTop(P1, 2)))
    assertEquals(events(played.state, Action.DoneSelecting, Action.PlaceNext(0)), List(PlacedOnDeck(P1, 2, Placement.Bottom)))

  // --- Trash from the top ---

  test("trash n from the top: as many as there are, and an empty deck loses"):
    assertEquals(names(p1(play(Effect.TrashFromTop(2))).trash), List("A", "B"))
    assertEquals(play(Effect.TrashFromTop(2), cards = List(a)).result, Some(GameResult.Winner(P2)))

  // --- Rejections ---

  test("only offered picks and placements are accepted"):
    val s = play(search())
    assertEquals(rejected(s, Action.Pick(0)), GameError.NoSuchOption(0)) // A doesn't match
    assertEquals(rejected(s, Action.PlaceNext(0)), GameError.NoDecision)
    val placing = run(s, Action.DoneSelecting)
    assertEquals(rejected(placing, Action.PlaceNext(5)), GameError.NoSuchOption(5))
    assertEquals(rejected(midGame(), Action.Pick(0)), GameError.NoDecision)

  // --- Shuffling by an effect (3-2-4) and "draw up to X" (4-5-4) ---

  test("shuffle your deck: the same cards, in an order from the seed, which moves on"):
    val s0 = start(Effect.ShuffleDeck)
    val o = stepWithEvents(s0, Action.PlayCharacter("EFF")).fold(e => fail(e.toString), identity)
    assertEquals(o.events.last, DeckShuffled(P1))
    assertEquals(p1(o.state).deck.sortBy(_.id), deck.sortBy(_.id))
    assertNotEquals(o.state.seed, s0.seed)
    val again = stepWithEvents(s0, Action.PlayCharacter("EFF")).fold(e => fail(e.toString), identity)
    assertEquals(p1(again.state).deck, p1(o.state).deck) // the same seed gives the same order

  test("draw up to 2: before each card the player may stop"):
    val s0 = play(Effect.Draw(2, upTo = true))
    assertEquals(choices(s0), List(Action.Yes, Action.No))
    val one = run(s0, Action.Yes)
    assertEquals((names(p1(one).hand), choices(one)), (List("A"), List(Action.Yes, Action.No)))
    val stopped = run(one, Action.No)
    assertEquals((names(p1(stopped).hand), stopped.pending), (List("A"), None))
    assertEquals(names(p1(run(one, Action.Yes)).hand), List("A", "B"))
    assertEquals(p1(run(s0, Action.No)).hand, Nil)

  test("draw up to X with an empty deck asks nothing; with 0 it does nothing"):
    assertEquals(play(Effect.Draw(0, upTo = true)).pending, None)
    assertEquals(play(Effect.Draw(2, upTo = true), cards = Nil).pending, None)

package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import Predicate.*
import GameEvent.CardsMoved

// Choosing cards in a hand or trash (Effect.Move). The hand's owner chooses from it (3-4-2); the
// effect's player chooses from the open trash (3-5). As many as possible up to N (8-4-4-1), or 0
// when choosing from a hand by a property (8-4-4-2).
class HandEffectTest extends EngineSuite:

  def c(name: String, types: List[CardType] = Nil, cost: Int = 1): Character =
    Character(name, name, Set(Color.Red), cost = cost, power = 1000, types = types)
  val (a, b, n1) = (c("A"), c("B"), c("N1", List(CardType.Navy)))

  def move(from: Zone, to: Destination, count: Int = 1, upTo: Boolean = false, where: List[Predicate] = Nil,
           whose: Side = Side.Yours) = Effect.Move(from, to, count, upTo, where, whose)

  // P1 plays a card whose [On Play] is `effect`
  def play(effect: Effect, p1: Player = player(), p2: Player = player()): GameState =
    val card = Character("EFF", "Effect", Set(Color.Red), cost = 1, power = 2000, abilities = List(Ability(Timing.OnPlay, effect)))
    run(midGame(p1 = p1.copy(hand = card :: p1.hand), p2 = p2), Action.PlayCharacter("EFF"))

  def names(cards: List[Card]): List[String] = cards.map(_.name)

  // --- Trash from hand ---

  test("\"Trash 1 card from your hand\": the owner chooses, and must choose one (8-4-4-1)"):
    val s = play(move(Zone.Hand, Destination.Trash), p1 = player(hand = List(a, b)))
    assertEquals(s.pending.map(_.decider), Some(P1))
    assertEquals(legalActions(s), List(Action.Pick(0), Action.Pick(1)))
    assertEquals(rejected(s, Action.DoneSelecting), GameError.SelectionIncomplete(1))
    assertEquals(events(s, Action.Pick(1)), List(CardsMoved(P1, List(b), Zone.Hand, Destination.Trash)))
    val after = run(s, Action.Pick(1))
    assertEquals((names(p1(after).hand), names(p1(after).trash)), (List("A"), List("B")))

  test("\"Your opponent trashes 1 card from their hand\": the opponent chooses from their own hand"):
    val s = play(move(Zone.Hand, Destination.Trash, whose = Side.Opponents), p2 = player(hand = List(a, b)))
    assertEquals(s.pending.map(_.decider), Some(P2))
    assertEquals(actingPlayer(s), P2)
    assertEquals(names(p2(run(s, Action.Pick(0))).trash), List("A"))

  test("choosing from a hand by a property: the owner may choose none, even if one matches (8-4-4-2)"):
    val s = play(move(Zone.Hand, Destination.Trash, where = List(HasType(CardType.Navy))), p1 = player(hand = List(a, n1)))
    assertEquals(legalActions(s), List(Action.Pick(1), Action.DoneSelecting))
    assertEquals(names(p1(run(s, Action.DoneSelecting)).hand), List("A", "N1"))

  test("from the hand even a choice with one answer is asked: one card, or identical copies (C10)"):
    val one = play(move(Zone.Hand, Destination.Trash), p1 = player(hand = List(a)))
    assertEquals(legalActions(one), List(Action.Pick(0)))
    assertEquals(names(p1(run(one, Action.Pick(0))).trash), List("A"))
    val twins = play(move(Zone.Hand, Destination.Trash), p1 = player(hand = List(a, a)))
    assertEquals(legalActions(twins), List(Action.Pick(0), Action.Pick(1)))
    assertEquals((names(p1(run(twins, Action.Pick(1))).hand), names(p1(run(twins, Action.Pick(1))).trash)), (List("A"), List("A")))

  test("no matching card in hand: still asked, with only Done (C10)"):
    val s = play(move(Zone.Hand, Destination.Trash, where = List(HasType(CardType.Navy))), p1 = player(hand = List(a, b)))
    assertEquals(legalActions(s), List(Action.DoneSelecting))
    assertEquals(names(p1(run(s, Action.DoneSelecting)).hand), List("A", "B"))

  test("from the open trash a choice with one answer is still made at once"):
    val s = play(move(Zone.Trash, Destination.Hand), p1 = player().copy(trash = List(a)))
    assertEquals((s.pending, names(p1(s).hand)), (None, List("A")))

  test("an empty hand: nothing to choose, nothing happens"):
    val s = play(move(Zone.Hand, Destination.Trash))
    assertEquals((s.pending, p1(s).trash), (None, Nil))

  test("\"up to 2\": pick one at a time, finish early with DoneSelecting"):
    val s0 = play(move(Zone.Hand, Destination.Trash, count = 2, upTo = true), p1 = player(hand = List(a, b, n1)))
    val s1 = run(s0, Action.Pick(2))
    assertEquals(legalActions(s1), List(Action.Pick(0), Action.Pick(1), Action.DoneSelecting))
    assertEquals(names(p1(run(s1, Action.DoneSelecting)).trash), List("N1"))

  // --- Trash to hand ---

  test("\"Add up to 1 {Navy} card from your trash to your hand\": the effect's player chooses matching cards"):
    val s = play(move(Zone.Trash, Destination.Hand, upTo = true, where = List(HasType(CardType.Navy))),
                 p1 = player().copy(trash = List(a, n1, b)))
    assertEquals(legalActions(s), List(Action.Pick(1), Action.DoneSelecting))
    val after = run(s, Action.Pick(1))
    assertEquals((names(p1(after).hand), names(p1(after).trash)), (List("N1"), List("A", "B")))

  // --- Hand to the bottom of the deck ---

  test("\"Place 2 cards from your hand at the bottom of your deck\": in the order chosen, the last one deepest"):
    val s = run(play(move(Zone.Hand, Destination.DeckBottom, count = 2), p1 = player(hand = List(a, b, n1), deck = 3)),
                Action.Pick(2), Action.Pick(0))
    assertEquals(names(p1(s).deck).takeRight(2), List("N1", "A"))
    assertEquals(names(p1(s).hand), List("B"))

  // --- Integration ---

  test("the rest of the effect runs after the choice"):
    val s = play(Effect.All(List(move(Zone.Hand, Destination.Trash), Effect.Draw(1))), p1 = player(hand = List(a, b)))
    assertEquals(p1(run(s, Action.Pick(0))).hand.size, 2) // B kept + 1 drawn

  test("only offered picks are accepted, and the minimum is enforced"):
    val s = play(move(Zone.Hand, Destination.Trash), p1 = player(hand = List(a, b)))
    assertEquals(rejected(s, Action.Pick(5)), GameError.NoSuchOption(5))
    assertEquals(rejected(s, Action.Yes), GameError.NoDecision)

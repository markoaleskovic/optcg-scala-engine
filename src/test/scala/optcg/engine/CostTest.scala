package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import GameEvent.{CardRested, CardsDrawn, CardsMoved, DonRested, DonReturned}

// Activation costs (8-3-1): optional on auto abilities (8-3-1-4), paid in order (8-3-1-1), and an
// ability whose cost can't be paid doesn't activate (8-3-1-3)
class CostTest extends EngineSuite:

  def onPlay(effect: Effect, cost: Cost*): Character =
    Character("EFF", "Effect", Set(Color.Red), cost = 1, power = 2000, abilities = List(Ability(Timing.OnPlay, effect, Nil, cost.toList)))

  // P1 plays the card (cost 1 DON!!), so P1 has `activeDon - 1` active DON!! afterwards
  def play(card: Character, p1: Player = player()): GameState =
    run(midGame(p1 = p1.copy(hand = card :: p1.hand)), Action.PlayCharacter("EFF"))

  val (a, b) = (Character("A", "A", Set(Color.Red), cost = 1, power = 1000), Character("B", "B", Set(Color.Red), cost = 1, power = 1000))
  val draw2 = Effect.Draw(2)
  def newChar(s: GameState): CardRef = CardRef.Char(p1(s).board.find(_.card.id == "EFF").map(_.instanceId.text).getOrElse(fail("not played")))

  // --- The question, and 8-3-1-3 / 8-3-1-4 ---

  test("a cost on an auto ability asks first; No means no cost and no effect (8-3-1-4)"):
    val s = play(onPlay(draw2, Cost.TrashFromHand(1)), p1 = player(hand = List(a, b)))
    assertEquals(choices(s), List(Action.Yes, Action.No))
    val no = run(s, Action.No)
    assertEquals((p1(no).hand, p1(no).trash), (List(a, b), Nil))

  test("trash 1 card from your hand: choose which, then the effect"):
    val s0 = run(play(onPlay(draw2, Cost.TrashFromHand(1)), p1 = player(hand = List(a, b))), Action.Yes)
    assertEquals(choices(s0), List(Action.Pick(0), Action.Pick(1))) // exactly 1: no DoneSelecting
    assertEquals(events(s0, Action.Pick(1)), List(CardsMoved(P1, List(b), Zone.Hand, Destination.Trash), CardsDrawn(P1, 2)))

  test("a cost that can't be paid: the ability doesn't activate and nobody is asked (8-3-1-3)"):
    val s = play(onPlay(draw2, Cost.TrashFromHand(1)))
    assertEquals((s.pending, p1(s).hand), (None, Nil))

  test("a trash cost the hand can't match: still asked, with only No (8-3-1-3, C10)"):
    val navyOnly = Cost.TrashFromHand(1, List(Predicate.HasType(CardType.Navy)))
    val s = play(onPlay(draw2, navyOnly), p1 = player(hand = List(a)))
    assertEquals(choices(s), List(Action.No))
    assertEquals(rejected(s, Action.Yes), GameError.CantPayCost)
    assertEquals(p1(run(s, Action.No)).hand, List(a))
    val navy = Character("NV", "Navy", Set(Color.Red), cost = 1, power = 1000, types = List(CardType.Navy))
    assertEquals(choices(play(onPlay(draw2, navyOnly), p1 = player(hand = List(a, navy)))), List(Action.Yes, Action.No))

  // --- Each cost ---

  test("rest this Character: it ends up rested, then the effect"):
    val s = run(play(onPlay(draw2, Cost.RestThis)), Action.Yes)
    assert(p1(s).board.find(_.card.id == "EFF").exists(_.rested))
    assertEquals(p1(s).hand.size, 2)

  test("①① rests 2 active DON!! (8-3-1-5); with too few active DON!! it can't be paid"):
    val s = run(play(onPlay(draw2, Cost.RestDon(2)), p1 = player(don = 5, activeDon = 5)), Action.Yes)
    assertEquals((p1(s).don, p1(s).activeDon), (5, 2)) // 1 for playing the card, 2 for the cost
    assertEquals(play(onPlay(draw2, Cost.RestDon(2)), p1 = player(don = 2, activeDon = 2)).pending, None)

  test("DON!! −1 with DON!! in one place only: no question, it goes back to the DON!! deck (8-3-1-6)"):
    // 1 DON!!, spent to play the card: the only DON!! left is rested in the cost area
    val s = run(play(onPlay(draw2, Cost.DonMinus(1)), p1 = player(don = 1, activeDon = 1)), Action.Yes)
    assertEquals((s.pending, p1(s).don, p1(s).activeDon), (None, 0, 0))
    assertEquals(p1(s).hand.size, 2)

  test("DON!! −1 with active and rested DON!!: the player chooses where from"):
    val s0 = run(play(onPlay(draw2, Cost.DonMinus(1)), p1 = player(don = 3, activeDon = 3)), Action.Yes)
    // after paying 1 to play the card: 2 active and 1 rested
    assertEquals(choices(s0), List(Action.ReturnDon(DonSource.CostRested), Action.ReturnDon(DonSource.CostActive)))
    val s = run(s0, Action.ReturnDon(DonSource.CostActive))
    assertEquals((p1(s).don, p1(s).activeDon), (2, 1))
    assertEquals(p1(s).hand.size, 2)

  test("DON!! −1 from a card it was given to lowers that card's power"):
    val s0 = run(play(onPlay(draw2, Cost.DonMinus(1)), p1 = player(don = 3, activeDon = 2, leaderDon = 1)), Action.Yes)
    assertEquals(powerOf(s0, P1, CardRef.Leader), Some(6000))
    val s = run(s0, Action.ReturnDon(DonSource.Given(CardRef.Leader)))
    assertEquals((p1(s).leader.attachedDon, p1(s).don, powerOf(s, P1, CardRef.Leader)), (0, 2, Some(5000)))

  test("DON!! given to a card isn't also rested in the cost area: only the places that really hold DON!! are offered"):
    // 3 DON!!: 2 active in the cost area, 1 on the Leader, none rested in the cost area
    val p = player(don = 3, activeDon = 2, leaderDon = 1)
    assertEquals(restedInCost(p), 0)
    assertEquals(donSources(p), List(DonSource.CostActive, DonSource.Given(CardRef.Leader)))

  test("DON!! −X with exactly X DON!! on the field: all of them go, without asking"):
    val s = run(play(onPlay(draw2, Cost.DonMinus(2)), p1 = player(don = 2, activeDon = 2, leaderDon = 0)), Action.Yes)
    assertEquals((s.pending, p1(s).don, p1(s).activeDon), (None, 0, 0))

  test("DON!! −X more than the DON!! on the field can't be paid"):
    assertEquals(play(onPlay(draw2, Cost.DonMinus(3)), p1 = player(don = 2, activeDon = 2)).pending, None)

  // --- Order and combinations ---

  test("several costs are paid in order, top to bottom, before the effect (8-3-1-1)"):
    val card = onPlay(draw2, Cost.RestThis, Cost.RestDon(1), Cost.TrashFromHand(1))
    val asked = play(card, p1 = player(hand = List(a, b)))
    val ref = newChar(asked)
    val order = events(asked, Action.Yes, Action.Pick(0)).collect {
      case CardRested(_, r) if r == ref                     => "rest this"
      case DonRested(_, n)                                   => s"rest $n DON!!"
      case CardsMoved(_, _, Zone.Hand, Destination.Trash)    => "trash"
      case CardsDrawn(_, n)                                  => s"draw $n"
    }
    assertEquals(order, List("rest this", "rest 1 DON!!", "trash", "draw 2"))

  test("a cost on [On K.O.]: \"rest this Character\" can't be paid from the trash"):
    val ko = Character("KO", "KO", Set(Color.Red), cost = 1, power = 1000,
      abilities = List(Ability(Timing.OnKO, draw2, Nil, List(Cost.RestThis))))
    val s = run(midGame(p1 = player(leaderDon = 1), p2 = player(board = List(inPlay("p2k", card = ko, rested = true)))),
                Action.Attack(CardRef.Leader, CardRef.Char("p2k")), Action.NoCounter)
    assertEquals((s.pending, p2(s).hand), (None, Nil))

  // --- Rejections ---

  test("only offered DON!! sources are accepted"):
    val s0 = run(play(onPlay(draw2, Cost.DonMinus(1)), p1 = player(don = 3, activeDon = 3)), Action.Yes)
    assertEquals(rejected(s0, Action.ReturnDon(DonSource.Given(CardRef.Leader))), GameError.NoDonThere(DonSource.Given(CardRef.Leader)))
    assertEquals(rejected(midGame(), Action.ReturnDon(DonSource.CostActive)), GameError.NoDecision)

  // --- A cost that falls short while being paid (8-3-1-3-1, R9) ---

  val navy = Character("NV", "Navy", Set(Color.Red), cost = 1, power = 1000, types = List(CardType.Navy))
  val trashNavy = Cost.TrashFromHand(1, List(Predicate.HasType(CardType.Navy)))

  test("two trash costs sharing one match: the second falls short, the effect doesn't happen, nothing gets stuck (R9)"):
    val s0 = run(play(onPlay(draw2, trashNavy, trashNavy), p1 = player(hand = List(navy, a))), Action.Yes)
    val s1 = run(s0, Action.Pick(0)) // the only Navy card pays the first cost
    assertEquals(choices(s1), List(Action.DoneSelecting)) // the second has nothing to take: as much as possible is none
    val s = run(s1, Action.DoneSelecting)
    assertEquals((s.pending, p1(s).hand, p1(s).trash), (None, List(a), List(navy))) // no cards drawn

  test("a choice that leaves a later cost short: the costs after it are still paid as far as possible, the effect is off"):
    val card = onPlay(draw2, Cost.TrashFromHand(1), trashNavy, Cost.RestDon(1))
    val s0 = run(play(card, p1 = player(hand = List(navy, a))), Action.Yes)
    val es = events(s0, Action.Pick(0), Action.DoneSelecting) // trash the Navy card for the first cost
    assertEquals(es, List(CardsMoved(P1, List(navy), Zone.Hand, Destination.Trash), DonRested(P1, 1)))
    val s = run(s0, Action.Pick(0), Action.DoneSelecting)
    assertEquals((p1(s).hand, p1(s).activeDon), (List(a), 8)) // 10 − 1 to play − 1 for ①; no draw

  test("the same costs paid well: the effect happens"):
    val card = onPlay(draw2, Cost.TrashFromHand(1), trashNavy)
    val s = run(play(card, p1 = player(hand = List(navy, a))), Action.Yes, Action.Pick(1), Action.Pick(0))
    assertEquals((p1(s).trash, p1(s).hand.size), (List(a, navy), 2))

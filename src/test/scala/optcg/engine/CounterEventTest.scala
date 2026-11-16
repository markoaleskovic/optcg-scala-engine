package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import GameEvent.EventActivated

// [Counter] Events (7-1-3-1-2, 10-2-4-1): the defender uses them in the Counter Step, paying with
// their own active DON!!, as often as they like next to counter cards
class CounterEventTest extends EngineSuite:

  def counterEvent(effect: Effect, cost: Int = 1, extra: List[Cost] = Nil, id: String = "CE"): Event =
    Event(id, s"Counter $id", Set(Color.Red), cost, abilities = List(Ability(Timing.Counter, effect, Nil, extra)))
  val plus3k = counterEvent(Effect.PowerMod(
    Target.Choose(CardFilter(Side.Yours, Set(Kind.Leader, Kind.Character)), 1, upTo = true), 3000, Duration.ThisBattle))
  val use = Action.ActivateEvent("CE")
  val leaderAttack = Action.Attack(CardRef.Leader, CardRef.Leader)

  // P1 attacks P2's Leader, 5000 against 5000; P2 decides in the Counter Step
  def attacked(hand: List[Card], activeDon: Int = 10, p1Board: List[CardInPlay] = Nil): GameState =
    run(midGame(p1 = player(board = p1Board), p2 = player(hand = hand, activeDon = activeDon)), leaderAttack)

  test("the defender uses it in the Counter Step: their DON!! are rested, it's trashed, then it resolves (7-1-3-1-2)"):
    val s0 = attacked(List(plus3k))
    assert(choices(s0).contains(use))
    val events = stepWithEvents(s0, use).fold(e => fail(e.toString), _.events)
    assertEquals(events, List(EventActivated(P2, plus3k)))
    val asked = run(s0, use)
    assertEquals(asked.pending.map(_.decider), Some(P2))
    assertEquals((p2(asked).hand, p2(asked).trash, p2(asked).activeDon), (Nil, List(plus3k), 9))
    val s = run(asked, Action.Select(P2, CardRef.Leader))
    assertEquals(s.battle.map(_.step), Some(BattleStep.Counter)) // still countering
    val done = run(s, Action.NoCounter)
    assertEquals(p2(done).life.size, 5) // 5000 against 8000: no damage

  test("its power lasts only this battle (7-1-5-4)"):
    val s = run(attacked(List(plus3k)), use, Action.Select(P2, CardRef.Leader), Action.NoCounter)
    assertEquals(s.modifiers, Nil)

  test("several in one Counter Step, together with counter cards"):
    val s0 = attacked(List(plus3k, plus3k, counter1k))
    val s = run(s0, use, Action.Select(P2, CardRef.Leader), use, Action.Select(P2, CardRef.Leader),
                Action.Counter("K1", CardRef.Leader))
    assertEquals(powerOf(s, P2, CardRef.Leader), Some(12000))
    assertEquals((p2(s).hand, p2(s).activeDon), (Nil, 8))

  test("paid with the defender's active DON!! only"):
    val s = attacked(List(plus3k), activeDon = 0)
    assert(!choices(s).contains(use))
    assertEquals(rejected(s, use), GameError.NotEnoughDon(1, 0))

  test("only in the Counter Step (10-2-4-1): not in the Block Step, not as a [Main] Event"):
    val blocker = vanilla.copy(keywords = Set(Keyword.Blocker))
    val blockStep = run(midGame(p2 = player(hand = List(plus3k), board = List(inPlay("p2b", card = blocker)))), leaderAttack)
    assertEquals(blockStep.battle.map(_.step), Some(BattleStep.Block))
    assert(!choices(blockStep).contains(use))
    assertEquals(rejected(blockStep, use), GameError.WrongBattleStep(BattleStep.Block))
    val main = midGame(p1 = player(hand = List(plus3k)))
    assert(!choices(main).contains(use))
    assertEquals(rejected(main, use), GameError.NotAMainEvent("CE"))

  test("an Event with both [Main] and [Counter] uses the one for the moment"):
    val both = Event("BOTH", "Both", Set(Color.Red), cost = 1, abilities = List(
      Ability(Timing.Main, Effect.Draw(1)),
      Ability(Timing.Counter, Effect.PowerMod(Target.YourLeader, 2000, Duration.ThisBattle))))
    val inMain = run(midGame(p1 = player(hand = List(both))), Action.ActivateEvent("BOTH"))
    assertEquals(p1(inMain).hand.size, 1) // drew 1
    val inCounter = run(attacked(List(both)), Action.ActivateEvent("BOTH"))
    assertEquals((powerOf(inCounter, P2, CardRef.Leader), p2(inCounter).hand), (Some(7000), Nil))

  test("removing the attacker ends the battle without damage (7-1-3-1-3)"):
    val ko = counterEvent(Effect.KO(Target.Choose(CardFilter(Side.Opponents, Set(Kind.Character)), 1, upTo = true)))
    val s0 = run(midGame(p1 = player(board = List(inPlay("p1a", card = big))), p2 = player(hand = List(ko))),
                 Action.Attack(CardRef.Char("p1a"), CardRef.Leader))
    val s = run(s0, use, Action.Select(P1, CardRef.Char("p1a")), Action.NoCounter)
    assertEquals((p1(s).board, p2(s).life.size, s.battle), (Nil, 5, None))

  test("its own \"You may [cost]:\" is the defender's question"):
    val costly = counterEvent(Effect.PowerMod(Target.YourLeader, 4000, Duration.ThisBattle), extra = List(Cost.TrashFromHand(1)))
    val s0 = run(attacked(List(costly, vanilla)), use)
    assertEquals(s0.pending.map(_.decider), Some(P2))
    val s = run(s0, Action.Yes, Action.Pick(0)) // the hand is asked even with one card (C10)
    assertEquals((powerOf(s, P2, CardRef.Leader), p2(s).hand), (Some(9000), Nil))

  test("the attacked card left in the Counter Step: no counter is offered for it, and there's no damage (7-1-3-1-3)"):
    val bounce = counterEvent(Effect.ReturnToHand(Target.AllMatching(CardFilter(Side.Yours, Set(Kind.Character)))), cost = 0)
    val s0 = midGame(p1 = player(board = List(inPlay("p1a", card = big))),
                     p2 = player(hand = List(bounce, counter1k), board = List(inPlay("p2a", rested = true))))
    val s = run(s0, Action.Attack(CardRef.Char("p1a"), CardRef.Char("p2a")), use)
    assertEquals(choices(s), List(Action.Counter("K1", CardRef.Leader), Action.NoCounter))
    assertEquals(rejected(s, Action.Counter("K1", CardRef.Char("p2a"))), GameError.IllegalTarget(CardRef.Char("p2a")))
    for a <- choices(s) do assert(step(s, a).isRight, a.toString)
    val after = run(s, Action.NoCounter)
    assertEquals((after.battle, p2(after).life.size, p2(after).hand.contains(vanilla)), (None, 5, true))

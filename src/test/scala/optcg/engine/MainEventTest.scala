package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import GameEvent.{CardsDrawn, CharacterKOd, EventActivated}

// [Main] Events (2-7-3, 8-4-2, 10-2-3-1): used from the hand in the Main Phase; pay, trash, then resolve
class MainEventTest extends EngineSuite:

  def event(effect: Effect, cost: Int = 1, extra: List[Cost] = Nil, id: String = "EV", timing: Timing = Timing.Main): Event =
    Event(id, s"Event $id", Set(Color.Red), cost, abilities = List(Ability(timing, effect, Nil, extra)))

  val act = Action.ActivateEvent("EV")
  def events(s: GameState, a: Action): List[GameEvent] = stepWithEvents(s, a).fold(e => fail(e.toString), _.events)
  def withHand(hand: List[Card], activeDon: Int = 10, deck: Int = 30): GameState =
    midGame(p1 = player(hand = hand, activeDon = activeDon, deck = deck), p2 = player(board = List(inPlay("p2a"))))

  // --- Activating ---

  test("listed when affordable; activating rests DON!!, trashes it, then resolves (2-7-3)"):
    val ev = event(Effect.Draw(2), cost = 2)
    val s0 = withHand(List(ev), activeDon = 3)
    assert(legalActions(s0).contains(act))
    assertEquals(events(s0, act), List(EventActivated(P1, ev), CardsDrawn(P1, 2)))
    val s = run(s0, act)
    assertEquals((p1(s).hand.size, p1(s).trash, p1(s).activeDon, s.pending), (2, List(ev), 1, None))

  test("the Event is already in the trash while its effect asks a question (8-4-2)"):
    val ev = event(Effect.KO(Target.Choose(CardFilter(Side.Opponents, Set(Kind.Character)), 1, upTo = true)))
    val s = run(withHand(List(ev)), act)
    assertEquals(s.pending.map(_.decider), Some(P1))
    assertEquals((p1(s).hand, p1(s).trash), (Nil, List(ev)))
    assertEquals(p2(run(s, Action.Select(P2, CardRef.Char("p2a")))).board, Nil)

  test("auto effects it causes resolve after it (8-6-3)"):
    val koDraw = Character("KD", "KD", Set(Color.Red), cost = 1, power = 1000, abilities = List(Ability(Timing.OnKO, Effect.Draw(1))))
    val ev = event(Effect.All(List(Effect.KO(Target.AllMatching(CardFilter(Side.Opponents, Set(Kind.Character)))), Effect.Draw(1))))
    val s0 = midGame(p1 = player(hand = List(ev)), p2 = player(board = List(inPlay("p2k", card = koDraw))))
    val order = events(s0, act).collect {
      case EventActivated(_, _) => "Event"
      case CharacterKOd(_, _)   => "K.O."
      case CardsDrawn(P1, _)    => "P1 draws (rest of the Event)"
      case CardsDrawn(P2, _)    => "P2 draws ([On K.O.])"
    }
    assertEquals(order, List("Event", "K.O.", "P1 draws (rest of the Event)", "P2 draws ([On K.O.])"))

  test("drawing the last card loses the game at once (9-1-2)"):
    val s = run(withHand(List(event(Effect.Draw(2))), deck = 1), act)
    assertEquals(s.result, Some(GameResult.Winner(P2)))

  // --- The Event's own "You may [cost]:" ---

  test("\"You may [cost]:\" asks; No means no effect, but the Event is still used (8-3-1-4)"):
    val ev = event(Effect.Draw(2), extra = List(Cost.TrashFromHand(1)))
    val s0 = run(withHand(List(ev, vanilla)), act)
    assertEquals(s0.pending.map(_.decider), Some(P1))
    val s = run(s0, Action.No)
    assertEquals((p1(s).hand, p1(s).trash, p1(s).activeDon), (List(vanilla), List(ev), 9))
    assertEquals(p1(run(s0, Action.Yes)).hand.size, 2) // trashed the vanilla, drew 2

  test("if its own cost can't be paid, the Event can still be used: nothing is asked and the effect doesn't happen (8-3-1-3, 8-5)"):
    val ev = event(Effect.Draw(2), extra = List(Cost.TrashFromHand(1)))
    val s0 = withHand(List(ev)) // after the Event is trashed, the hand is empty
    assert(legalActions(s0).contains(act))
    val s = run(s0, act)
    assertEquals((s.pending, p1(s).hand, p1(s).trash), (None, Nil, List(ev)))

  test("① is paid from the DON!! left after the Event's cost"):
    val ev = event(Effect.Draw(1), cost = 1, extra = List(Cost.RestDon(1)))
    val short = run(withHand(List(ev), activeDon = 1), act)
    assertEquals((short.pending, p1(short).hand), (None, Nil)) // 1 DON!! paid for the card, none left for ①
    val s = run(withHand(List(ev), activeDon = 2), act, Action.Yes)
    assertEquals((p1(s).activeDon, p1(s).hand.size), (0, 1))

  // --- When it can't be activated ---

  test("not when it costs more than the active DON!!"):
    val s = withHand(List(event(Effect.Draw(1), cost = 3)), activeDon = 2)
    assert(!legalActions(s).contains(act))
    assertEquals(rejected(s, act), GameError.NotEnoughDon(3, 2))

  test("a Character, or an Event without [Main], can't be activated as a [Main] Event"):
    val noMain = event(Effect.Draw(1), timing = Timing.OnPlay)
    val s = withHand(List(vanilla, noMain))
    assert(!legalActions(s).exists(_.isInstanceOf[Action.ActivateEvent]))
    assertEquals(rejected(s, Action.ActivateEvent("VAN")), GameError.NotAMainEvent("VAN"))
    assertEquals(rejected(s, act), GameError.NotAMainEvent("EV"))
    assertEquals(rejected(s, Action.ActivateEvent("nope")), GameError.CardNotInHand("nope"))

  test("only from your own hand, in the Main Phase, outside a battle (10-2-3-1), and not while a decision is pending"):
    val ev = event(Effect.Draw(1))
    assertEquals(rejected(midGame(p2 = player(hand = List(ev))), act), GameError.CardNotInHand("EV"))
    // in a battle ActivateEvent is the defender's [Counter]: the attacker's Event isn't theirs to use,
    // and a [Main]-only Event in the defender's hand isn't a [Counter] Event
    val inBattle = run(midGame(p1 = player(hand = List(ev)), p2 = player(hand = List(ev))), Action.Attack(CardRef.Leader, CardRef.Leader))
    assert(!legalActions(inBattle).contains(act))
    assertEquals(rejected(inBattle, act), GameError.NotACounterEvent("EV"))
    val may = event(Effect.May(Effect.Draw(1)), id = "MAY")
    val asking = run(withHand(List(may, ev)), Action.ActivateEvent("MAY"))
    assertEquals(rejected(asking, act), GameError.DecisionPending)

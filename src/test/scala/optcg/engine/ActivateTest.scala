package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import GameEvent.{CardRested, CardsDrawn, CharacterKOd, DonRested}

// [Activate: Main] (6-5-4-1, 10-2-2-1): a Main Phase action of the turn player, not in battle;
// conditions, [Once Per Turn] and cost checked first (8-4-1, 8-3-1-3); no "you may" question
class ActivateTest extends EngineSuite:

  def activator(effect: Effect, cost: List[Cost] = Nil, once: Boolean = false, conditions: List[Condition] = Nil,
                id: String = "ACT"): Character =
    Character(id, id, Set(Color.Red), cost = 2, power = 3000,
              abilities = List(Ability(Timing.ActivateMain, effect, conditions, cost, once)))

  val act = Action.Activate(CardRef.Char("p1a"), 0)
  def withActivator(card: Character, p1: Player = player()): GameState =
    midGame(p1 = p1.copy(board = p1.board :+ inPlay("p1a", card = card)))

  def events(s: GameState, a: Action): List[GameEvent] = stepWithEvents(s, a).fold(e => fail(e.toString), _.events)

  // --- Listing and activating ---

  test("listed as an action, and activating pays the cost then resolves, without a question"):
    val s0 = withActivator(activator(Effect.Draw(1), List(Cost.RestThis, Cost.RestDon(1))))
    assert(legalActions(s0).contains(act))
    assertEquals(events(s0, act), List(CardRested(P1, CardRef.Char("p1a")), DonRested(P1, 1), CardsDrawn(P1, 1)))
    val s = run(s0, act)
    assertEquals((s.pending, p1(s).hand.size, p1(s).activeDon), (None, 1, 9))

  test("a Leader's [Activate: Main]"):
    val l = leader.copy(abilities = List(Ability(Timing.ActivateMain, Effect.Draw(1), Nil, List(Cost.RestDon(1)), oncePerTurn = true)))
    val s = run(midGame(p1 = player().copy(leader = l)), Action.Activate(CardRef.Leader, 0))
    assertEquals(p1(s).hand.size, 1)

  test("[Once Per Turn]: once, then not listed, then available again next turn"):
    val s0 = withActivator(activator(Effect.Draw(1), once = true))
    val s1 = run(s0, act)
    assert(!legalActions(s1).contains(act))
    assertEquals(rejected(s1, act), GameError.AbilityUnusable(CardRef.Char("p1a"), 0))
    assert(legalActions(run(s1, Action.EndTurn, Action.EndTurn)).contains(act))

  test("without [Once Per Turn], as often as the cost can be paid"):
    val s0 = withActivator(activator(Effect.Draw(1), List(Cost.RestDon(1))), p1 = player(don = 2, activeDon = 2))
    val s = run(s0, act, act)
    assertEquals(p1(s).hand.size, 2)
    assert(!legalActions(s).contains(act)) // no active DON!! left

  // --- When it can't be activated ---

  test("not when the cost can't be paid (8-3-1-3)"):
    val s = withActivator(activator(Effect.Draw(1), List(Cost.TrashFromHand(1))))
    assert(!legalActions(s).contains(act))
    assertEquals(rejected(s, act), GameError.AbilityUnusable(CardRef.Char("p1a"), 0))

  test("not when its conditions don't hold ([DON!! x1] counts DON!! given to this card)"):
    val needsDon = activator(Effect.Draw(1), conditions = List(Condition.DonAtLeast(1)))
    val without = midGame(p1 = player(board = List(inPlay("p1a", card = needsDon))))
    assertEquals(rejected(without, act), GameError.AbilityUnusable(CardRef.Char("p1a"), 0))
    val withDon = midGame(p1 = player(board = List(inPlay("p1a", card = needsDon, don = 1))))
    assert(legalActions(withDon).contains(act))

  test("only on your own cards, in your own turn"):
    val s = midGame(p2 = player(board = List(inPlay("p2a", card = activator(Effect.Draw(1))))))
    assertEquals(rejected(s, Action.Activate(CardRef.Char("p2a"), 0)), GameError.NoSuchAbility(CardRef.Char("p2a"), 0))

  test("not during a battle (10-2-2-1), nor while a decision is pending"):
    val s0 = withActivator(activator(Effect.Draw(1)))
    val inBattle = run(s0, Action.Attack(CardRef.Leader, CardRef.Leader))
    assertEquals(rejected(inBattle, act), GameError.BattlePending)
    val asking = withActivator(activator(Effect.Draw(1)), p1 = player(hand = List(Character("MAY", "May", Set(Color.Red), cost = 1,
      power = 1000, abilities = List(Ability(Timing.OnPlay, Effect.May(Effect.Draw(1))))))))
    assertEquals(rejected(run(asking, Action.PlayCharacter("MAY")), act), GameError.DecisionPending)

  test("a bad index, or an ability that isn't [Activate: Main], isn't an action"):
    val s = withActivator(activator(Effect.Draw(1)).copy(abilities = List(Ability(Timing.OnPlay, Effect.Draw(1)))))
    assertEquals(rejected(s, act), GameError.NoSuchAbility(CardRef.Char("p1a"), 0))
    assertEquals(rejected(withActivator(activator(Effect.Draw(1))), Action.Activate(CardRef.Char("p1a"), 3)),
                 GameError.NoSuchAbility(CardRef.Char("p1a"), 3))

  test("a Character played this turn can use it (only attacking has to wait)"):
    val s = run(midGame(p1 = player(hand = List(activator(Effect.Draw(1))))), Action.PlayCharacter("ACT"))
    val id = p1(s).board.head.instanceId
    assert(legalActions(s).contains(Action.Activate(CardRef.Char(id), 0)))

  // --- Integration ---

  test("an effect with a choice asks as usual"):
    val ko = Effect.KO(Target.Choose(CardFilter(Side.Opponents), 1, upTo = true))
    val s = run(midGame(p1 = player(board = List(inPlay("p1a", card = activator(ko)))), p2 = player(board = List(inPlay("p2a")))), act)
    assertEquals(s.pending.map(_.decider), Some(P1))

  test("auto effects it causes resolve after it (8-6-3)"):
    val koDraw = Character("KD", "KD", Set(Color.Red), cost = 1, power = 1000, abilities = List(Ability(Timing.OnKO, Effect.Draw(1))))
    val wipe = activator(Effect.All(List(Effect.KO(Target.AllMatching(CardFilter(Side.Opponents))), Effect.Draw(1))))
    val s0 = midGame(p1 = player(board = List(inPlay("p1a", card = wipe))), p2 = player(board = List(inPlay("p2k", card = koDraw))))
    val order = events(s0, act).collect {
      case CharacterKOd(_, _)  => "K.O."
      case CardsDrawn(P1, _)   => "P1 draws (rest of the effect)"
      case CardsDrawn(P2, _)   => "P2 draws ([On K.O.])"
    }
    assertEquals(order, List("K.O.", "P1 draws (rest of the effect)", "P2 draws ([On K.O.])"))

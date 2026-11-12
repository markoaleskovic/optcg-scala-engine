package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import Duration.{ThisBattle, ThisTurn}

// Continuous power changes with a duration (8-1-4-2). Counters are the only source until
// 4c adds effects, so most states here are built by hand.
class ModifierTest extends EngineSuite:

  def withMods(mods: Modifier*)(p1: Player = player(), p2: Player = player()): GameState =
    midGame(p1 = p1, p2 = p2).copy(modifiers = mods.toList)

  val leaderAttack = Action.Attack(CardRef.Leader, CardRef.Leader)

  test("a counter is a battle-length modifier on the defender's card (7-1-3-1-1)"):
    val s = run(midGame(p1 = player(leaderDon = 1), p2 = player(hand = List(counter2k))),
                leaderAttack, Action.Counter("K2", CardRef.Leader))
    assertEquals(s.modifiers, List(Modifier(P2, CardRef.Leader, Change.Power(2000), Expiry.EndOfBattle)))

  test("battle-length modifiers end with the battle (7-1-5)"):
    val s = run(midGame(p1 = player(leaderDon = 1), p2 = player(hand = List(counter2k))),
                leaderAttack, Action.Counter("K2", CardRef.Leader), Action.NoCounter)
    assertEquals(s.modifiers, Nil)

  test("turn-length modifiers last through battles and end in the End Phase (6-6-1-3)"):
    val s0 = withMods(Modifier(P1, CardRef.Leader, Change.Power(3000), Expiry.EndOfTurn(3)))()
    assertEquals(powerOf(s0, P1, CardRef.Leader), Some(8000))
    val afterBattle = run(s0, leaderAttack, Action.NoCounter, TakeLife)
    assertEquals(afterBattle.modifiers, s0.modifiers)
    assertEquals(run(afterBattle, Action.EndTurn).modifiers, Nil)

  test("the End Phase also ends the non-turn player's turn-length modifiers"):
    val s = run(withMods(Modifier(P2, CardRef.Leader, Change.Power(1000), Expiry.EndOfTurn(3)))(), Action.EndTurn)
    assertEquals(s.modifiers, Nil)

  test("a modifier only changes its owner's card"):
    val s = withMods(Modifier(P1, CardRef.Leader, Change.Power(1000), Expiry.EndOfTurn(3)))()
    assertEquals(powerOf(s, P1, CardRef.Leader), Some(6000))
    assertEquals(powerOf(s, P2, CardRef.Leader), Some(5000))

  test("modifiers add up with each other and with DON!!"):
    val s = withMods(Modifier(P1, CardRef.Leader, Change.Power(1000), Expiry.EndOfTurn(3)), Modifier(P1, CardRef.Leader, Change.Power(2000), Expiry.EndOfBattle))(
      p1 = player(leaderDon = 1))
    assertEquals(powerOf(s, P1, CardRef.Leader), Some(9000))

  test("power can go negative (1-3-6-1)"):
    val s = withMods(Modifier(P2, CardRef.Char("p2a"), Change.Power(-4000), Expiry.EndOfTurn(3)), Modifier(P2, CardRef.Char("p2a"), Change.Power(-2000), Expiry.EndOfTurn(3)))(
      p2 = player(board = List(inPlay("p2a"))))
    assertEquals(powerOf(s, P2, CardRef.Char("p2a")), Some(-3000))

  test("modifiers on a character that left the field are dropped (3-1-6)"):
    val s = run(
      withMods(Modifier(P2, CardRef.Char("p2a"), Change.Power(1000), Expiry.EndOfTurn(3)), Modifier(P2, CardRef.Leader, Change.Power(1000), Expiry.EndOfTurn(3)))(
        p2 = player(board = List(inPlay("p2a", rested = true)))),
      Action.Attack(CardRef.Leader, CardRef.Char("p2a")), Action.NoCounter // 5000 vs 4000: K.O.
    )
    assertEquals(p2(s).board, Nil)
    assertEquals(s.modifiers, List(Modifier(P2, CardRef.Leader, Change.Power(1000), Expiry.EndOfTurn(3))))

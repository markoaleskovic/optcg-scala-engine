package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import Duration.{ThisBattle, ThisTurn}

// PowerMod targets and durations, and activation conditions (8-3-2), through [On Play]
class EffectTest extends EngineSuite:

  def onPlay(effect: Effect, conditions: List[Condition] = Nil): Character =
    Character("EFF", "Effect", Set(Color.Red), cost = 1, power = 2000, abilities = List(Ability(Timing.OnPlay, effect, conditions)))

  def played(effect: Effect, conditions: List[Condition] = Nil, p1: Player = player()): GameState =
    run(midGame(p1 = p1.copy(hand = List(onPlay(effect, conditions)))), Action.PlayCharacter("EFF"))

  def newId(s: GameState): CardRef = CardRef.Char(p1(s).board.last.instanceId)

  // --- PowerMod targets ---

  test("This targets the card with the ability"):
    val s = played(Effect.PowerMod(Target.This, 1000, ThisTurn))
    assertEquals(powerOf(s, P1, newId(s)), Some(3000))

  test("YourLeader targets the controller's leader only"):
    val s = played(Effect.PowerMod(Target.YourLeader, 1000, ThisTurn))
    assertEquals(powerOf(s, P1, CardRef.Leader), Some(6000))
    assertEquals(powerOf(s, P2, CardRef.Leader), Some(5000))

  test("AllYourCharacters targets every character the controller has, including the new one"):
    val s = played(Effect.PowerMod(Target.AllYourCharacters, 1000, ThisTurn), p1 = player(board = List(inPlay("p1a"))))
    assertEquals(powerOf(s, P1, CardRef.Char("p1a")), Some(4000))
    assertEquals(powerOf(s, P1, newId(s)), Some(3000))
    assertEquals(powerOf(s, P1, CardRef.Leader), Some(5000))

  test("a negative PowerMod lowers power, below zero if needed (1-3-6-1)"):
    val s = played(Effect.PowerMod(Target.This, -5000, ThisTurn))
    assertEquals(powerOf(s, P1, newId(s)), Some(-3000))

  // --- Durations ---

  test("a this-turn PowerMod ends in the End Phase"):
    val s = played(Effect.PowerMod(Target.YourLeader, 1000, ThisTurn))
    assertEquals(run(s, Action.EndTurn).modifiers, Nil)

  test("a this-battle PowerMod outside a battle doesn't apply"):
    val s = played(Effect.PowerMod(Target.YourLeader, 1000, ThisBattle))
    assertEquals(s.modifiers, Nil)

  // --- Conditions (8-3-2) ---

  test("[Your Turn] / [Opponent's Turn] are checked against the controller"):
    assertEquals(played(Effect.Draw(1), List(Condition.YourTurn)).players(P1).hand.size, 1)
    assertEquals(played(Effect.Draw(1), List(Condition.OpponentsTurn)).players(P1).hand.size, 0)

  test("[DON!! xX] counts DON!! given to the card with the ability (10-2-9-1)"):
    // a just-played character has no DON!!, so x1 fails; the leader-side check uses leaderDon
    assertEquals(played(Effect.Draw(1), List(Condition.DonAtLeast(1))).players(P1).hand.size, 0)
    assertEquals(played(Effect.Draw(1), List(Condition.DonAtLeast(0))).players(P1).hand.size, 1)
    val donLeader = player(leaderDon = 2).copy(leader = leader.copy(abilities = List(
      Ability(Timing.WhenAttacking, Effect.Draw(1), List(Condition.DonAtLeast(2))))))
    val s = run(midGame(p1 = donLeader), Action.Attack(CardRef.Leader, CardRef.Leader))
    assertEquals(p1(s).hand.size, 1)

  test("all conditions must hold (8-3-2-1)"):
    assertEquals(played(Effect.Draw(1), List(Condition.YourTurn, Condition.DonAtLeast(1))).players(P1).hand.size, 0)
    assertEquals(played(Effect.Draw(1), List(Condition.YourTurn, Condition.DonAtLeast(0))).players(P1).hand.size, 1)

  // --- Rule processing inside an effect (9-1-2) ---

  test("after a deck-out, the rest of an All effect doesn't happen"):
    val s = played(Effect.All(List(Effect.Draw(1), Effect.PowerMod(Target.YourLeader, 1000, ThisTurn))), p1 = player(deck = 1))
    assertEquals(s.result, Some(GameResult.Winner(P2)))
    assertEquals(s.modifiers, Nil)

  // Through step this can't be seen (dropStaleModifiers would clean it up at the end), so check
  // resolve directly: a modifier must never be made for a card that isn't in play.
  test("PowerMod skips cards that aren't in play, e.g. This on a card in the trash"):
    val o = resolve(midGame(), P2, CardRef.Char("gone"), Effect.PowerMod(Target.This, 1000, ThisTurn))
    assertEquals(o.state.modifiers, Nil)

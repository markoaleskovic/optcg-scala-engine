package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}

// Ending the game other than by damage or deck-out: conceding (1-2-3, 1-2-4) and effects that win or
// lose (1-2-5)
class GameEndTest extends EngineSuite:

  test("the acting player may concede: they lose at once (1-2-3)"):
    val s0 = midGame()
    assertEquals(legalActions(s0).last, Action.Concede(P1))
    assertEquals(events(s0, Action.Concede(P1)), List(GameEvent.Conceded(P1)))
    val s = run(s0, Action.Concede(P1))
    assertEquals((s.result, legalActions(s)), (Some(GameResult.Winner(P2)), Nil))

  test("the other player may concede too, when it isn't their move"):
    val s = run(midGame(), Action.Concede(P2))
    assertEquals(s.result, Some(GameResult.Winner(P1)))
    assertEquals(legalActionsFor(midGame(), P2), List(Action.Concede(P2)))

  test("conceding works in the middle of anything: setup, a battle, an open question"):
    val setup = run(freshGame(), Action.Concede(P1))
    assertEquals(setup.result, Some(GameResult.Winner(P2)))
    val battle = run(midGame(p2 = player(hand = List(counter2k))), Action.Attack(CardRef.Leader, CardRef.Leader), Action.Concede(P2))
    assertEquals((battle.result, battle.battle, battle.modifiers), (Some(GameResult.Winner(P1)), None, Nil))
    val asking = run(midGame(p1 = player(leaderDon = 1)), Action.Attack(CardRef.Leader, CardRef.Leader), Action.NoCounter)
    assert(asking.pending.isDefined) // P2's life card question
    val gone = run(asking, Action.Concede(P1)) // even the player who isn't being asked
    assertEquals((gone.result, gone.pending, gone.queue), (Some(GameResult.Winner(P2)), None, Nil))

  test("nothing happens after the game is over, conceding included"):
    val over = run(midGame(), Action.Concede(P1))
    assertEquals(rejected(over, Action.Concede(P2)), GameError.GameOver)
    assertEquals(legalActionsFor(over, P2), Nil)

  test("an effect can win or lose the game, at once (1-2-5)"):
    def played(effect: Effect) =
      val card = Character("EFF", "Effect", Set(Color.Red), cost = 1, power = 2000, abilities = List(Ability(Timing.OnPlay, effect)))
      run(midGame(p1 = player(hand = List(card))), Action.PlayCharacter("EFF"))
    assertEquals(played(Effect.WinGame).result, Some(GameResult.Winner(P1)))
    assertEquals(played(Effect.LoseGame).result, Some(GameResult.Winner(P2)))
    // the rest of the effect doesn't happen once the game is over (9-1-2)
    val s = played(Effect.All(List(Effect.WinGame, Effect.Draw(2))))
    assertEquals(p1(s).hand, Nil)

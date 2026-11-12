package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import Duration.ThisTurn
import GameEvent.{CardsDrawn, EndPhase, MainPhaseStarted, TurnStarted}

// The End Phase (6-6): [End of Your Turn] (10-2-7-1), then [End of Your Opponent's Turn]
// (10-2-8-1), then "this turn" effects end, then the turn passes
class EndOfTurnTest extends EngineSuite:

  def ender(timing: Timing, effect: Effect = Effect.Draw(1), conditions: List[Condition] = Nil, id: String = "END"): Character =
    Character(id, id, Set(Color.Red), cost = 2, power = 3000, abilities = List(Ability(timing, effect, conditions)))

  def endTurn(s: GameState): Outcome =
    stepWithEvents(s, Action.EndTurn).fold(e => fail(e.toString), identity)

  test("[End of Your Turn] fires for the turn player before the turn passes"):
    val o = endTurn(midGame(p1 = player(board = List(inPlay("p1e", card = ender(Timing.EndOfYourTurn))))))
    assertEquals(p1(o.state).hand.size, 1)
    assertEquals(o.state.turn, P2)
    // the End Phase and its effect, then P2's turn starts and P2 draws (DON!! is already at 10)
    assertEquals(o.events, List(EndPhase(P1), CardsDrawn(P1, 1), TurnStarted(P2, 4), CardsDrawn(P2, 1), MainPhaseStarted(P2)))

  test("[End of Your Opponent's Turn] fires for the other player"):
    val o = endTurn(midGame(p2 = player(board = List(inPlay("p2e", card = ender(Timing.EndOfOpponentsTurn))))))
    assertEquals(o.events, List(EndPhase(P1), CardsDrawn(P2, 1), TurnStarted(P2, 4), CardsDrawn(P2, 1), MainPhaseStarted(P2)))

  test("[End of Your Turn] effects come before [End of Your Opponent's Turn] (6-6-1-1-2)"):
    // both trigger on the same EndPhase event; P1's [End of Your Turn] must resolve first
    val s = midGame(p1 = player(board = List(inPlay("p1e", card = ender(Timing.EndOfYourTurn)))),
                    p2 = player(board = List(inPlay("p2e", card = ender(Timing.EndOfOpponentsTurn)))))
    assertEquals(endTurn(s).events, List(EndPhase(P1), CardsDrawn(P1, 1), CardsDrawn(P2, 1), TurnStarted(P2, 4), CardsDrawn(P2, 1),
                                               MainPhaseStarted(P2)))

  test("each fires only in the matching End Phase, once (6-6-1-1-1)"):
    val mine = midGame(p1 = player(board = List(inPlay("p1e", card = ender(Timing.EndOfYourTurn)))))
    val afterBoth = run(mine, Action.EndTurn, Action.EndTurn) // P1's End Phase, then P2's
    assertEquals(p1(afterBoth).hand.size, 2) // 1 from the effect, 1 from P1's next draw phase
    val theirs = midGame(p1 = player(board = List(inPlay("p1e", card = ender(Timing.EndOfOpponentsTurn)))))
    assertEquals(p1(run(theirs, Action.EndTurn)).hand.size, 0) // P1's own End Phase: no

  test("\"this turn\" effects end after the End Phase's auto effects (6-6-1-3)"):
    val boost = ender(Timing.EndOfYourTurn, Effect.PowerMod(Target.YourLeader, 1000, ThisTurn))
    val o = endTurn(midGame(p1 = player(board = List(inPlay("p1e", card = boost)))))
    assertEquals(o.state.modifiers, Nil)

  test("conditions are checked in the End Phase, with DON!! still given (6-2-3 returns it later)"):
    val needsDon = ender(Timing.EndOfYourTurn, conditions = List(Condition.DonAtLeast(1)))
    assertEquals(p1(run(midGame(p1 = player(board = List(inPlay("p1e", card = needsDon, don = 1)))), Action.EndTurn)).hand.size, 1)
    assertEquals(p1(run(midGame(p1 = player(board = List(inPlay("p1e", card = needsDon, don = 0)))), Action.EndTurn)).hand.size, 0)

  test("a deck-out in the End Phase ends the game before the turn passes"):
    val s = run(midGame(p1 = player(board = List(inPlay("p1e", card = ender(Timing.EndOfYourTurn))), deck = 1)), Action.EndTurn)
    assertEquals(s.result, Some(GameResult.Winner(P2)))
    assertEquals(s.turn, P1)
    assertEquals(s.turnCount, 3)

  test("after EndTurn the next player is in their Main Phase, as before"):
    val s = run(midGame(), Action.EndTurn)
    assertEquals((s.turn, s.phase, s.turnCount), (P2, Phase.Main, 4))

  // No End Phase effect reads power yet, so through step both orders look the same. Check the
  // two halves directly: "this turn" effects still apply while the End Phase's auto effects
  // resolve, and only end in finishTurn (6-6-1-3 comes after 6-6-1-1).
  test("\"this turn\" effects still apply during the End Phase's auto effects"):
    val s = midGame().copy(modifiers = List(Modifier(P1, CardRef.Leader, Change.Power(1000), Expiry.EndOfTurn(3))))
    val endPhase = enterPhase(Phase.End, s).state
    assertEquals(endPhase.phase, Phase.End)
    assertEquals(powerOf(endPhase, P1, CardRef.Leader), Some(6000))
    assertEquals(finishTurn(endPhase).state.modifiers, Nil)

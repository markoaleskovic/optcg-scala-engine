package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}

class TurnTest extends EngineSuite:

  test("ending the turn passes it to the opponent"):
    val s = run(midGame(), Action.EndTurn)
    assertEquals(s.turn, P2)
    assertEquals(s.turnCount, 4)
    assertEquals(s.phase, Phase.Main)

  test("refresh un-rests the new active player's cards and returns their DON!!"):
    val tired = player(
      board = List(inPlay("p2a", rested = true, playedThisTurn = true, don = 2)),
      don = 6, activeDon = 0, leaderRested = true, leaderDon = 1
    )
    val s = run(midGame(p2 = tired), Action.EndTurn)
    val c = char(p2(s), "p2a")
    assert(!c.rested)
    assert(!c.playedThisTurn)
    assertEquals(c.attachedDon, 0)
    assert(!p2(s).leader.rested)
    assertEquals(p2(s).leader.attachedDon, 0)
    assertEquals(p2(s).don, 8)
    assertEquals(p2(s).activeDon, 8)

  test("refresh leaves the player who just ended their turn alone"):
    val tired = player(board = List(inPlay("p1a", rested = true, don = 1)), leaderRested = true, leaderDon = 1)
    val s = run(midGame(p1 = tired), Action.EndTurn)
    assert(char(p1(s), "p1a").rested)
    assertEquals(char(p1(s), "p1a").attachedDon, 1)
    assert(p1(s).leader.rested)

  test("DON!! is capped at the leader's maximum"):
    val s = run(midGame(p2 = player(don = 9, activeDon = 0)), Action.EndTurn)
    assertEquals(p2(s).don, 10)

  test("drawing your last card loses the game immediately"):
    val s = run(midGame(p2 = player(deck = 1)), Action.EndTurn)
    assertEquals(p2(s).deck, Nil)
    assertEquals(s.result, Some(GameResult.Winner(P1)))
    assertEquals(legalActions(s), Nil)
    assertEquals(rejected(s, Action.EndTurn), GameError.GameOver)

  test("a player with cards left after drawing keeps playing"):
    assertEquals(run(midGame(p2 = player(deck = 2)), Action.EndTurn).result, None)

  test("a deck at 0 loses at the next rule check, even during its owner's turn"):
    val s = run(midGame(p1 = player(deck = 0)), Action.AttachDon(CardRef.Leader))
    assertEquals(s.result, Some(GameResult.Winner(P2)))

  test("both decks empty at once is a draw"):
    val s = midGame(p1 = player(deck = 0), p2 = player(deck = 0))
    assertEquals(checkDefeat(s).result, Some(GameResult.Draw))

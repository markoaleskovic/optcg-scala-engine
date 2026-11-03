package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}

class SetupTest extends EngineSuite:

  test("each player starts with 5 cards in hand and life equal to the leader's life"):
    val s = newGame()
    for id <- PlayerId.values do
      val p = s.players(id)
      assertEquals(p.hand.size, 5)
      assertEquals(p.life.size, leader.life)
      assertEquals(p.deck.size, 50 - 5 - leader.life)
      assertEquals(p.board, Nil)

  test("a new game is immediately playable by the first player"):
    val s = newGame()
    assertEquals(s.turn, P1)
    assertEquals(s.turnCount, 1)
    assertEquals(s.phase, Phase.Main)
    assertEquals(actingPlayer(s), P1)
    assert(legalActions(s).contains(Action.EndTurn))

  test("the first player gets 1 DON!! on turn 1 and does not draw"):
    val s = newGame()
    assertEquals(p1(s).hand.size, 5)
    assertEquals(p1(s).don, 1)
    assertEquals(p1(s).activeDon, 1)
    assertEquals(p2(s).don, 0)

  test("the second player draws and gets 2 DON!! on their first turn"):
    val s = run(newGame(), Action.EndTurn)
    assertEquals(s.turn, P2)
    assertEquals(s.turnCount, 2)
    assertEquals(p2(s).hand.size, 6)
    assertEquals(p2(s).don, 2)
    assertEquals(p2(s).activeDon, 2)

  test("the same seed always deals the same game"):
    assertEquals(Setup.newGame(mixedDeck, mixedDeck, 7L), Setup.newGame(mixedDeck, mixedDeck, 7L))

  test("different seeds shuffle differently"):
    assertNotEquals(
      Setup.newGame(mixedDeck, mixedDeck, 1L).players(P1).deck,
      Setup.newGame(mixedDeck, mixedDeck, 2L).players(P1).deck
    )

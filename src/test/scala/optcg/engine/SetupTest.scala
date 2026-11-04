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

  // --- Pregame: turn order, mulligans, life ---

  test("a new game waits for the flip winner to choose, before anyone draws"):
    val s = freshGame()
    assertEquals(legalActions(s), List(Action.GoFirst, Action.GoSecond))
    assertEquals(s.turnCount, 0)
    for id <- PlayerId.values do
      assertEquals(s.players(id).hand, Nil)
      assertEquals(s.players(id).life, Nil)
      assertEquals(s.players(id).deck.size, 50)

  test("either player can win the flip, depending on the seed"):
    assertEquals((1L to 20L).map(seed => actingPlayer(freshGame(seed))).toSet, Set(P1, P2))

  test("the chooser can go second"):
    val f = freshGame()
    val s = run(f, Action.GoSecond, Action.KeepHand, Action.KeepHand)
    assertEquals(s.turn, opponent(actingPlayer(f)))
    assertEquals(s.turnCount, 1)
    assertEquals(s.phase, Phase.Main)

  test("both players draw 5 once the order is chosen"):
    val s = run(freshGame(), Action.GoFirst)
    for id <- PlayerId.values do
      assertEquals(s.players(id).hand.size, 5)
      assertEquals(s.players(id).deck.size, 45)

  test("the first player decides on a mulligan first, then the second, once each"):
    val f = freshGame()
    val first = actingPlayer(f)
    val s = run(f, Action.GoFirst)
    assertEquals(actingPlayer(s), first)
    val afterFirst = run(s, Action.Mulligan)
    assertEquals(actingPlayer(afterFirst), opponent(first))
    assertEquals(run(afterFirst, Action.Mulligan).pregame, None)

  test("a mulligan reshuffles the hand into the deck and draws a new 5"):
    val s = run(freshGame(), Action.GoFirst)
    val who = actingPlayer(s)
    val after = run(s, Action.Mulligan)
    assertEquals(after.players(who).hand.size, 5)
    assertEquals(after.players(who).deck.size, 45)
    assertNotEquals(after.seed, s.seed)
    assertNotEquals(after.players(who).deck, s.players(who).deck)
    assertEquals(after.players(opponent(who)), s.players(opponent(who)))

  test("life is placed after mulligans, with the deck's top card at the bottom"):
    val beforeLife = run(freshGame(), Action.GoFirst, Action.KeepHand)
    val top5 = PlayerId.values.map(id => id -> beforeLife.players(id).deck.take(5)).toMap
    val s = run(beforeLife, Action.KeepHand)
    for id <- PlayerId.values do assertEquals(s.players(id).life, top5(id).reverse)

  test("setup and game actions are rejected at the wrong time"):
    assertEquals(rejected(freshGame(), Action.EndTurn), GameError.SetupPending)
    assertEquals(rejected(freshGame(), Action.KeepHand), GameError.SetupPending)
    assertEquals(rejected(run(freshGame(), Action.GoFirst), Action.GoSecond), GameError.SetupPending)
    assertEquals(rejected(newGame(), Action.Mulligan), GameError.NotInSetup)

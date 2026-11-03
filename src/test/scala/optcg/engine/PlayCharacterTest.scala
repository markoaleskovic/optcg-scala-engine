package optcg.engine

import optcg.model.*

class PlayCharacterTest extends EngineSuite:

  test("playing a character pays its cost and puts it on the board"):
    val s = run(midGame(p1 = player(hand = List(vanilla), activeDon = 5)), Action.PlayCharacter("VAN"))
    assertEquals(p1(s).hand, Nil)
    assertEquals(p1(s).activeDon, 3)
    assertEquals(p1(s).don, 10)
    val played = p1(s).board.head
    assertEquals(played.card, vanilla)
    assert(played.playedThisTurn)
    assert(!played.rested)

  test("two copies of the same card get different instance ids"):
    val s = run(midGame(p1 = player(hand = List(vanilla, vanilla))), Action.PlayCharacter("VAN"), Action.PlayCharacter("VAN"))
    val ids = p1(s).board.map(_.instanceId)
    assertEquals(ids.size, 2)
    assertEquals(ids.distinct.size, 2)

  test("a card that is not in hand cannot be played"):
    assertEquals(rejected(midGame(), Action.PlayCharacter("VAN")), GameError.CardNotInHand("VAN"))

  test("a character costing more than the active DON!! cannot be played"):
    val s = midGame(p1 = player(hand = List(big), activeDon = 4))
    assertEquals(rejected(s, Action.PlayCharacter("BIG")), GameError.NotEnoughDon(5, 4))
    assert(!legalActions(s).contains(Action.PlayCharacter("BIG")))

  // Vanilla simplification: the real rules let you trash one to play a sixth
  test("a sixth character cannot be played"):
    val full = player(hand = List(counter1k), board = List.tabulate(5)(i => inPlay(s"p1$i")))
    assertEquals(rejected(midGame(p1 = full), Action.PlayCharacter("K1")), GameError.BoardFull)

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

  val fullBoard = List.tabulate(5)(i => inPlay(s"p1$i"))

  test("a sixth character needs one of the five to be trashed"):
    val full = player(hand = List(counter1k), board = fullBoard)
    assertEquals(rejected(midGame(p1 = full), Action.PlayCharacter("K1")), GameError.BoardFull)

  test("with 5 characters you can trash one to play a new one"):
    val s = run(midGame(p1 = player(hand = List(counter1k), board = fullBoard)),
                Action.PlayCharacter("K1", Some("p12")))
    assertEquals(p1(s).board.size, 5)
    assert(!p1(s).board.exists(_.instanceId == "p12"))
    assertEquals(p1(s).board.last.card, counter1k)
    assertEquals(p1(s).trash, List(vanilla))
    assertEquals(p1(s).hand, Nil)
    assertEquals(p1(s).activeDon, 9)

  test("DON!! on the trashed character is not returned as active"):
    val board = fullBoard.updated(2, inPlay("p12", don = 2))
    val s = run(midGame(p1 = player(hand = List(counter1k), board = board, don = 10, activeDon = 8)),
                Action.PlayCharacter("K1", Some("p12")))
    assertEquals(p1(s).don, 10)
    assertEquals(p1(s).activeDon, 7)

  test("you can't trash to make room when the board isn't full"):
    val s = midGame(p1 = player(hand = List(counter1k), board = fullBoard.take(4)))
    assertEquals(rejected(s, Action.PlayCharacter("K1", Some("p10"))), GameError.BoardNotFull)

  test("the trashed character must be on your board"):
    val s = midGame(p1 = player(hand = List(counter1k), board = fullBoard))
    assertEquals(rejected(s, Action.PlayCharacter("K1", Some("nope"))), GameError.IllegalTarget(CardRef.Char("nope")))

  test("a full board offers one play per character you could trash"):
    val s = midGame(p1 = player(hand = List(counter1k, vanilla), board = fullBoard))
    val plays = legalActions(s).collect { case a: Action.PlayCharacter => a }
    assertEquals(plays.size, 2 * 5)
    assert(plays.forall(_.replacing.isDefined))

  test("placeCharacter can put a character on either player's board"):
    val s = placeCharacter(midGame(), PlayerId.P2, big, None).state
    assertEquals(p2(s).board.map(_.card), List(big))
    assertEquals(p1(s).board, Nil)

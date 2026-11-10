package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}

class DonTest extends EngineSuite:

  test("attaching DON!! to the leader moves one from active to attached"):
    val s = run(midGame(p1 = player(don = 4, activeDon = 4)), Action.AttachDon(CardRef.Leader))
    assertEquals(p1(s).activeDon, 3)
    assertEquals(p1(s).leader.attachedDon, 1)
    assertEquals(p1(s).don, 4)

  test("DON!! can be attached to a rested character"):
    val s = run(midGame(p1 = player(board = List(inPlay("p1a", rested = true)))), Action.AttachDon(CardRef.Char("p1a")))
    assertEquals(char(p1(s), "p1a").attachedDon, 1)

  test("each attached DON!! gives +1000 power, but only during its owner's turn"):
    val s = midGame(p1 = player(board = List(inPlay("p1a", don = 2)), leaderDon = 1))
    assertEquals(powerOf(s, P1, CardRef.Leader), Some(6000))
    assertEquals(powerOf(s, P1, CardRef.Char("p1a")), Some(5000))
    val theirTurn = s.copy(turn = P2)
    assertEquals(powerOf(theirTurn, P1, CardRef.Leader), Some(5000))
    assertEquals(powerOf(theirTurn, P1, CardRef.Char("p1a")), Some(3000))

  test("DON!! cannot be attached with no active DON!!"):
    val s = midGame(p1 = player(activeDon = 0))
    assertEquals(rejected(s, Action.AttachDon(CardRef.Leader)), GameError.NotEnoughDon(1, 0))
    assert(!legalActions(s).exists(_.isInstanceOf[Action.AttachDon]))

  test("DON!! cannot be attached to the opponent's character"):
    val s = midGame(p2 = player(board = List(inPlay("p2a"))))
    assertEquals(rejected(s, Action.AttachDon(CardRef.Char("p2a"))), GameError.IllegalTarget(CardRef.Char("p2a")))

  test("DON!! on a KO'd character returns to its owner's cost area"):
    val defender = player(board = List(inPlay("p2a", rested = true, don = 2)), don = 5, activeDon = 3)
    val attacker = player(board = List(inPlay("p1a", card = big)))
    val s = run(
      midGame(p1 = attacker, p2 = defender),
      Action.Attack(CardRef.Char("p1a"), CardRef.Char("p2a")),
      Action.NoCounter,
      Action.EndTurn
    )
    assertEquals(p2(s).board, Nil)
    assertEquals(p2(s).don, 7)
    assertEquals(p2(s).activeDon, 7)

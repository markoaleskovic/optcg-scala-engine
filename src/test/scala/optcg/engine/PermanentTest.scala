package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import Duration.ThisTurn
import Condition.{DonAtLeast, OpponentsTurn, YourTurn}

// Permanent power effects (8-1-3-3): calculated in powerOf while their card is in play and
// their conditions hold (8-1-3-3-2). Nothing is stored, so there is nothing to expire.
class PermanentTest extends EngineSuite:

  def withPerm(target: Target, amount: Int, conditions: Condition*): Character =
    Character("PRM", "Permanent", Set(Color.Red), cost = 2, power = 3000,
              permanents = List(Permanent(PermanentEffect.Power(target, amount), conditions.toList)))

  def power(s: GameState, owner: PlayerId, ref: CardRef): Int =
    powerOf(s, owner, ref).getOrElse(fail(s"$ref is not in play"))

  val p1a = CardRef.Char("p1a")

  test("[Your Turn] This Character gains +1000, only during its owner's turn"):
    val board = List(inPlay("p1a", card = withPerm(Target.This, 1000, YourTurn)))
    assertEquals(power(midGame(p1 = player(board = board)), P1, p1a), 4000)
    assertEquals(power(midGame(p1 = player(board = board), turn = P2), P1, p1a), 3000)

  test("[DON!! x1] counts DON!! given to the card, and stacks with the DON!! bonus"):
    val card = withPerm(Target.This, 1000, DonAtLeast(1))
    assertEquals(power(midGame(p1 = player(board = List(inPlay("p1a", card = card, don = 1)))), P1, p1a), 5000)
    assertEquals(power(midGame(p1 = player(board = List(inPlay("p1a", card = card)))), P1, p1a), 3000)

  test("[DON!! x1] [Opponent's Turn] works on the opponent's turn, where DON!! gives no bonus"):
    val card = withPerm(Target.This, 2000, DonAtLeast(1), OpponentsTurn)
    val s = midGame(p2 = player(board = List(inPlay("p2a", card = card, don = 1))))
    assertEquals(power(s, P2, CardRef.Char("p2a")), 5000)

  test("all conditions must hold (8-3-2-1)"):
    val card = withPerm(Target.This, 1000, YourTurn, DonAtLeast(1))
    assertEquals(power(midGame(p1 = player(board = List(inPlay("p1a", card = card)))), P1, p1a), 3000)

  test("YourLeader: the bonus is on the leader while the character is in play"):
    val s0 = midGame(p1 = player(leaderDon = 0, board = List(inPlay("p1a", card = withPerm(Target.YourLeader, 1000)))),
                     p2 = player(board = List(inPlay("p2a", card = big))))
    assertEquals(power(s0, P1, CardRef.Leader), 6000)
    assertEquals(power(s0, P2, CardRef.Leader), 5000)

  test("the bonus goes away when its card leaves the field"):
    val granter = inPlay("p2g", card = withPerm(Target.YourLeader, 1000), rested = true)
    val s0 = midGame(p1 = player(leaderDon = 1), p2 = player(board = List(granter)))
    assertEquals(power(s0, P2, CardRef.Leader), 6000)
    val s = run(s0, Action.Attack(CardRef.Leader, CardRef.Char("p2g")), Action.NoCounter) // 6000 vs 3000: K.O.
    assertEquals(p2(s).board, Nil)
    assertEquals(power(s, P2, CardRef.Leader), 5000)

  test("AllYourCharacters: every character of the owner, including the source, not the leader"):
    val s = midGame(p1 = player(board = List(inPlay("p1a", card = withPerm(Target.AllYourCharacters, 1000)), inPlay("p1b"))),
                    p2 = player(board = List(inPlay("p2a"))))
    assertEquals(power(s, P1, p1a), 4000)
    assertEquals(power(s, P1, CardRef.Char("p1b")), 4000)
    assertEquals(power(s, P1, CardRef.Leader), 5000)
    assertEquals(power(s, P2, CardRef.Char("p2a")), 3000)

  test("a Leader's permanent effect works too"):
    val boosted = player().withLeader(leader.copy(permanents = List(Permanent(PermanentEffect.Power(Target.This, 1000), List(YourTurn)))))
    assertEquals(power(midGame(p1 = boosted), P1, CardRef.Leader), 6000)

  test("several permanent effects and modifiers all add up"):
    val s = midGame(p1 = player(board = List(inPlay("p1a", card = withPerm(Target.AllYourCharacters, 1000)),
                                             inPlay("p1b", card = withPerm(Target.AllYourCharacters, 1000)))))
      .copy(modifiers = List(Modifier(P1, p1a, Change.Power(500), Expiry.EndOfTurn(3))))
    assertEquals(power(s, P1, p1a), 5500)

  test("a negative permanent effect can push power below zero (1-3-6-1)"):
    val s = midGame(p1 = player(board = List(inPlay("p1a", card = withPerm(Target.This, -4000)))))
    assertEquals(power(s, P1, p1a), -1000)

  test("cards in hand or trash don't apply their permanent effects"):
    val card = withPerm(Target.YourLeader, 1000)
    val s = midGame(p1 = player(hand = List(card)).copy(trash = List(card)))
    assertEquals(power(s, P1, CardRef.Leader), 5000)

  test("permanent effects decide battles"):
    // P2's 3000 character with [Opponent's Turn] +3000 survives P1's 5000 leader
    val guard = inPlay("p2a", card = withPerm(Target.This, 3000, OpponentsTurn), rested = true)
    val s = run(midGame(p2 = player(board = List(guard))), Action.Attack(CardRef.Leader, CardRef.Char("p2a")), Action.NoCounter)
    assertEquals(p2(s).board.map(_.instanceId.text), List("p2a"))

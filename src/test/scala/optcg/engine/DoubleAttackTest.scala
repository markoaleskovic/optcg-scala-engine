package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}

// [Double Attack] 10-1-2-1: 2 damage to the Leader instead of 1, one point at a time (7-1-4-1-1-3)
class DoubleAttackTest extends EngineSuite:

  val doubler = Character("DBL", "Doubler", Set(Color.Red), cost = 4, power = 6000, keywords = Set(Keyword.DoubleAttack))
  val attack = Action.Attack(CardRef.Char("p1a"), CardRef.Leader)

  def hitWith(p2: Player): GameState =
    takeAllLife(run(midGame(p1 = player(board = List(inPlay("p1a", card = doubler))), p2 = p2), attack, Action.NoCounter))

  test("a Double Attack hit moves the top 2 life cards to hand, top first"):
    val life = List(counter1k, counter2k, vanilla, vanilla, vanilla)
    val s = hitWith(player().withLife(life))
    assertEquals(p2(s).lifeCards, life.drop(2))
    assertEquals(p2(s).hand, List(counter1k, counter2k))

  // 7-1-4-1-1-1 checks for 0 Life once, when damage is determined. The second point
  // repeats only the card move (7-1-4-1-1-3), and there's no card left to move.
  test("against 1 life it takes the last card but doesn't win"):
    val s = hitWith(player(life = 1))
    assertEquals(p2(s).lifeCards, Nil)
    assertEquals(p2(s).hand.size, 1)
    assertEquals(s.result, None)

  test("against 0 life it wins, like any hit"):
    assertEquals(hitWith(player(life = 0)).result, Some(GameResult.Winner(P1)))

  test("it doesn't add anything against a character"):
    val s = run(
      midGame(p1 = player(board = List(inPlay("p1a", card = doubler))),
              p2 = player(board = List(inPlay("p2a", rested = true)))),
      Action.Attack(CardRef.Char("p1a"), CardRef.Char("p2a")), Action.NoCounter
    )
    assertEquals(p2(s).board, Nil)
    assertEquals(p2(s).life.size, 5)

  test("no damage at all if the defender wins"):
    val s = run(
      midGame(p1 = player(board = List(inPlay("p1a", card = doubler))), p2 = player(hand = List(counter2k))),
      attack, Action.Counter("K2", CardRef.Leader), Action.NoCounter
    )
    assertEquals(p2(s).life.size, 5)

  test("a Leader can have Double Attack too"):
    val dblLeader = player().withLeader(leader.copy(keywords = Set(Keyword.DoubleAttack)))
    val s = run(midGame(p1 = dblLeader), Action.Attack(CardRef.Leader, CardRef.Leader), Action.NoCounter, TakeLife, TakeLife)
    assertEquals(p2(s).life.size, 3)

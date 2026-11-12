package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}

// [Banish] 10-1-3-1: the Life card is trashed instead of added to hand, and its [Trigger] doesn't activate
class BanishTest extends EngineSuite:

  def attackerWith(keywords: Keyword*): Player =
    val card = Character("BAN", "Banisher", Set(Color.Red), cost = 4, power = 6000, keywords = keywords.toSet)
    player(board = List(inPlay("p1a", card = card)))

  val attack = Action.Attack(CardRef.Char("p1a"), CardRef.Leader)

  test("a Banish hit trashes the life card instead of adding it to hand"):
    val life = List(counter1k, vanilla, vanilla, vanilla, vanilla)
    val s = run(midGame(p1 = attackerWith(Keyword.Banish), p2 = player().withLife(life)), attack, Action.NoCounter)
    assertEquals(p2(s).lifeCards, life.tail)
    assertEquals(p2(s).hand, Nil)
    assertEquals(p2(s).trash, List(counter1k))

  test("Banish with Double Attack trashes both cards"):
    val s = run(midGame(p1 = attackerWith(Keyword.Banish, Keyword.DoubleAttack)), attack, Action.NoCounter)
    assertEquals(p2(s).life.size, 3)
    assertEquals(p2(s).trash.size, 2)
    assertEquals(p2(s).hand, Nil)

  test("Banish against 0 life still wins"):
    val s = run(midGame(p1 = attackerWith(Keyword.Banish), p2 = player(life = 0)), attack, Action.NoCounter)
    assertEquals(s.result, Some(GameResult.Winner(P1)))

  test("Banish doesn't change attacks on characters"):
    val s = run(
      midGame(p1 = attackerWith(Keyword.Banish), p2 = player(board = List(inPlay("p2a", rested = true)))),
      Action.Attack(CardRef.Char("p1a"), CardRef.Char("p2a")), Action.NoCounter
    )
    assertEquals(p2(s).board, Nil)
    assertEquals(p2(s).trash, List(vanilla)) // the K.O.'d character, nothing from life
    assertEquals(p2(s).life.size, 5)

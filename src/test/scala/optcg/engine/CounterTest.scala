package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}

class CounterTest extends EngineSuite:

  // P1's leader with 1 DON!! (6000) attacks P2's leader (5000)
  def underAttack(hand: List[Card], life: Int = 5): GameState =
    run(
      midGame(p1 = player(leaderDon = 1), p2 = player(hand = hand, life = life)),
      Action.Attack(CardRef.Leader, CardRef.Leader)
    )

  test("a counter trashes the card and adds its value to the battle"):
    val s = run(underAttack(List(counter2k)), Action.Counter("K2"))
    assertEquals(p2(s).hand, Nil)
    assertEquals(p2(s).trash, List(counter2k))
    assertEquals(s.battle.map(_.counterPower), Some(2000))
    assertEquals(actingPlayer(s), P2)

  test("a big enough counter stops the hit"):
    val s = run(underAttack(List(counter2k)), Action.Counter("K2"), Action.NoCounter)
    assertEquals(p2(s).life.size, 5)
    assertEquals(s.battle, None)

  test("a counter that falls short still loses the battle"):
    val s = run(underAttack(List(counter1k)), Action.Counter("K1"), Action.NoCounter)
    assertEquals(p2(s).life.size, 4)

  test("a counter saves a leader with no life left"):
    val s = run(underAttack(List(counter2k), life = 0), Action.Counter("K2"), Action.NoCounter)
    assertEquals(s.result, None)

  test("copies of the same counter can be used one after another"):
    val once = run(underAttack(List(counter1k, counter1k)), Action.Counter("K1"))
    assert(legalActions(once).contains(Action.Counter("K1")))
    val twice = run(once, Action.Counter("K1"), Action.NoCounter)
    assertEquals(p2(twice).trash, List(counter1k, counter1k))
    assertEquals(p2(twice).life.size, 5)

  test("counter power does not carry over into the next battle"):
    val attacker = player(board = List(inPlay("p1a", card = big)))
    val s = run(
      midGame(p1 = attacker, p2 = player(hand = List(counter2k))),
      Action.Attack(CardRef.Leader, CardRef.Leader), Action.Counter("K2"), Action.NoCounter,
      Action.Attack(CardRef.Char("p1a"), CardRef.Leader)
    )
    assertEquals(s.battle, Some(Battle(CardRef.Char("p1a"), CardRef.Leader)))

  test("a card with no counter value cannot be used as a counter"):
    assertEquals(rejected(underAttack(List(vanilla)), Action.Counter("VAN")), GameError.NoCounterValue("VAN"))

  test("a counter must be in the defender's hand"):
    assertEquals(rejected(underAttack(Nil), Action.Counter("K1")), GameError.CardNotInHand("K1"))

  test("counter actions are rejected when no battle is open"):
    val s = midGame(p2 = player(hand = List(counter1k)))
    assertEquals(rejected(s, Action.Counter("K1")), GameError.NoBattle)
    assertEquals(rejected(s, Action.NoCounter), GameError.NoBattle)

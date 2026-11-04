package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}

class CombatTest extends EngineSuite:

  val leaderAttack = Action.Attack(CardRef.Leader, CardRef.Leader)

  // --- Who can attack, and what ---

  test("neither player can attack on their first turn"):
    val first  = midGame(turnCount = 1)
    val second = midGame(turn = P2, turnCount = 2)
    for s <- List(first, second) do
      assertEquals(rejected(s, leaderAttack), GameError.CantAttackYet)
      assertEquals(attacks(s), Nil)

  test("a character cannot attack the turn it is played"):
    val s = run(midGame(p1 = player(hand = List(vanilla))), Action.PlayCharacter("VAN"))
    val id = p1(s).board.head.instanceId
    assertEquals(rejected(s, Action.Attack(CardRef.Char(id), CardRef.Leader)), GameError.IllegalAttacker(CardRef.Char(id)))

  test("a character can attack on its owner's next turn"):
    val s = run(midGame(p1 = player(hand = List(vanilla))), Action.PlayCharacter("VAN"), Action.EndTurn, Action.EndTurn)
    val id = p1(s).board.head.instanceId
    assert(attacks(s).contains(Action.Attack(CardRef.Char(id), CardRef.Leader)))

  test("rested attackers and characters with CantAttack cannot attack"):
    val board = List(
      inPlay("rested", rested = true),
      inPlay("blocked").copy(statuses = Set(Status.CantAttack))
    )
    val s = midGame(p1 = player(board = board, leaderRested = true))
    assertEquals(attacks(s), Nil)
    assertEquals(rejected(s, leaderAttack), GameError.IllegalAttacker(CardRef.Leader))

  test("only the leader and rested characters can be attacked"):
    val s = midGame(p2 = player(board = List(inPlay("active"), inPlay("rested", rested = true))))
    assertEquals(
      attacks(s).map(_.target).toSet,
      Set(CardRef.Leader, CardRef.Char("rested"))
    )
    assertEquals(
      rejected(s, Action.Attack(CardRef.Leader, CardRef.Char("active"))),
      GameError.IllegalTarget(CardRef.Char("active"))
    )

  // --- Declaring the attack ---

  test("attacking rests the attacker and opens a battle for the defender"):
    val s = run(midGame(), leaderAttack)
    assert(p1(s).leaderRested)
    assertEquals(s.battle, Some(Battle(CardRef.Leader, CardRef.Leader)))
    assertEquals(actingPlayer(s), P2)
    assertEquals(p2(s).life.size, 5)

  test("while a battle is open only the defender's counter choices are legal"):
    val s = run(midGame(p2 = player(hand = List(counter1k, vanilla))), leaderAttack)
    assertEquals(legalActions(s), List(Action.Counter("K1", CardRef.Leader), Action.NoCounter))
    assertEquals(rejected(s, Action.EndTurn), GameError.BattlePending)

  // --- Damage step ---

  test("a hit on the leader moves the top life card to hand"):
    val before = midGame(p1 = player(leaderDon = 1))
    val s = run(before, leaderAttack, Action.NoCounter)
    assertEquals(p2(s).life, p2(before).life.tail)
    assertEquals(p2(s).hand, List(p2(before).life.head))
    assertEquals(s.battle, None)
    assertEquals(actingPlayer(s), P1)

  test("ties go to the attacker"):
    val s = run(midGame(), leaderAttack, Action.NoCounter)
    assertEquals(p2(s).life.size, 4)

  test("a weaker attack does nothing"):
    val s = run(midGame(p1 = player(board = List(inPlay("p1a")))), Action.Attack(CardRef.Char("p1a"), CardRef.Leader), Action.NoCounter)
    assertEquals(p2(s).life.size, 5)
    assert(char(p1(s), "p1a").rested)

  test("a character that loses a battle is KO'd into the trash"):
    val s = run(
      midGame(p2 = player(board = List(inPlay("p2a", rested = true)))),
      Action.Attack(CardRef.Leader, CardRef.Char("p2a")),
      Action.NoCounter
    )
    assertEquals(p2(s).board, Nil)
    assertEquals(p2(s).trash, List(vanilla))

  test("a character that wins a battle survives"):
    val s = run(
      midGame(p2 = player(board = List(inPlay("p2a", card = big, rested = true)))),
      Action.Attack(CardRef.Leader, CardRef.Char("p2a")),
      Action.NoCounter
    )
    assertEquals(p2(s).board.map(_.instanceId), List("p2a"))

  test("a hit on a leader with no life left wins the game"):
    val s = run(midGame(p2 = player(life = 0)), leaderAttack, Action.NoCounter)
    assertEquals(s.result, Some(GameResult.Winner(P1)))
    assertEquals(legalActions(s), Nil)
    assertEquals(rejected(s, Action.EndTurn), GameError.GameOver)

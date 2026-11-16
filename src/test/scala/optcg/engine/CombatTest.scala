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

  test("rested attackers and characters that can't attack (1-3-3) cannot attack"):
    val board = List(inPlay("rested", rested = true), inPlay("blocked"))
    val s = midGame(p1 = player(board = board, leaderRested = true))
      .copy(modifiers = List(Modifier(P1, CardRef.Char("blocked"), Change.Cant(Restriction.Attack), Expiry.EndOfTurn(3))))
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
    assert(p1(s).leader.rested)
    assertEquals(s.battle, Some(Battle(CardRef.Leader, CardRef.Leader)))
    assertEquals(actingPlayer(s), P2)
    assertEquals(p2(s).life.size, 5)

  test("while a battle is open only the defender's counter choices are legal"):
    val s = run(midGame(p2 = player(hand = List(counter1k, vanilla))), leaderAttack)
    assertEquals(choices(s), List(Action.Counter("K1", CardRef.Leader), Action.NoCounter))
    assertEquals(rejected(s, Action.EndTurn), GameError.BattlePending)

  // --- Damage step ---

  test("a hit on the leader moves the top life card to hand"):
    val before = midGame(p1 = player(leaderDon = 1))
    val s = run(before, leaderAttack, Action.NoCounter, TakeLife)
    assertEquals(p2(s).lifeCards, p2(before).lifeCards.tail)
    assertEquals(p2(s).hand, List(p2(before).lifeCards.head))
    assertEquals(s.battle, None)
    assertEquals(actingPlayer(s), P1)

  test("ties go to the attacker"):
    val s = run(midGame(), leaderAttack, Action.NoCounter, TakeLife)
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
    assertEquals(p2(s).board.map(_.instanceId.text), List("p2a"))

  test("a hit on a leader with no life left wins the game"):
    val s = run(midGame(p2 = player(life = 0)), leaderAttack, Action.NoCounter)
    assertEquals(s.result, Some(GameResult.Winner(P1)))
    assertEquals(choices(s), Nil)
    assertEquals(rejected(s, Action.EndTurn), GameError.GameOver)

  // --- Missing cards (C6, 7-1-3-1-3) ---

  test("powerOf has no answer for a card that isn't in play"):
    val s = midGame(p1 = player(board = List(inPlay("p1a"))))
    assertEquals(powerOf(s, P1, CardRef.Char("gone")), None)
    assertEquals(powerOf(s, P2, CardRef.Char("p1a")), None) // exists, but belongs to the other player
    assertEquals(powerOf(s, P1, CardRef.Char("p1a")), Some(3000))

  // Phase 4 effects can remove a card mid-battle. Until then, these states are built by hand.
  def battleWith(battle: Battle, p1: Player = player(), p2: Player = player()): GameState =
    midGame(p1 = p1, p2 = p2).copy(battle = Some(battle))

  test("if the target left the field, the battle ends with no damage"):
    val s = run(battleWith(Battle(CardRef.Leader, CardRef.Char("gone"))), Action.NoCounter)
    assertEquals(s.battle, None)
    assertEquals(p2(s), player())
    assertEquals(s.result, None)

  test("if the attacker left the field, the battle ends with no damage"):
    val s = run(battleWith(Battle(CardRef.Char("gone"), CardRef.Leader), p2 = player(life = 0)), Action.NoCounter)
    assertEquals(s.battle, None)
    assertEquals(p2(s).life.size, 0)
    assertEquals(s.result, None) // a hit at 0 life would have won the game

  test("a missing attacker doesn't fight as a 0-power card"):
    // Real cards can have 0 power. A made-up 0 for the missing attacker would tie
    // with this target, and ties go to the attacker, so the target would be K.O.'d.
    val zero = Character("ZERO", "Zero Power", Set(Color.Red), cost = 1, power = 0)
    val s = run(battleWith(Battle(CardRef.Char("gone"), CardRef.Char("p2a")),
                           p2 = player(board = List(inPlay("p2a", card = zero, rested = true)))), Action.NoCounter)
    assertEquals(p2(s).board.map(_.instanceId.text), List("p2a"))
    assertEquals(p2(s).trash, Nil)

  test("winning the game in a battle closes the battle"):
    // 7000 (leader + 2 DON!!) vs 5000 + a 1000 counter, against 0 life: the hit wins the game,
    // and the counter's battle-length modifier goes with the battle
    val won = run(midGame(p1 = player(leaderDon = 2), p2 = player(life = 0, hand = List(counter1k))),
                  leaderAttack, Action.Counter("K1", CardRef.Leader), Action.NoCounter)
    assertEquals(won.result, Some(GameResult.Winner(P1)))
    assertEquals(won.battle, None)
    assertEquals(won.modifiers, Nil)

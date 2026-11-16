package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}

// [Blocker] 10-1-4-1, [Unblockable] 10-1-7-1 and the Block Step 7-1-2
class BlockerTest extends EngineSuite:

  def blockerCard(power: Int): Character =
    Character(s"B$power", s"Blocker $power", Set(Color.Red), cost = 2, power = power, keywords = Set(Keyword.Blocker))
  val blocker    = blockerCard(3000)
  val bigBlocker = blockerCard(8000)

  // P1's leader with 1 DON!! (6000) attacks P2's leader (5000)
  val leaderAttack = Action.Attack(CardRef.Leader, CardRef.Leader)
  def underAttack(p2: Player, p1: Player = player(leaderDon = 1), action: Action = leaderAttack): GameState =
    run(midGame(p1 = p1, p2 = p2), action)

  def withBlocker(card: Character = blocker, hand: List[Card] = Nil): Player =
    player(hand = hand, board = List(inPlay("p2b", card = card)))

  def battleOf(s: GameState): Battle = s.battle.getOrElse(fail("no battle is open"))

  // --- Entering the Block Step ---

  test("an attack pauses in the Block Step when the defender has a usable Blocker"):
    val s = underAttack(withBlocker())
    assertEquals(battleOf(s).step, BattleStep.Block)
    assertEquals(actingPlayer(s), P2)
    assertEquals(choices(s), List(Action.Block("p2b"), Action.NoBlock))

  test("without a usable Blocker the attack goes straight to the Counter Step"):
    val cases = List(
      "empty board"  -> Nil,
      "no [Blocker]" -> List(inPlay("p2a")),
      "rested"       -> List(inPlay("p2b", card = blocker, rested = true))
    )
    for (name, board) <- cases do
      assertEquals(battleOf(underAttack(player(board = board))).step, BattleStep.Counter, name)
    // a [Blocker] that can't block (1-3-3)
    val cantBlock = midGame(p1 = player(leaderDon = 1), p2 = withBlocker())
      .copy(modifiers = List(Modifier(P2, CardRef.Char("p2b"), Change.Cant(Restriction.Block), Expiry.EndOfTurn(3))))
    assertEquals(battleOf(run(cantBlock, leaderAttack)).step, BattleStep.Counter, "can't block")

  test("a Blocker blocks only for one of your other cards"):
    // the attacked Blocker is rested anyway; the other, active Blocker is offered
    val p2 = player(board = List(inPlay("p2b", card = blocker, rested = true), inPlay("p2c", card = blocker)))
    val s = underAttack(p2, action = Action.Attack(CardRef.Leader, CardRef.Char("p2b")))
    assertEquals(choices(s), List(Action.Block("p2c"), Action.NoBlock))

  test("an Unblockable attacker skips the Block Step"):
    val unblockable = Character("UNB", "Unblockable", Set(Color.Red), cost = 3, power = 6000, keywords = Set(Keyword.Unblockable))
    val s = underAttack(withBlocker(), p1 = player(board = List(inPlay("p1a", card = unblockable))),
                        action = Action.Attack(CardRef.Char("p1a"), CardRef.Leader))
    assertEquals(battleOf(s).step, BattleStep.Counter)
    assertEquals(rejected(s, Action.Block("p2b")), GameError.WrongBattleStep(BattleStep.Counter))

  // --- Blocking ---

  test("blocking rests the Blocker and makes it the new target"):
    val s = run(underAttack(withBlocker()), Action.Block("p2b"))
    assert(char(p2(s), "p2b").rested)
    assertEquals(battleOf(s).target, CardRef.Char("p2b"))
    assertEquals(battleOf(s).step, BattleStep.Counter)
    assertEquals(actingPlayer(s), P2)

  test("a Blocker that loses is K.O.'d and the leader takes no damage"):
    val s = run(underAttack(withBlocker()), Action.Block("p2b"), Action.NoCounter)
    assertEquals(p2(s).board, Nil)
    assertEquals(p2(s).trash, List(blocker))
    assertEquals(p2(s).life.size, 5)

  test("a Blocker that wins survives"):
    val s = run(underAttack(withBlocker(bigBlocker)), Action.Block("p2b"), Action.NoCounter)
    assertEquals(p2(s).board.map(_.instanceId.text), List("p2b"))
    assertEquals(p2(s).life.size, 5)

  test("counters can boost the Blocker once it has blocked"):
    // 5000 + 2000 beats the attacker's 6000; without the counter the Blocker would be K.O.'d
    val s = run(underAttack(withBlocker(blockerCard(5000), hand = List(counter2k))),
                Action.Block("p2b"), Action.Counter("K2", CardRef.Char("p2b")), Action.NoCounter)
    assertEquals(p2(s).board.map(_.instanceId.text), List("p2b"))

  test("Double Attack and Banish do nothing extra against a Blocker"):
    val both = Character("DB", "Double Banish", Set(Color.Red), cost = 4, power = 6000,
                         keywords = Set(Keyword.DoubleAttack, Keyword.Banish))
    val s = run(underAttack(withBlocker(), p1 = player(board = List(inPlay("p1a", card = both))),
                            action = Action.Attack(CardRef.Char("p1a"), CardRef.Leader)),
                Action.Block("p2b"), Action.NoCounter)
    assertEquals(p2(s).life.size, 5)
    assertEquals(p2(s).trash, List(blocker))

  test("not blocking moves on to the Counter Step with the same target"):
    val s = run(underAttack(withBlocker()), Action.NoBlock)
    assertEquals(battleOf(s), Battle(CardRef.Leader, CardRef.Leader, step = BattleStep.Counter))
    assert(!char(p2(s), "p2b").rested)

  // --- Rejections ---

  test("only one block per battle (7-1-2-1)"):
    val p2 = player(board = List(inPlay("p2b", card = blocker), inPlay("p2c", card = blocker)))
    val s = run(underAttack(p2), Action.Block("p2b"))
    assertEquals(rejected(s, Action.Block("p2c")), GameError.WrongBattleStep(BattleStep.Counter))

  test("counters wait until the Block Step is over"):
    val s = underAttack(withBlocker(hand = List(counter1k)))
    assertEquals(rejected(s, Action.Counter("K1", CardRef.Leader)), GameError.WrongBattleStep(BattleStep.Block))
    assertEquals(rejected(s, Action.NoCounter), GameError.WrongBattleStep(BattleStep.Block))

  test("only a usable Blocker of the defender can block"):
    val p2 = player(board = List(inPlay("p2b", card = blocker), inPlay("p2a")))
    val s = underAttack(p2, p1 = player(leaderDon = 1, board = List(inPlay("p1x", card = blocker))))
    for id <- List("p2a", "p1x", "ghost") do
      assertEquals(rejected(s, Action.Block(id)), GameError.IllegalBlocker(CardRef.Char(id)))

  test("block actions are rejected when no battle is open"):
    val s = midGame(p2 = withBlocker())
    assertEquals(rejected(s, Action.Block("p2b")), GameError.NoBattle)
    assertEquals(rejected(s, Action.NoBlock), GameError.NoBattle)

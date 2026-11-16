package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import Duration.{ThisBattle, ThisTurn}
import GameEvent.{AttackDeclared, Blocked}

// [When Attacking] (10-2-5-1), [On Your Opponent's Attack] (10-2-16-1) and [On Block] (10-2-15-1)
class AttackTriggerTest extends EngineSuite:

  def ability(timing: Timing, amount: Int, target: Target = Target.This, until: Duration = ThisBattle,
              conditions: List[Condition] = Nil): Ability =
    Ability(timing, Effect.PowerMod(target, amount, until), conditions)

  def charWith(id: String, power: Int, abilities: Ability*): Character =
    Character(id, id, Set(Color.Red), cost = 2, power = power, abilities = abilities.toList)

  def attackFrom(p1: Player, p2: Player = player(), attacker: CardRef = CardRef.Char("p1a")): GameState =
    run(midGame(p1 = p1, p2 = p2), Action.Attack(attacker, CardRef.Leader))

  // --- [When Attacking] ---

  test("[When Attacking] +1000 for this battle turns a losing attack into a hit"):
    val weak = charWith("WEAK", 4000, ability(Timing.WhenAttacking, 1000)) // 4000 + 1000 ties 5000
    val s = run(attackFrom(player(board = List(inPlay("p1a", card = weak)))), Action.NoCounter, TakeLife)
    assertEquals(p2(s).life.size, 4)
    assertEquals(s.modifiers, Nil) // the battle-length modifier ended with the battle

  test("without the ability the same attack fails"):
    val s = run(attackFrom(player(board = List(inPlay("p1a", card = charWith("WEAK", 4000))))), Action.NoCounter)
    assertEquals(p2(s).life.size, 5)

  test("[When Attacking] resolves in the Attack Step, before the Block Step (7-1-1-3)"):
    val attacker = charWith("ATK", 5000, ability(Timing.WhenAttacking, 1000))
    val blocker = Character("BLK", "Blocker", Set(Color.Red), cost = 2, power = 3000, keywords = Set(Keyword.Blocker))
    val s = attackFrom(player(board = List(inPlay("p1a", card = attacker))), player(board = List(inPlay("p2b", card = blocker))))
    assertEquals(s.battle.map(_.step), Some(BattleStep.Block))
    assertEquals(powerOf(s, P1, CardRef.Char("p1a")), Some(6000))

  test("a Leader's [When Attacking] works too"):
    val boosted = player().withLeader(leader.copy(abilities = List(ability(Timing.WhenAttacking, 2000))))
    val s = attackFrom(boosted, attacker = CardRef.Leader)
    assertEquals(powerOf(s, P1, CardRef.Leader), Some(7000))

  test("only the attacking card's [When Attacking] fires"):
    val a = charWith("A", 5000, ability(Timing.WhenAttacking, 1000))
    val b = charWith("B", 5000, ability(Timing.WhenAttacking, 1000))
    val s = attackFrom(player(board = List(inPlay("p1a", card = a), inPlay("p1b", card = b))))
    assertEquals(s.modifiers, List(Modifier(P1, CardRef.Char("p1a"), Change.Power(1000), Expiry.EndOfBattle)))

  test("an attack returns AttackDeclared"):
    val s0 = midGame(p1 = player(board = List(inPlay("p1a"))))
    val o = stepWithEvents(s0, Action.Attack(CardRef.Char("p1a"), CardRef.Leader)).fold(e => fail(e.toString), identity)
    assertEquals(o.events, List(AttackDeclared(P1, CardRef.Char("p1a"), CardRef.Leader)))

  // --- [On Your Opponent's Attack] ---

  test("[On Your Opponent's Attack] fires for the defender, after the attacker's [When Attacking] (10-2-16-1)"):
    val attacker = charWith("ATK", 5000, ability(Timing.WhenAttacking, 1000))
    val guard = charWith("GRD", 3000, ability(Timing.OnOpponentsAttack, 2000, Target.YourLeader))
    val s = attackFrom(player(board = List(inPlay("p1a", card = attacker))), player(board = List(inPlay("p2g", card = guard))))
    assertEquals(s.modifiers, List(Modifier(P1, CardRef.Char("p1a"), Change.Power(1000), Expiry.EndOfBattle),
                                   Modifier(P2, CardRef.Leader, Change.Power(2000), Expiry.EndOfBattle)))
    assertEquals(powerOf(s, P2, CardRef.Leader), Some(7000))

  test("[On Your Opponent's Attack] doesn't fire on your own attacks"):
    val selfish = charWith("SLF", 5000, ability(Timing.OnOpponentsAttack, 1000))
    val s = attackFrom(player(board = List(inPlay("p1a", card = selfish))))
    assertEquals(s.modifiers, Nil)

  // --- [On Block] ---

  test("[On Block] fires when that card blocks, and can save it"):
    val blocker = Character("BLK", "Blocker", Set(Color.Red), cost = 2, power = 4000, keywords = Set(Keyword.Blocker),
                            abilities = List(ability(Timing.OnBlock, 2000)))
    val p1 = player(board = List(inPlay("p1a", card = charWith("ATK", 5000))))
    val s0 = attackFrom(p1, player(board = List(inPlay("p2b", card = blocker))))
    val o = stepWithEvents(s0, Action.Block("p2b")).fold(e => fail(e.toString), identity)
    assertEquals(o.events, List(Blocked(P2, "p2b")))
    val s = run(o.state, Action.NoCounter) // 5000 vs 4000 + 2000
    assertEquals(p2(s).board.map(_.instanceId.text), List("p2b"))

  test("[On Block] doesn't fire when the card isn't used to block"):
    val blocker = Character("BLK", "Blocker", Set(Color.Red), cost = 2, power = 4000, keywords = Set(Keyword.Blocker),
                            abilities = List(ability(Timing.OnBlock, 2000)))
    val s = run(attackFrom(player(board = List(inPlay("p1a", card = charWith("ATK", 5000)))),
                           player(board = List(inPlay("p2b", card = blocker)))), Action.NoBlock)
    assertEquals(s.modifiers, Nil)

  // --- End of the Attack Step (7-1-1-4) ---
  // Effects can't remove cards yet, so the state is built by hand

  test("if the attacker or target left the field in the Attack Step, the battle ends"):
    for battle <- List(Battle(CardRef.Char("gone"), CardRef.Leader, step = BattleStep.Attack),
                       Battle(CardRef.Leader, CardRef.Char("gone"), step = BattleStep.Attack)) do
      val s = midGame().copy(battle = Some(battle), modifiers = List(Modifier(P1, CardRef.Leader, Change.Power(1000), Expiry.EndOfBattle)))
      val ended = endAttackStep(s, battle)
      assertEquals(ended.battle.map(_.step), Some(BattleStep.EndOfBattle), battle.toString) // no Block or Counter Step
      val closed = runUntilDecision(Outcome(ended)) // then the End of the Battle (7-1-5)
      assertEquals((closed.state.battle, closed.state.modifiers), (None, Nil), battle.toString)
      assertEquals(closed.events, List(GameEvent.BattleEnded(P1, battle.attacker, battle.target)), battle.toString)

  // --- End of the Block Step (7-1-2-3, R8) ---

  val koAttacker = Ability(Timing.OnBlock, Effect.KO(Target.Choose(CardFilter(Side.Opponents, Set(Kind.Character)), 1, upTo = false)))
  val bounceSelf = Ability(Timing.OnBlock, Effect.ReturnToHand(Target.This))
  def blockerWith(a: Ability) =
    Character("BLK", "Blocker", Set(Color.Red), cost = 2, power = 4000, keywords = Set(Keyword.Blocker), abilities = List(a))
  def blockWith(a: Ability): GameState =
    val s0 = attackFrom(player(board = List(inPlay("p1a", card = charWith("ATK", 5000)))),
                        player(hand = List(counter2k), board = List(inPlay("p2b", card = blockerWith(a)))))
    run(s0, Action.Block("p2b"))

  test("[On Block] K.O.s the attacker: no Counter Step, the battle ends at once (7-1-2-3)"):
    val s = blockWith(koAttacker)
    assertEquals((s.battle, p1(s).board, p2(s).board.map(_.instanceId.text)), (None, Nil, List("p2b")))
    assert(!choices(s).contains(Action.NoCounter))
    assertEquals(actingPlayer(s), P1) // back to P1's Main Phase
    assertEquals(p2(s).hand, List(counter2k)) // nothing was countered

  test("[On Block] returns the blocker itself: the target left, the battle ends without damage"):
    val s = blockWith(bounceSelf)
    assertEquals((s.battle, p2(s).board, p2(s).life.size), (None, Nil, 5))
    assertEquals(p2(s).hand.map(_.id), List(counter2k.id, "BLK"))

  test("a block whose [On Block] leaves both cards in place goes on to the Counter Step"):
    val s = blockWith(ability(Timing.OnBlock, 1000))
    assertEquals(s.battle.map(_.step), Some(BattleStep.Counter))
    assert(choices(s).contains(Action.NoCounter))

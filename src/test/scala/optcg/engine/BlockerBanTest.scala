package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}

// "Your opponent can't activate [Blocker]" (PlayerCant.ActivateBlocker; 10-1-4, 1-3-3)
class BlockerBanTest extends EngineSuite:

  val fiveThousandOrMore = List(Predicate.Not(Predicate.PowerAtMost(4999)))

  def banning(where: List[Predicate]): Character =
    Character("BAN", "Banner", Set(Color.Red), cost = 3, power = 6000, abilities = List(
      Ability(Timing.WhenAttacking, Effect.ForbidPlayer(Side.Opponents, PlayerCant.ActivateBlocker(where), Duration.ThisBattle))))

  def blockerCard(power: Int): Character =
    Character(s"B$power", s"Blocker $power", Set(Color.Red), cost = 2, power = power, keywords = Set(Keyword.Blocker))

  // P2's Blockers are "b0", "b1", ... in the order given
  def blockers(powers: Int*): List[CardInPlay] =
    powers.toList.zipWithIndex.map((p, i) => inPlay(s"b$i", card = blockerCard(p)))

  val attack = Action.Attack(CardRef.Char("p1a"), CardRef.Leader)

  // P1's banning Character attacks P2's Leader
  def attacked(where: List[Predicate], board: List[CardInPlay]): GameState =
    run(midGame(p1 = player(board = List(inPlay("p1a", card = banning(where)))), p2 = player(board = board)), attack)

  test("only the Characters that match can't block"):
    val s = attacked(fiveThousandOrMore, blockers(5000, 4000))
    assertEquals(choices(s), List(Action.Block("b1"), Action.NoBlock))
    assert(step(s, Action.Block("b0")).isLeft)

  test("with no Blocker left to use, the battle goes straight to the Counter Step"):
    assertEquals(attacked(fiveThousandOrMore, blockers(5000)).battle.map(_.step), Some(BattleStep.Counter))

  test("without a condition, no [Blocker] can be activated"):
    assertEquals(attacked(Nil, blockers(1000, 4000, 5000)).battle.map(_.step), Some(BattleStep.Counter))

  test("power is read in the Block Step: a Blocker raised by [On Your Opponent's Attack] can't block"):
    val raised = blockerCard(4000).copy(abilities = List(
      Ability(Timing.OnOpponentsAttack, Effect.PowerMod(Target.This, 1000, Duration.ThisBattle))))
    val s = attacked(fiveThousandOrMore, List(inPlay("b0", card = raised)))
    assertEquals(powerOf(s, P2, CardRef.Char("b0")), Some(5000))
    assertEquals(s.battle.map(_.step), Some(BattleStep.Counter))

  test("it only forbids the opponent, and only during that battle"):
    val s = attacked(Nil, blockers(4000))
    assertEquals(s.restrictions, List(PlayerRestriction(P2, PlayerCant.ActivateBlocker(Nil), Expiry.EndOfBattle)))
    val after = takeAllLife(run(s, Action.NoCounter))
    assertEquals((after.battle, after.restrictions), (None, Nil))
    // the next attack can be blocked again
    assertEquals(choices(run(after, Action.Attack(CardRef.Leader, CardRef.Leader))), List(Action.Block("b0"), Action.NoBlock))

  test("a ban on blocking doesn't stop cards being played, nor the other way round"):
    val bans = List(PlayerRestriction(P1, PlayerCant.ActivateBlocker(Nil), Expiry.EndOfTurn(3)),
                    PlayerRestriction(P2, PlayerCant.PlayCards(Nil), Expiry.EndOfTurn(3)))
    val s = midGame(p1 = player(hand = List(vanilla)), p2 = player(board = blockers(4000))).copy(restrictions = bans)
    assert(choices(s).contains(Action.PlayCharacter("VAN")))
    assertEquals(choices(run(s, Action.Attack(CardRef.Leader, CardRef.Leader))), List(Action.Block("b0"), Action.NoBlock))

  test("its text"):
    def text(whose: Side, where: List[Predicate]) =
      optcg.driver.showEffect(Effect.ForbidPlayer(whose, PlayerCant.ActivateBlocker(where), Duration.ThisBattle), "This Character")
    assertEquals(text(Side.Opponents, Nil), "Your opponent can't activate [Blocker] during this battle.")
    assertEquals(text(Side.Opponents, fiveThousandOrMore),
                 "Your opponent can't activate [Blocker] on Characters with 5000 power or more during this battle.")
    assertEquals(text(Side.Either, Nil), "No player can activate [Blocker] during this battle.")

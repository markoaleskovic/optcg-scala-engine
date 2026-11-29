package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import Duration.ThisTurn
import Predicate.*
import Condition.{CountAtLeast, LeaderMatches}

// Conditions on the Leader and on card counts (8-3-2, 8-3-3), and "if" clauses inside effects (4-10)
class ConditionTest extends EngineSuite:

  val luffy = leader.copy(name = "Monkey.D.Luffy", types = List(CardType.StrawHatCrew, CardType.Supernovas))
  def withLeader(l: Leader, board: List[CardInPlay] = Nil, hand: List[Card] = Nil): Player =
    player(board = board, hand = hand).withLeader(l)

  def met(s: GameState, c: Condition, controller: PlayerId = P1): Boolean =
    conditionMet(s, controller, CardRef.Leader, None, c, current(s))

  def onPlay(effect: Effect, conditions: List[Condition] = Nil): Character =
    Character("EFF", "Effect", Set(Color.Red), cost = 1, power = 2000, abilities = List(Ability(Timing.OnPlay, effect, conditions)))

  def navyChar(id: String) = inPlay(id, card = Character("NV", "Navy", Set(Color.Blue), cost = 2, power = 3000, types = List(CardType.Navy)))

  // --- LeaderMatches ---

  test("\"if your Leader is [X]\" and \"if your Leader has the {X} type\""):
    val s = midGame(p1 = withLeader(luffy))
    assert(met(s, LeaderMatches(List(Named("Monkey.D.Luffy")))))
    assert(met(s, LeaderMatches(List(HasType(CardType.StrawHatCrew)))))
    assert(met(s, LeaderMatches(List(TypeContains("Straw Hat")))))
    assert(!met(s, LeaderMatches(List(HasType(CardType.Navy)))))
    assert(!met(s, LeaderMatches(List(Named("Luffy"))))) // exact name (2-1-2)

  test("it's always the controller's own Leader"):
    val s = midGame(p1 = withLeader(luffy))
    assert(!met(s, LeaderMatches(List(Named("Monkey.D.Luffy"))), controller = P2))

  test("all predicates must hold"):
    val s = midGame(p1 = withLeader(luffy))
    assert(met(s, LeaderMatches(List(Named("Monkey.D.Luffy"), HasType(CardType.Supernovas)))))
    assert(!met(s, LeaderMatches(List(Named("Monkey.D.Luffy"), HasType(CardType.Navy)))))

  test("an ability with a Leader condition only activates when it holds"):
    val card = onPlay(Effect.Draw(1), List(LeaderMatches(List(HasType(CardType.StrawHatCrew)))))
    assertEquals(p1(run(midGame(p1 = withLeader(luffy, hand = List(card))), Action.PlayCharacter("EFF"))).hand.size, 1)
    assertEquals(p1(run(midGame(p1 = withLeader(leader, hand = List(card))), Action.PlayCharacter("EFF"))).hand.size, 0)

  // --- CountAtLeast ---

  test("\"if you have 2 or more {Navy} type Characters\""):
    val twoNavy = CountAtLeast(CardFilter(Side.Yours, Set(Kind.Character), List(HasType(CardType.Navy))), 2)
    assert(!met(midGame(p1 = player(board = List(navyChar("a")))), twoNavy))
    assert(met(midGame(p1 = player(board = List(navyChar("a"), navyChar("b")))), twoNavy))
    assert(!met(midGame(p2 = player(board = List(navyChar("a"), navyChar("b")))), twoNavy)) // the opponent's don't count

  test("\"if your opponent has 3 or more Characters\""):
    val threeOpp = CountAtLeast(CardFilter(Side.Opponents), 3)
    assert(met(midGame(p2 = player(board = List.tabulate(3)(i => inPlay(s"p2$i")))), threeOpp))
    assert(!met(midGame(p2 = player(board = List.tabulate(2)(i => inPlay(s"p2$i")))), threeOpp))

  // --- Effect.If (4-10) ---

  test("\"Draw 1. Then, if your Leader has {X}, ...\": the draw happens either way, the rest only if it holds"):
    val effect = Effect.All(List(Effect.Draw(1),
      Effect.If(List(LeaderMatches(List(HasType(CardType.StrawHatCrew)))), Effect.PowerMod(Target.YourLeader, 1000, ThisTurn))))
    val yes = run(midGame(p1 = withLeader(luffy, hand = List(onPlay(effect)))), Action.PlayCharacter("EFF"))
    assertEquals((p1(yes).hand.size, powerOf(yes, P1, CardRef.Leader)), (1, Some(6000)))
    val no = run(midGame(p1 = withLeader(leader, hand = List(onPlay(effect)))), Action.PlayCharacter("EFF"))
    assertEquals((p1(no).hand.size, powerOf(no, P1, CardRef.Leader)), (1, Some(5000)))

  test("a failed \"if\" doesn't stop what comes after it (4-10-2)"):
    val effect = Effect.All(List(Effect.If(List(LeaderMatches(List(Named("Nobody")))), Effect.Draw(5)), Effect.Draw(1)))
    assertEquals(p1(run(midGame(p1 = player(hand = List(onPlay(effect)))), Action.PlayCharacter("EFF"))).hand.size, 1)

  test("an \"if\" is checked when the effect reaches it, after what came before"):
    // the first part plays out before the check: K.O. your only {Navy} Character, then "if you have a {Navy} Character, draw 1"
    val navyFilter = CardFilter(Side.Yours, Set(Kind.Character), List(HasType(CardType.Navy)))
    val effect = Effect.All(List(Effect.KO(Target.AllMatching(navyFilter)), Effect.If(List(CountAtLeast(navyFilter, 1)), Effect.Draw(1))))
    val s = run(midGame(p1 = player(hand = List(onPlay(effect)), board = List(navyChar("p1n")))), Action.PlayCharacter("EFF"))
    assertEquals(p1(s).hand, Nil)

  // --- Permanent effects ---

  test("a permanent effect with a Leader condition"):
    val perm = Permanent(PermanentEffect.Power(Target.This, 1000), List(Condition.YourTurn, LeaderMatches(List(HasType(CardType.StrawHatCrew)))))
    val card = Character("PRM", "Perm", Set(Color.Red), cost = 1, power = 3000, permanents = List(perm))
    assertEquals(powerOf(midGame(p1 = withLeader(luffy, board = List(inPlay("p1p", card = card)))), P1, CardRef.Char("p1p")), Some(4000))
    assertEquals(powerOf(midGame(p1 = withLeader(leader, board = List(inPlay("p1p", card = card)))), P1, CardRef.Char("p1p")), Some(3000))

  test("a permanent condition counting by power never reads its own result, so it settles (8-1-3-3-5)"):
    // "If you have 1 or more Characters with 3000 power or less, this gains +1000": it doesn't switch itself off
    val weak = CountAtLeast(CardFilter(Side.Yours, Set(Kind.Character), List(PowerAtMost(3000))), 1)
    val card = Character("PRM", "Perm", Set(Color.Red), cost = 1, power = 3000,
                         permanents = List(Permanent(PermanentEffect.Power(Target.This, 1000), List(weak))))
    assertEquals(powerOf(midGame(p1 = player(board = List(inPlay("p1p", card = card)))), P1, CardRef.Char("p1p")), Some(4000))

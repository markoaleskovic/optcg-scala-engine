package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import Duration.{ThisBattle, ThisTurn}
import Predicate.*

// Chosen targets (8-4-4): one at a time, with 8-4-4-1's minimum and maximum, either side
class TargetTest extends EngineSuite:

  def oppChars(where: Predicate*) = CardFilter(Side.Opponents, Set(Kind.Character), where.toList)
  def choose(f: CardFilter, count: Int = 1, upTo: Boolean = true) = Target.Choose(f, count, upTo)
  def minus2000(t: Target) = Effect.PowerMod(t, -2000, ThisTurn)

  // P1 plays a card with [On Play] `effect`; P2 has `p2Board` characters (3000 power, cost 2)
  def play(effect: Effect, p2Board: Int = 2, p1Board: List[CardInPlay] = Nil): GameState =
    val card = Character("EFF", "Effect", Set(Color.Red), cost = 1, power = 2000, abilities = List(Ability(Timing.OnPlay, effect)))
    run(midGame(p1 = player(hand = List(card), board = p1Board),
                p2 = player(board = List.tabulate(p2Board)(i => inPlay(s"p2$i")))), Action.PlayCharacter("EFF"))

  def target(owner: PlayerId, id: String) = Chosen(owner, CardRef.Char(id))
  def select(owner: PlayerId, id: String) = Action.Select(owner, CardRef.Char(id))

  // --- Asking ---

  test("\"up to 1\" of 2 candidates asks, and allows choosing none (8-4-4-1)"):
    val s = play(minus2000(choose(oppChars())))
    assertEquals(actingPlayer(s), P1)
    assertEquals(choices(s), List(select(P2, "p20"), select(P2, "p21"), Action.DoneSelecting))
    assertEquals(run(s, Action.DoneSelecting).modifiers, Nil)

  test("picking up to the maximum applies the effect at once, to the chosen card only"):
    val s = run(play(minus2000(choose(oppChars()))), select(P2, "p21"))
    assertEquals(s.pending, None)
    assertEquals(s.modifiers, List(Modifier(P2, CardRef.Char("p21"), Change.Power(-2000), Expiry.EndOfTurn(3))))
    assertEquals(powerOf(s, P2, CardRef.Char("p21")), Some(1000))

  test("without \"up to\", the chooser must pick as many as possible before finishing"):
    val s = play(minus2000(choose(oppChars(), upTo = false)))
    assertEquals(choices(s), List(select(P2, "p20"), select(P2, "p21")))
    assertEquals(rejected(s, Action.DoneSelecting), GameError.SelectionIncomplete(1))

  test("choosing several, one at a time, in the order picked"):
    val s0 = play(minus2000(choose(oppChars(), count = 2)), p2Board = 3)
    val s1 = run(s0, select(P2, "p22"))
    assert(s1.pending.isDefined)
    assertEquals(choices(s1), List(select(P2, "p20"), select(P2, "p21"), Action.DoneSelecting))
    val s2 = run(s1, select(P2, "p20"))
    assertEquals(s2.modifiers.map(_.target), List(CardRef.Char("p22"), CardRef.Char("p20")))

  // --- No question ---

  test("no candidates: no question, the effect just does nothing"):
    val s = play(minus2000(choose(oppChars())), p2Board = 0)
    assertEquals((s.pending, s.modifiers), (None, Nil))

  test("a forced choice is made automatically (8-4-4-1, canAutoPick)"):
    // "choose 1" with exactly 1 candidate; "choose 2" with only 1 candidate: take as many as possible
    for count <- List(1, 2) do
      val s = play(minus2000(choose(oppChars(), count = count, upTo = false)), p2Board = 1)
      assertEquals(s.pending, None, s"count $count")
      assertEquals(s.modifiers.map(_.target), List(CardRef.Char("p20")), s"count $count")

  test("\"up to 1\" with a single candidate still asks, since choosing none is allowed"):
    assert(play(minus2000(choose(oppChars())), p2Board = 1).pending.isDefined)

  // --- Rejections ---

  test("only remaining candidates can be selected"):
    val s = play(minus2000(choose(oppChars(), count = 2)))
    assertEquals(rejected(s, select(P2, "ghost")), GameError.IllegalSelection(P2, CardRef.Char("ghost")))
    assertEquals(rejected(s, Action.Select(P1, CardRef.Leader)), GameError.IllegalSelection(P1, CardRef.Leader))
    val once = run(s, select(P2, "p20"))
    assertEquals(rejected(once, select(P2, "p20")), GameError.IllegalSelection(P2, CardRef.Char("p20")))
    assertEquals(rejected(once, Action.Yes), GameError.NoDecision)

  test("selection actions with no question pending are rejected"):
    assertEquals(rejected(midGame(), Action.DoneSelecting), GameError.NoDecision)

  // --- Sides, kinds, AllMatching ---

  test("your own cards can be targets (e.g. buffing, or sacrifice-style effects)"):
    val mine = CardFilter(Side.Yours, Set(Kind.Leader, Kind.Character))
    val s = play(Effect.PowerMod(choose(mine), 1000, ThisTurn), p1Board = List(inPlay("p1a")))
    assertEquals(choices(s).collect { case Action.Select(o, r) => (o, r) }.head, (P1, CardRef.Leader))
    assertEquals(run(s, Action.Select(P1, CardRef.Leader)).modifiers, List(Modifier(P1, CardRef.Leader, Change.Power(1000), Expiry.EndOfTurn(3))))

  test("AllMatching applies to every matching card without asking"):
    val s = play(minus2000(Target.AllMatching(oppChars(CostAtMost(2)))), p2Board = 3)
    assertEquals(s.pending, None)
    assertEquals(s.modifiers.map(_.owner).distinct, List(P2))
    assertEquals(s.modifiers.size, 3)

  // --- Integration ---

  test("the rest of the effect runs after the choice"):
    val s = play(Effect.All(List(minus2000(choose(oppChars())), Effect.Draw(1))))
    assertEquals(p1(s).hand, Nil)
    assertEquals(p1(run(s, select(P2, "p20"))).hand.size, 1)

  test("a this-battle choice outside a battle doesn't even ask"):
    assertEquals(play(Effect.PowerMod(choose(oppChars()), -2000, ThisBattle)).pending, None)

  test("the non-turn player chooses for their own [On Opponent's Attack]"):
    val defender = Character("DEF", "Defender", Set(Color.Red), cost = 2, power = 3000,
      abilities = List(Ability(Timing.OnOpponentsAttack, Effect.PowerMod(choose(CardFilter(Side.Opponents, Set(Kind.Leader, Kind.Character))), -2000, ThisBattle))))
    val s = run(midGame(p1 = player(board = List(inPlay("p1a"))), p2 = player(board = List(inPlay("p2d", card = defender)))),
                Action.Attack(CardRef.Char("p1a"), CardRef.Leader))
    assertEquals(actingPlayer(s), P2)
    val chosen = run(s, select(P1, "p1a"))
    assertEquals(powerOf(chosen, P1, CardRef.Char("p1a")), Some(1000))
    assertEquals(chosen.battle.map(_.step), Some(BattleStep.Counter))

  // --- Permanent effects across sides ---

  test("a permanent effect can target the opponent's cards"):
    val curse = Character("CUR", "Curse", Set(Color.Red), cost = 2, power = 3000,
      permanents = List(Permanent(PermanentEffect.Power(Target.AllMatching(oppChars()), -1000))))
    val s = midGame(p1 = player(board = List(inPlay("p1c", card = curse))), p2 = player(board = List(inPlay("p2a"))))
    assertEquals(powerOf(s, P2, CardRef.Char("p2a")), Some(2000))
    assertEquals(powerOf(s, P1, CardRef.Char("p1c")), Some(3000))

  test("a permanent effect filtering on power never reads its own result, so it settles (8-1-3-3-5)"):
    // "All of your Characters with 3000 power or less gain +1000": the +1000 doesn't remove itself
    val rally = Character("RAL", "Rally", Set(Color.Red), cost = 2, power = 3000,
      permanents = List(Permanent(PermanentEffect.Power(Target.AllMatching(CardFilter(Side.Yours, Set(Kind.Character), List(PowerAtMost(3000)))), 1000))))
    val s = midGame(p1 = player(board = List(inPlay("p1r", card = rally), inPlay("p1a"))))
    assertEquals(powerOf(s, P1, CardRef.Char("p1r")), Some(4000))
    assertEquals(powerOf(s, P1, CardRef.Char("p1a")), Some(4000))

  test("permanent effects read each other's results, the turn player's first, until nothing changes (8-1-3-3-5)"):
    // P2's "your opponent's Characters −1000" brings P1's 4000 Character down to 3000, so P1's
    // "your Characters with 3000 power or less gain +2000" applies to it: 4000 − 1000 + 2000
    val boost = Character("BST", "Boost", Set(Color.Red), cost = 2, power = 1000,
      permanents = List(Permanent(PermanentEffect.Power(Target.AllMatching(CardFilter(Side.Yours, Set(Kind.Character), List(PowerAtMost(3000)))), 2000))))
    val curse = Character("CUR", "Curse", Set(Color.Red), cost = 2, power = 3000,
      permanents = List(Permanent(PermanentEffect.Power(Target.AllMatching(oppChars()), -1000))))
    val strong = Character("STR", "Strong", Set(Color.Red), cost = 4, power = 4000)
    val s = midGame(p1 = player(board = List(inPlay("p1b", card = boost), inPlay("p1s", card = strong))),
                    p2 = player(board = List(inPlay("p2c", card = curse))))
    assertEquals(powerOf(s, P1, CardRef.Char("p1s")), Some(5000))
    assertEquals(powerOf(s, P1, CardRef.Char("p1b")), Some(2000)) // 1000 − 1000 + 2000

  test("a permanent effect can't choose: Target.Choose there means nothing"):
    val bad = Character("BAD", "Bad", Set(Color.Red), cost = 2, power = 3000,
      permanents = List(Permanent(PermanentEffect.Power(choose(oppChars()), -1000))))
    val s = midGame(p1 = player(board = List(inPlay("p1b", card = bad))), p2 = player(board = List(inPlay("p2a"))))
    assertEquals(powerOf(s, P2, CardRef.Char("p2a")), Some(3000))

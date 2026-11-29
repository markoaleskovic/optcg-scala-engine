package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import Predicate.HasKeyword

// "[Blocker] Characters": a filter on the keywords a card has now (Predicate.HasKeyword, Lookup.keywords)
class KeywordFilterTest extends EngineSuite:

  val blocker = Character("BLK", "Blocker", Set(Color.Red), cost = 2, power = 3000, keywords = Set(Keyword.Blocker))
  val theirBlockers = CardFilter(Side.Opponents, Set(Kind.Character), List(HasKeyword(Keyword.Blocker)))

  def found(s: GameState, f: CardFilter = theirBlockers): List[CardRef] = matching(s, P1, CardRef.Leader, f).map(_.ref)
  def p2a = CardRef.Char("p2a")
  def p2b = CardRef.Char("p2b")
  // P2: "p2a" has a printed [Blocker], "p2b" has no keyword
  val s = midGame(p2 = player(board = List(inPlay("p2a", card = blocker), inPlay("p2b"))))

  def changed(ref: CardRef, changes: Change*): GameState =
    s.copy(modifiers = changes.toList.map(Modifier(P2, ref, _, Expiry.EndOfTurn(3))))

  test("printed keywords, and only that keyword"):
    assertEquals(found(s), List(p2a))
    assertEquals(found(s, theirBlockers.copy(where = List(HasKeyword(Keyword.Rush)))), Nil)
    assertEquals(found(s, theirBlockers.copy(where = List(Predicate.Not(HasKeyword(Keyword.Blocker))))), List(p2b))

  test("a keyword gained for a while counts"):
    assertEquals(found(changed(p2b, Change.Gains(Keyword.Blocker))), List(p2a, p2b))

  test("negated effects take printed keywords away (8-2-1-1); one gained afterwards counts (8-2-4)"):
    assertEquals(found(changed(p2a, Change.Negate(Negation.All))), Nil)
    assertEquals(found(changed(p2a, Change.Negate(Negation.All), Change.Gains(Keyword.Blocker))), List(p2a))

  test("a keyword from a permanent effect counts, while the effect's conditions hold"):
    def grants(don: Int) = midGame(p2 = player(board = List(inPlay("p2b", don = don, card = vanilla.copy(permanents = List(
      Permanent(PermanentEffect.Gains(Target.This, Keyword.Blocker), List(Condition.DonAtLeast(1)))))))))
    assertEquals(found(grants(0)), Nil)
    assertEquals(found(grants(1)), List(p2b))

  // A permanent effect of P2's Leader, over their own Characters that have `k`
  def withLeader(perms: Permanent*): GameState =
    val p2 = s.players(P2)
    s.copy(players = s.players.updated(P2, p2.copy(leader = p2.leader.copy(card = leader.copy(permanents = perms.toList)))))
  def ownWith(p: Predicate) = Target.AllMatching(CardFilter(Side.Yours, Set(Kind.Character), List(p)))

  test("a permanent effect can use it, and one can build on another's keyword (8-1-3-3-5)"):
    val one = withLeader(Permanent(PermanentEffect.Power(ownWith(HasKeyword(Keyword.Blocker)), 1000)))
    assertEquals((powerOf(one, P2, p2a), powerOf(one, P2, p2b)), (Some(4000), Some(vanilla.power)))
    // in either order: the first reads what the second gives
    val rush  = Permanent(PermanentEffect.Gains(ownWith(HasKeyword(Keyword.Blocker)), Keyword.Rush))
    val power = Permanent(PermanentEffect.Power(ownWith(HasKeyword(Keyword.Rush)), 1000))
    for perms <- List(List(rush, power), List(power, rush)) do
      val two = withLeader(perms*)
      assert(hasKeyword(two, P2, p2a, Keyword.Rush) && !hasKeyword(two, P2, p2b, Keyword.Rush))
      assertEquals(powerOf(two, P2, p2a), Some(4000))

  test("a permanent effect that takes part in its own filter settles instead of looping"):
    // "your Characters without [Rush] gain [Rush]": an effect never reads its own result
    val self = withLeader(Permanent(PermanentEffect.Gains(ownWith(Predicate.Not(HasKeyword(Keyword.Rush))), Keyword.Rush)))
    assert(hasKeyword(self, P2, p2a, Keyword.Rush) && hasKeyword(self, P2, p2b, Keyword.Rush))
    // [Rush] for those without [Banish], [Banish] for those without [Rush]: each can undo the other
    val pair = withLeader(
      Permanent(PermanentEffect.Gains(ownWith(Predicate.Not(HasKeyword(Keyword.Banish))), Keyword.Rush)),
      Permanent(PermanentEffect.Gains(ownWith(Predicate.Not(HasKeyword(Keyword.Rush))), Keyword.Banish)))
    assertEquals(keywordsOf(pair, P2, p2b), Some(Set(Keyword.Rush)))

  test("outside play: the printed keywords"):
    assert(cardHolds(blocker, HasKeyword(Keyword.Blocker)))
    assert(!cardHolds(vanilla, HasKeyword(Keyword.Blocker)))
    assert(handCardHolds(s, P1, blocker, HasKeyword(Keyword.Blocker)))

  test("an effect can choose among them: K.O. up to 1 [Blocker] with a cost of 3 or less"):
    val bigBlocker = blocker.copy(id = "BIGB", cost = 4)
    val ko = Effect.KO(Target.Choose(CardFilter(Side.Opponents, Set(Kind.Character),
               List(HasKeyword(Keyword.Blocker), Predicate.CostAtMost(3))), 1, upTo = true))
    val card = Character("KOER", "Koer", Set(Color.Red), cost = 1, power = 1000, abilities = List(Ability(Timing.OnPlay, ko)))
    val asked = run(midGame(p1 = player(hand = List(card)),
                            p2 = player(board = List(inPlay("p2a", card = blocker), inPlay("p2b"), inPlay("p2c", card = bigBlocker)))),
                    Action.PlayCharacter("KOER"))
    assertEquals(choices(asked).collect { case Action.Select(_, ref) => ref }, List(p2a))
    val end = run(asked, Action.Select(P2, p2a))
    assertEquals(end.players(P2).board.map(_.instanceId.text), List("p2b", "p2c"))

  test("its text"):
    assertEquals(optcg.driver.showFilter(theirBlockers), "your opponent's [Blocker] Characters")
    assertEquals(optcg.driver.showDeckCards(List(Predicate.Not(HasKeyword(Keyword.Blocker))), plural = true), "cards that aren't [Blocker] cards")
    assertEquals(optcg.driver.showLeaderCheck(List(HasKeyword(Keyword.DoubleAttack))), "your Leader has [Double Attack]")

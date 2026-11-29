package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import GameEvent.*
import Duration.ThisTurn

// Effects on effects: invalid effects (8-2), costs and conditions added or replaced (8-3-1-2, 8-3-1-7,
// 8-3-2-2), and a [Counter] activated by an effect (10-2-4-1-1)
class EffectsOnEffectsTest extends EngineSuite:

  def onPlay(effect: Effect): Character =
    Character("EFF", "Effect", Set(Color.Red), cost = 1, power = 2000, abilities = List(Ability(Timing.OnPlay, effect)))
  val theirChars = Target.AllMatching(CardFilter(Side.Opponents, Set(Kind.Character)))
  val negateTheirs = Effect.Negate(theirChars, Negation.All, ThisTurn)
  def perms(ps: PermanentEffect*): List[Permanent] = ps.toList.map(Permanent(_))
  val p2a = CardRef.Char("p2a")
  val p1a = CardRef.Char("p1a")

  // P2's Character with a printed keyword, an auto ability and a permanent effect
  val busy = Character("BSY", "Busy", Set(Color.Red), cost = 3, power = 4000, keywords = Set(Keyword.Blocker),
    abilities = List(Ability(Timing.OnOpponentsAttack, Effect.Draw(1)), Ability(Timing.OnKO, Effect.Draw(1))),
    permanents = perms(PermanentEffect.Power(Target.YourLeader, 1000)))

  // --- Invalid effects (8-2) ---

  test("\"negate the effects of\": no keywords, no auto effects, no permanent effects (8-2-1-1)"):
    val s0 = midGame(p2 = player(board = List(inPlay("p2a", card = busy))))
    assertEquals((hasKeyword(s0, P2, p2a, Keyword.Blocker), powerOf(s0, P2, CardRef.Leader)), (true, Some(6000)))
    val s = run(midGame(p1 = player(hand = List(onPlay(negateTheirs))), p2 = player(board = List(inPlay("p2a", card = busy)))),
                Action.PlayCharacter("EFF"))
    assertEquals((hasKeyword(s, P2, p2a, Keyword.Blocker), powerOf(s, P2, CardRef.Leader)), (false, Some(5000)))
    val attacked = events(s, Action.Attack(CardRef.Leader, CardRef.Leader))
    assert(!attacked.contains(CardsDrawn(P2, 1))) // its [On Your Opponent's Attack] doesn't activate

  test("a negated Character's [On K.O.] doesn't activate: it was negated on the field"):
    val s0 = run(midGame(p1 = player(hand = List(onPlay(negateTheirs)), leaderDon = 1),
                         p2 = player(board = List(inPlay("p2a", card = busy, rested = true)))), Action.PlayCharacter("EFF"))
    val s = run(s0, Action.Attack(CardRef.Leader, p2a), Action.NoCounter)
    assertEquals((p2(s).board, p2(s).hand), (Nil, Nil))

  test("only one timing: \"[On Play] effects are negated\" leaves the others"):
    val draws = Character("DRW", "Draws", Set(Color.Red), cost = 1, power = 1000,
      abilities = List(Ability(Timing.OnPlay, Effect.Draw(1)), Ability(Timing.ActivateMain, Effect.Draw(1))),
      permanents = perms(PermanentEffect.Power(Target.This, 1000)))
    val p2Leader = leader.copy(permanents = perms(PermanentEffect.Negate(theirChars, Negation.OfTiming(Timing.OnPlay))))
    val s = run(midGame(p1 = player(hand = List(draws)), p2 = player().withLeader(p2Leader)), Action.PlayCharacter("DRW"))
    val ref = CardRef.Char(p1(s).board.head.instanceId)
    assertEquals((p1(s).hand, powerOf(s, P1, ref)), (Nil, Some(2000)))
    assert(choices(s).contains(Action.Activate(ref, 1)))

  test("a negated card's auto effects aren't queued: no order to choose for effects that can't happen"):
    val twice = busy.copy(keywords = Set.empty, abilities = List(Ability(Timing.OnOpponentsAttack, Effect.Draw(1)),
      Ability(Timing.OnOpponentsAttack, Effect.PowerMod(Target.YourLeader, 1000, Duration.ThisBattle))))
    val s0 = midGame(p2 = player(board = List(inPlay("p2a", card = twice))))
    assert(run(s0, Action.Attack(CardRef.Leader, CardRef.Leader)).pending.exists(_.question.isInstanceOf[Question.OrderTriggers])) // which first
    val negated = s0.copy(modifiers = List(Modifier(P2, p2a, Change.Negate(Negation.All), Expiry.EndOfTurn(3))))
    assertEquals(run(negated, Action.Attack(CardRef.Leader, CardRef.Leader)).pending.map(_.question).collect { case q: Question.OrderTriggers => q }, None)

  // P1's Leader (1 DON!!: 6000) K.O.s P2's `busy` in battle; P1's Leader has `perm`
  def koBusy(perm: PermanentEffect, p2Hand: List[Card] = Nil): GameState =
    run(midGame(p1 = player(leaderDon = 1).withLeader(leader.copy(permanents = perms(perm))),
                p2 = player(hand = p2Hand, board = List(inPlay("p2a", card = busy.copy(abilities = List(Ability(Timing.OnKO, Effect.Draw(1)))), rested = true)))),
        Action.Attack(CardRef.Leader, p2a), Action.NoCounter)

  test("[On K.O.] is read as it was on the field: negated, an added cost, an added condition"):
    assertEquals(p2(koBusy(PermanentEffect.Negate(theirChars, Negation.OfTiming(Timing.OnKO)))).hand, Nil)
    val asked = koBusy(PermanentEffect.ExtraCost(theirChars, Timing.OnKO, List(Cost.TrashFromHand(1))), p2Hand = List(vanilla))
    assertEquals((asked.pending.map(_.decider), choices(asked)), (Some(P2), List(Action.Yes, Action.No)))
    assertEquals(p2(koBusy(PermanentEffect.ExtraCondition(theirChars, Timing.OnKO, List(Condition.YourTurn)))).hand, Nil) // P1's turn

  test("a negating permanent effect stops when its card leaves; one that already resolved stays (8-2-3)"):
    // P1's Character gave its Leader +2000 with [On Play]; then P2's permanent effect negates P1's Characters
    val pump = onPlay(Effect.PowerMod(Target.YourLeader, 2000, ThisTurn))
    val negator = Character("NEG", "Negator", Set(Color.Red), cost = 2, power = 1000,
      permanents = perms(PermanentEffect.Negate(theirChars, Negation.All)))
    val s0 = run(midGame(p1 = player(hand = List(pump))), Action.PlayCharacter("EFF"))
    val s = s0.copy(players = s0.players.updated(P2, player(board = List(inPlay("p2n", card = negator, rested = true)))))
    assertEquals(powerOf(s, P1, CardRef.Leader), Some(7000))
    val blk = Character("BLK", "Blocker", Set(Color.Red), cost = 1, power = 1000, keywords = Set(Keyword.Blocker))
    val withBlocker = s.copy(players = s.players.updated(P1, p1(s).copy(board = p1(s).board :+ inPlay("p1b", card = blk))))
    assert(!hasKeyword(withBlocker, P1, CardRef.Char("p1b"), Keyword.Blocker))
    val gone = withBlocker.copy(players = withBlocker.players.updated(P2, player()))
    assert(hasKeyword(gone, P1, CardRef.Char("p1b"), Keyword.Blocker))

  test("a keyword gained after the negation stays, one gained before doesn't (8-2-4)"):
    val s = midGame(p2 = player(board = List(inPlay("p2a"))))
    def mods(changes: Change*) = s.copy(modifiers = changes.toList.map(Modifier(P2, p2a, _, Expiry.EndOfTurn(3))))
    assert(!hasKeyword(mods(Change.Gains(Keyword.Blocker), Change.Negate(Negation.All)), P2, p2a, Keyword.Blocker))
    assert(hasKeyword(mods(Change.Negate(Negation.All), Change.Gains(Keyword.Blocker)), P2, p2a, Keyword.Blocker))

  test("a negated card isn't \"no base effect\" (8-2-2)"):
    val s = midGame(p2 = player(board = List(inPlay("p2a", card = busy))))
      .copy(modifiers = List(Modifier(P2, p2a, Change.Negate(Negation.All), Expiry.EndOfTurn(3))))
    assertEquals(matching(s, P1, CardRef.Leader, CardFilter(Side.Opponents, Set(Kind.Character), List(Predicate.NoBaseEffect))), Nil)

  test("negated before it activates: a queued auto effect doesn't activate"):
    // P1's [When Attacking] negates P2's Characters; P2's [On Your Opponent's Attack] was queued with it
    val atk = Character("ATK", "Attacker", Set(Color.Red), cost = 4, power = 6000,
                        abilities = List(Ability(Timing.WhenAttacking, negateTheirs)))
    val s0 = midGame(p1 = player(board = List(inPlay("p1a", card = atk))), p2 = player(board = List(inPlay("p2a", card = busy))))
    val es = events(s0, Action.Attack(p1a, CardRef.Leader))
    assert(!es.contains(CardsDrawn(P2, 1)))

  test("a negated [Activate: Main] can't be activated"):
    val act = Character("ACT", "Activator", Set(Color.Red), cost = 1, power = 1000,
                        abilities = List(Ability(Timing.ActivateMain, Effect.Draw(1), cost = List(Cost.RestThis))))
    val s0 = midGame(p1 = player(board = List(inPlay("p1a", card = act))))
    assert(choices(s0).contains(Action.Activate(p1a, 0)))
    val s = s0.copy(modifiers = List(Modifier(P1, p1a, Change.Negate(Negation.OfTiming(Timing.ActivateMain)), Expiry.EndOfTurn(3))))
    assert(!choices(s).contains(Action.Activate(p1a, 0)))
    assertEquals(step(s, Action.Activate(p1a, 0)).left.toOption, Some(GameError.AbilityUnusable(p1a, 0)))

  // --- Added costs and conditions (8-3-1-2, 8-3-2-2) ---

  val activator = Character("ACT", "Activator", Set(Color.Red), cost = 1, power = 1000,
                            abilities = List(Ability(Timing.ActivateMain, Effect.Draw(1), cost = List(Cost.RestThis))))
  def withP2Leader(ps: PermanentEffect*): Player = player().withLeader(leader.copy(permanents = perms(ps*)))
  val theirAll = Target.AllMatching(CardFilter(Side.Opponents, Set(Kind.Leader, Kind.Character, Kind.Stage)))

  test("an added cost is paid after the printed one, by the ability's player (8-3-1-2)"):
    val p2 = withP2Leader(PermanentEffect.ExtraCost(theirAll, Timing.ActivateMain, List(Cost.RestDon(1))))
    val broke = midGame(p1 = player(board = List(inPlay("p1a", card = activator)), activeDon = 0), p2 = p2)
    assert(!choices(broke).contains(Action.Activate(p1a, 0)))
    val s = run(midGame(p1 = player(board = List(inPlay("p1a", card = activator)), activeDon = 1), p2 = p2), Action.Activate(p1a, 0))
    assertEquals((p1(s).activeDon, p1(s).board.head.rested, p1(s).hand.size), (0, true, 1))

  test("an added cost turns a free auto effect into \"you may [cost]:\""):
    val p2 = withP2Leader(PermanentEffect.ExtraCost(theirAll, Timing.OnPlay, List(Cost.TrashFromHand(1))))
    val s0 = run(midGame(p1 = player(hand = List(onPlay(Effect.Draw(2)), vanilla)), p2 = p2), Action.PlayCharacter("EFF"))
    assertEquals(choices(s0), List(Action.Yes, Action.No))
    val s = run(s0, Action.Yes, Action.Pick(0))
    assertEquals((p1(s).trash, p1(s).hand.size), (List(vanilla), 2))

  test("an added condition must hold too, read as the ability's (8-3-2-2)"):
    val atk = Character("ATK", "Attacker", Set(Color.Red), cost = 4, power = 6000,
                        abilities = List(Ability(Timing.WhenAttacking, Effect.Draw(1))))
    val p2 = withP2Leader(PermanentEffect.ExtraCondition(theirAll, Timing.WhenAttacking, List(Condition.DonAtLeast(1))))
    def attack(don: Int) = run(midGame(p1 = player(board = List(inPlay("p1a", card = atk, don = don))), p2 = p2), Action.Attack(p1a, CardRef.Leader))
    assertEquals((p1(attack(0)).hand.size, p1(attack(1)).hand.size), (0, 1))

  // --- A cost paid another way (8-3-1-7) ---

  val donInstead = PermanentEffect.CostInstead(Target.AllMatching(CardFilter(Side.Yours, Set(Kind.Character))), Timing.ActivateMain, List(Cost.RestDon(1)))

  test("\"may be paid by ① instead\": the player chooses which way to pay"):
    val s0 = run(midGame(p1 = player(board = List(inPlay("p1a", card = activator)), activeDon = 1)
                           .withLeader(leader.copy(permanents = perms(donInstead)))), Action.Activate(p1a, 0))
    assertEquals(choices(s0), List(Action.ChooseOption(0), Action.ChooseOption(1)))
    val s = run(s0, Action.ChooseOption(1))
    assertEquals((p1(s).activeDon, p1(s).board.head.rested, p1(s).hand.size), (0, false, 1))
    val printed = run(s0, Action.ChooseOption(0))
    assertEquals((p1(printed).activeDon, p1(printed).board.head.rested), (1, true))

  test("only the ways that can be paid are offered; with one, no question"):
    val s = run(midGame(p1 = player(board = List(inPlay("p1a", card = activator, rested = true)), activeDon = 1)
                          .withLeader(leader.copy(permanents = perms(donInstead)))), Action.Activate(p1a, 0))
    assertEquals((s.pending, p1(s).activeDon, p1(s).hand.size), (None, 0, 1))

  test("only a cost can be replaced: an ability without one stays free"):
    val instead = PermanentEffect.CostInstead(Target.AllMatching(CardFilter(Side.Yours, Set(Kind.Character))), Timing.OnPlay, List(Cost.RestDon(1)))
    val s = run(midGame(p1 = player(hand = List(onPlay(Effect.Draw(1))), activeDon = 2).withLeader(leader.copy(permanents = perms(instead)))),
                Action.PlayCharacter("EFF"))
    assertEquals((s.pending, p1(s).hand.size, p1(s).activeDon), (None, 1, 1))

  test("no way the hand can pay: \"Yes\" isn't offered"):
    val ability = Ability(Timing.OnPlay, Effect.Draw(2), cost = List(Cost.TrashFromHand(1, List(Predicate.OfCategory(Category.Event)))))
    val card = Character("EFF", "Effect", Set(Color.Red), cost = 1, power = 2000, abilities = List(ability))
    val instead = PermanentEffect.CostInstead(Target.AllMatching(CardFilter(Side.Yours, Set(Kind.Character))), Timing.OnPlay,
                                              List(Cost.TrashFromHand(1, List(Predicate.OfCategory(Category.Stage)))))
    val s = run(midGame(p1 = player(hand = List(card, vanilla)).withLeader(leader.copy(permanents = perms(instead)))), Action.PlayCharacter("EFF"))
    assertEquals(choices(s), List(Action.No)) // still asked: the other player can't tell (C10)

  test("on an auto effect: \"you may\" first, then which way; a way the hand can't pay isn't offered"):
    val trashOne = Cost.TrashFromHand(1, List(Predicate.OfCategory(Category.Event)))
    val ability = Ability(Timing.OnPlay, Effect.Draw(2), cost = List(Cost.RestDon(1)))
    val card = Character("EFF", "Effect", Set(Color.Red), cost = 1, power = 2000, abilities = List(ability))
    val instead = PermanentEffect.CostInstead(Target.AllMatching(CardFilter(Side.Yours, Set(Kind.Character))), Timing.OnPlay, List(trashOne))
    val s0 = run(midGame(p1 = player(hand = List(card, vanilla), activeDon = 2).withLeader(leader.copy(permanents = perms(instead)))),
                 Action.PlayCharacter("EFF"))
    val s1 = run(s0, Action.Yes)
    assertEquals(choices(s1), List(Action.ChooseOption(0))) // no Event in the hand: only ①
    assertEquals(step(s1, Action.ChooseOption(1)).left.toOption, Some(GameError.CantPayCost))
    assertEquals(p1(run(s1, Action.ChooseOption(0))).hand.size, 3)

  // --- [Counter] activated by an effect (10-2-4-1-1, 10-2-4-1-2) ---

  test("\"Activate this card's [Counter] effect\" as a [Trigger]; [Main] only activates [Main]"):
    def ev(trigger: Effect) = Event("CEV", "Counter Event", Set(Color.Red), cost = 2,
      abilities = List(Ability(Timing.Counter, Effect.Draw(2))), trigger = Some(trigger))
    val atk = Character("ATK", "Attacker", Set(Color.Red), cost = 4, power = 6000)
    def hit(card: Event) = run(midGame(p1 = player(board = List(inPlay("p1a", card = atk))), p2 = player().withLife(List(card))),
                               Action.Attack(p1a, CardRef.Leader), Action.NoCounter, Action.Yes)
    val s = hit(ev(Effect.ActivateThisCounter))
    assertEquals((p2(s).hand.size, p2(s).trash.map(_.id)), (2, List("CEV")))
    assertEquals(p2(hit(ev(Effect.ActivateThisMain))).hand.size, 0) // 10-2-4-1-2

  // --- Text ---

  test("card text"):
    assertEquals(optcg.driver.showEffect(Effect.Negate(Target.Choose(CardFilter(Side.Opponents, Set(Kind.Character)), 1, upTo = true),
                                                       Negation.All, ThisTurn), "This Character"),
                 "Negate the effects of up to 1 of your opponent's Characters during this turn.")
    def perm(e: PermanentEffect) = optcg.driver.showPermanent(Permanent(e), "This Character")
    assertEquals(perm(PermanentEffect.Negate(theirChars, Negation.OfTiming(Timing.OnPlay))),
                 "The [On Play] effects of all of your opponent's Characters are negated.")
    assertEquals(perm(PermanentEffect.ExtraCost(theirChars, Timing.ActivateMain, List(Cost.RestDon(1)))),
                 "The [Activate: Main] effects of all of your opponent's Characters also cost ①.")
    assertEquals(perm(PermanentEffect.ExtraCondition(theirChars, Timing.WhenAttacking, List(Condition.DonAtLeast(1)))),
                 "The [When Attacking] effects of all of your opponent's Characters only activate if [DON!! x1].")
    assertEquals(perm(donInstead), "The [Activate: Main] costs of all of your Characters may be paid by ① instead.")
    assertEquals(optcg.driver.showEffect(Effect.ActivateThisCounter, "This Character"), "Activate this card's [Counter] effect.")

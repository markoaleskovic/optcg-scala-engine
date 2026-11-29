package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import Duration.ThisTurn

// Values changed by effects: cost (2-7-6, 1-3-6-2), "base" power and cost (4-9), « Set Power to 0 »
// (4-12), power per count, counters (2-10-3, 2-10-4) and the Life value (2-9-4)
class ValueTest extends EngineSuite:

  def onPlay(effect: Effect): Character =
    Character("EFF", "Effect", Set(Color.Red), cost = 1, power = 2000, abilities = List(Ability(Timing.OnPlay, effect)))
  def played(effect: Effect, p1: Player = player(), p2: Player = player()): GameState =
    run(midGame(p1 = p1.copy(hand = onPlay(effect) :: p1.hand), p2 = p2), Action.PlayCharacter("EFF"))
  val theirs = Target.AllMatching(CardFilter(Side.Opponents, Set(Kind.Character)))
  val p2a = CardRef.Char("p2a") // vanilla: cost 2, power 3000
  def withMods(s: GameState, changes: Change*): GameState =
    s.copy(modifiers = changes.toList.map(Modifier(P2, p2a, _, Expiry.EndOfTurn(3))))

  // --- Cost (2-7-6, 1-3-6-2) ---

  test("a cost change on a card in play: filters read the new cost"):
    val s = played(Effect.CostMod(theirs, -2, ThisTurn), p2 = player(board = List(inPlay("p2a"))))
    assertEquals(current(s).cost(P2, p2a), Some(0))
    assertEquals(matching(s, P1, CardRef.Leader, CardFilter(Side.Opponents, Set(Kind.Character), List(Predicate.CostAtMost(0)))), List(Chosen(P2, p2a)))

  test("a cost is at least 0, but a negative sum still counts in the calculation (1-3-6-2, 1-3-6-2-1)"):
    val s = midGame(p2 = player(board = List(inPlay("p2a"))))
    assertEquals(current(withMods(s, Change.Cost(-3))).cost(P2, p2a), Some(0))
    assertEquals(current(withMods(s, Change.Cost(-3), Change.Cost(1))).cost(P2, p2a), Some(0)) // 2 − 3 + 1, not 0 + 1
    assertEquals(current(withMods(s, Change.Cost(-3), Change.Cost(2))).cost(P2, p2a), Some(1))

  test("cards in your hand can cost less: paying, the legal actions and hand filters all see it (2-7-6)"):
    val discount = Character("DIS", "Discount", Set(Color.Red), cost = 2, power = 2000,
      permanents = List(Permanent(PermanentEffect.HandCost(List(Predicate.OfCategory(Category.Character)), -2))))
    val s = midGame(p1 = player(hand = List(big), board = List(inPlay("p1d", card = discount)), activeDon = 3)) // big costs 5
    assertEquals(handCostOf(s, P1, big), Some(3))
    assert(choices(s).contains(Action.PlayCharacter("BIG")))
    assertEquals(p1(run(s, Action.PlayCharacter("BIG"))).activeDon, 0)
    assert(handCardHolds(s, P1, big, Predicate.CostAtMost(3)))
    assert(!cardHolds(big, Predicate.CostAtMost(3))) // in the deck or trash: printed
    assertEquals(handCostOf(s, P2, big), Some(5)) // only its controller's hand
    assertEquals(handCostOf(s, P1, vanilla), Some(0)) // 2 − 2, never below 0

  // --- Base power and cost (4-9) ---

  test("\"base power becomes\": the new base, with DON!! and effects on top; with several, the highest (4-9-2-1)"):
    val s = midGame(p2 = player(board = List(inPlay("p2a"))))
    val set = withMods(s, Change.SetBasePower(6000), Change.SetBasePower(7000), Change.Power(1000))
    assertEquals((current(set).basePower(P2, p2a), powerOf(set, P2, p2a)), (Some(7000), Some(8000)))
    assert(holds(vanilla, current(set).facts(Chosen(P2, p2a), isSource = false).get, Predicate.BasePowerAtMost(7000)))
    assert(!holds(vanilla, current(set).facts(Chosen(P2, p2a), isSource = false).get, Predicate.BasePowerAtMost(6000)))

  test("\"base cost\": printed unless set; cost changes apply on top of it (4-9-2-2)"):
    val s = withMods(midGame(p2 = player(board = List(inPlay("p2a")))), Change.SetBaseCost(4), Change.SetBaseCost(3), Change.Cost(-1))
    assertEquals((current(s).baseCost(P2, p2a), current(s).cost(P2, p2a)), (Some(4), Some(3)))

  // --- « Set Power to 0 » (4-12) ---

  test("« Set Power to 0 »: lower it by its power when applied; later changes still count (4-12-1)"):
    val s0 = played(Effect.SetPowerToZero(theirs, ThisTurn), p2 = player(board = List(inPlay("p2a"))))
    assertEquals(powerOf(s0, P2, p2a), Some(0))
    assertEquals(s0.modifiers.map(_.change), List(Change.Power(-3000))) // a fixed amount, not "is 0"
    assertEquals(powerOf(withMods(s0, Change.Power(-3000), Change.Power(1000)), P2, p2a), Some(1000)) // a later +1000 counts
    val weak = withMods(midGame(p2 = player(board = List(inPlay("p2a")))), Change.Power(-4000)) // −1000
    val after = run(weak.copy(players = weak.players.updated(P1, player(hand = List(onPlay(Effect.SetPowerToZero(theirs, ThisTurn)))))),
                    Action.PlayCharacter("EFF"))
    assertEquals(powerOf(after, P2, p2a), Some(-1000)) // already negative: nothing happens (4-12-2)

  // --- Power per count ---

  test("\"+1000 for every 2 cards in your hand\": counted when it applies, then fixed"):
    val s = played(Effect.PowerPerCount(Target.YourLeader, Count.HandCards(Side.Yours), 1000, 2, ThisTurn),
                   p1 = player(hand = List(vanilla, vanilla, vanilla, vanilla, vanilla)))
    assertEquals(powerOf(s, P1, CardRef.Leader), Some(7000)) // 5 cards: +2000
    assertEquals(powerOf(run(s, Action.PlayCharacter("VAN")), P1, CardRef.Leader), Some(7000))

  test("as a permanent effect it follows the count"):
    val counter = Character("CNT", "Counter", Set(Color.Red), cost = 1, power = 1000, permanents = List(
      Permanent(PermanentEffect.PowerPerCount(Target.This, Count.InPlay(CardFilter(Side.Yours, Set(Kind.Character))), 1000, 1))))
    val s = midGame(p1 = player(hand = List(vanilla), board = List(inPlay("p1c", card = counter))))
    assertEquals(powerOf(s, P1, CardRef.Char("p1c")), Some(2000))
    assertEquals(powerOf(run(s, Action.PlayCharacter("VAN")), P1, CardRef.Char("p1c")), Some(3000))

  // --- Counters (2-10-3, 2-10-4) ---

  test("a permanent count whose filter has conditions, counting the card the effect is on"):
    // "+1000 power for each of your {Navy} Characters", on a Navy Character: this used to overflow the stack
    def counter(p: Predicate) = Character("CNT", "Counter", Set(Color.Red), cost = 1, power = 1000, types = List(CardType.Navy),
      permanents = List(Permanent(PermanentEffect.PowerPerCount(Target.This, Count.InPlay(
        CardFilter(Side.Yours, Set(Kind.Character), List(p))), 1000, 1))))
    def power(p: Predicate, copies: Int) =
      powerOf(midGame(p1 = player(board = List.tabulate(copies)(i => inPlay(s"n$i", card = counter(p))))), P1, CardRef.Char("n0"))
    assertEquals(power(Predicate.HasType(CardType.Navy), 1), Some(2000))
    assertEquals(power(Predicate.HasType(CardType.Navy), 3), Some(4000))
    // by power: an effect never reads its own result, so a lone one counts itself at its printed 1000
    assertEquals(power(Predicate.PowerAtMost(1000), 1), Some(2000))
    assertEquals(power(Predicate.PowerAtMost(1000), 2).isDefined, true) // each changes the other's count: it still ends

  test("counters can change: a bonus, an extra counter (the highest applies), none without a counter"):
    def withLeaderPerms(perms: PermanentEffect*) = player().withLeader(leader.copy(permanents = perms.toList.map(Permanent(_))))
    val chars = List(Predicate.OfCategory(Category.Character))
    val s = midGame(p2 = withLeaderPerms(PermanentEffect.CounterBonus(chars, 1000), PermanentEffect.ExtraCounter(chars, 2500)))
    assertEquals(counterOf(s, P2, counter1k), 3500) // 1000 + 1000, 2500 + 1000: the higher
    assertEquals(counterOf(s, P2, vanilla), 3500)   // no printed counter, but the extra one
    val bonusOnly = midGame(p2 = withLeaderPerms(PermanentEffect.CounterBonus(chars, 1000)))
    assertEquals((counterOf(bonusOnly, P2, counter1k), counterOf(bonusOnly, P2, vanilla)), (2000, 0))

  test("the Counter Step uses the counter as changed"):
    val chars = List(Predicate.OfCategory(Category.Character))
    val p2 = player(hand = List(vanilla)).withLeader(leader.copy(permanents = List(Permanent(PermanentEffect.ExtraCounter(chars, 2000)))))
    val s0 = run(midGame(p2 = p2), Action.Attack(CardRef.Leader, CardRef.Leader))
    assert(choices(s0).contains(Action.Counter("VAN", CardRef.Leader)))
    assertEquals(powerOf(run(s0, Action.Counter("VAN", CardRef.Leader)), P2, CardRef.Leader), Some(7000))
    assertEquals(events(s0, Action.Counter("VAN", CardRef.Leader)), List(GameEvent.CounterUsed(P2, vanilla, CardRef.Leader, 2000)))

  // --- The Life value (2-9-4) ---

  test("a greater Life value places more Life cards at the start"):
    val sturdy = leader.copy(id = "STY", permanents = List(Permanent(PermanentEffect.LifeValue(1))))
    val s = run(Setup.newGame(valid(mixedDeck.copy(leader = sturdy)), valid(mixedDeck), 42L), Action.GoFirst, Action.KeepHand, Action.KeepHand)
    val owner = PlayerId.values.find(id => s.players(id).leader.card.id == "STY").get
    assertEquals((s.players(owner).life.size, s.players(opponent(owner)).life.size), (6, 5))

  // --- Views and text ---

  test("views show costs in play to both, and the hand's costs and counters only to its owner"):
    val discount = Character("DIS", "Discount", Set(Color.Red), cost = 2, power = 2000,
      permanents = List(Permanent(PermanentEffect.HandCost(Nil, -1))))
    val s = midGame(p1 = player(hand = List(big, counter1k), board = List(inPlay("p1d", card = discount))))
    assertEquals(viewFor(s, P1).players(P1).handCosts, List(Some(4), Some(0)))
    assertEquals(viewFor(s, P1).players(P1).handCounters, List(0, 1000))
    assertEquals((viewFor(s, P2).players(P1).handCosts, viewFor(s, P2).players(P1).handCounters), (Nil, Nil))
    assertEquals(viewFor(s, P2).players(P1).cost(CardRef.Char("p1d")), 2)

  test("card text"):
    def text(e: Effect) = optcg.driver.showEffect(e, "This Character")
    assertEquals(text(Effect.CostMod(Target.Choose(CardFilter(Side.Opponents, Set(Kind.Character)), 1, upTo = true), -2, ThisTurn)),
                 "Give up to 1 of your opponent's Characters −2 cost during this turn.")
    assertEquals(text(Effect.PowerPerCount(Target.YourLeader, Count.HandCards(Side.Yours), 1000, 2, ThisTurn)),
                 "Your Leader gains +1000 power for every 2 cards in your hand during this turn.")
    assertEquals(optcg.driver.showPermanent(Permanent(PermanentEffect.HandCost(List(Predicate.OfCategory(Category.Event)), -1)), "This Character"),
                 "The Events in your hand cost 1 less.")

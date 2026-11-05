package optcg.driver

import optcg.model.*
import optcg.engine.*

// How the driver presents pending decisions
class RenderTest extends EngineSuite:

  test("\"you may\" card text"):
    assertEquals(showEffect(Effect.May(Effect.Draw(1)), "This Character"), "You may: Draw 1 card.")

  test("a pending question names its card and the effect behind Yes"):
    val card = Character("MAY", "Lookout", Set(Color.Red), cost = 1, power = 1000,
      abilities = List(Ability(Timing.OnPlay, Effect.May(Effect.Draw(1)))))
    val s = run(midGame(p1 = player(hand = List(card))), Action.PlayCharacter("MAY"))
    val id = p1(s).board.head.instanceId
    assertEquals(describe(s, Action.Yes), "Yes: Draw 1 card.")
    assertEquals(describe(s, Action.No), "No")
    assert(render(s).contains(s"DECISION for P1: an effect of Lookout [$id] asks \"you may\""))

  test("chosen-target card text"):
    val f = CardFilter(Side.Opponents, Set(Kind.Character), List(Predicate.HasType(CardType.Navy), Predicate.CostAtMost(3)))
    assertEquals(showEffect(Effect.PowerMod(Target.Choose(f, 1, upTo = true), -2000, Duration.ThisTurn), "This Character"),
      "Up to 1 of your opponent's {Navy} type Characters with a cost of 3 or less gains -2000 power during this turn.")
    assertEquals(showEffect(Effect.PowerMod(Target.AllMatching(CardFilter(Side.Yours)), 1000, Duration.ThisTurn), "This Character"),
      "All of your Characters gain +1000 power during this turn.")

  test("K.O. / Rest / Return to hand card text"):
    val opp = CardFilter(Side.Opponents, Set(Kind.Character), List(Predicate.CostAtMost(3)))
    assertEquals(showEffect(Effect.KO(Target.Choose(opp, 1, upTo = true)), "This Character"),
      "K.O. up to 1 of your opponent's Characters with a cost of 3 or less.")
    assertEquals(showEffect(Effect.Rest(Target.YourLeader), "This Character"), "Rest your Leader.")
    assertEquals(showEffect(Effect.ReturnToHand(Target.Choose(CardFilter(Side.Either), 1, upTo = false)), "This Character"),
      "Return 1 Character to the owner's hand.")
    assertEquals(showEffect(Effect.KO(Target.Choose(CardFilter(Side.Either, Set(Kind.Character), List(Predicate.Rested)), 2, upTo = true)), "This Character"),
      "K.O. up to 2 rested Characters.")

  test("conditions read as brackets in front, or as an \"If ...,\" clause"):
    val navyLeader = Condition.LeaderMatches(List(Predicate.HasType(CardType.Navy)))
    val a = Ability(Timing.OnPlay, Effect.Draw(1), List(Condition.DonAtLeast(1), navyLeader))
    assertEquals(showAbility(a, "This Character"), "[DON!! x1] [On Play] If your Leader has the {Navy} type, draw 1 card.")
    val twoNavy = Condition.CountAtLeast(CardFilter(Side.Yours, Set(Kind.Character), List(Predicate.HasType(CardType.Navy))), 2)
    assertEquals(showEffect(Effect.All(List(Effect.Draw(1), Effect.If(List(twoNavy), Effect.Draw(1)))), "This Character"),
      "Draw 1 card. Then, if you have 2 or more {Navy} type Characters, draw 1 card.")
    assertEquals(showCondition(Condition.LeaderMatches(List(Predicate.Named("Nami")))), "your Leader is [Nami]")

  test("ordering options name the card and the ability"):
    val two = Character("TWO", "Twin", Set(Color.Red), cost = 1, power = 1000,
      abilities = List(Ability(Timing.OnPlay, Effect.Draw(1)), Ability(Timing.OnPlay, Effect.Draw(2))))
    val s = run(midGame(p1 = player(hand = List(two))), Action.PlayCharacter("TWO"))
    val id = p1(s).board.head.instanceId
    assertEquals(describe(s, Action.ResolveFirst(1)), s"Resolve first: Twin [$id]: [On Play] Draw 2 cards.")

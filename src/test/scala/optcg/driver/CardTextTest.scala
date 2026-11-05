package optcg.driver

import optcg.model.*

// Card text rendered from ability data
class CardTextTest extends munit.FunSuite:

  test("a triggered ability: conditions, timing, effect"):
    val a = Ability(Timing.WhenAttacking, Effect.PowerMod(Target.This, 1000, Duration.ThisBattle), List(Condition.DonAtLeast(1)))
    assertEquals(showAbility(a, "This Character"), "[DON!! x1] [When Attacking] This Character gains +1000 power during this battle.")

  test("draws and combined effects"):
    assertEquals(showAbility(Ability(Timing.OnPlay, Effect.Draw(1)), "This Character"), "[On Play] Draw 1 card.")
    val both = Effect.All(List(Effect.Draw(2), Effect.PowerMod(Target.YourLeader, -2000, Duration.ThisTurn)))
    assertEquals(showAbility(Ability(Timing.OnKO, both), "This Character"),
                 "[On K.O.] Draw 2 cards. Then, Your Leader gains -2000 power during this turn.")

  test("a permanent effect has no timing; plural targets use \"gain\""):
    val p = Permanent(PermanentEffect.Power(Target.AllYourCharacters, 1000), List(Condition.OpponentsTurn))
    assertEquals(showPermanent(p, "This Leader"), "[Opponent's Turn] All of your Characters gain +1000 power.")

  test("cardText lists abilities then permanents, and leaders say This Leader"):
    val l = Leader("L", "L", Set(Color.Red), life = 5, power = 5000,
      abilities = List(Ability(Timing.EndOfYourTurn, Effect.Draw(1))),
      permanents = List(Permanent(PermanentEffect.Power(Target.This, 1000), List(Condition.YourTurn))))
    assertEquals(cardText(l), List("[End of Your Turn] Draw 1 card.", "[Your Turn] This Leader gains +1000 power."))

  test("the type line is printed with slashes, then attributes in a fixed order"):
    val c = Character("C", "C", Set(Color.Red), cost = 1, power = 1000,
      types = List(CardType.ImpelDown, CardType.StrawHatCrew), attributes = Set(Attribute.Strike, Attribute.Slash))
    assertEquals(showIdentity(c), "Impel Down/Straw Hat Crew <Slash><Strike>")

  test("no types or attributes print nothing"):
    assertEquals(showIdentity(Character("C", "C", Set(Color.Red), cost = 1, power = 1000)), "")
    assertEquals(showIdentity(Event("E", "E", Set(Color.Red), cost = 1, types = List(CardType.Navy))), "Navy")

package optcg.driver

import optcg.model.*
import CardType.*
import Attribute.*

object SampleDecks:
  val leader = Leader("LDR-R", "Red Captain", Set(Color.Red), life = 5, power = 5000,
    permanents = List(Permanent(PermanentEffect.Power(Target.This, 1000), List(Condition.DonAtLeast(1), Condition.YourTurn))),
    abilities = List(Ability(Timing.ActivateMain,
      Effect.PowerMod(Target.Choose(CardFilter(Side.Yours, Set(Kind.Character)), 1, upTo = true), 1000, Duration.ThisTurn),
      cost = List(Cost.RestDon(1)), oncePerTurn = true)),
    types = List(StrawHatCrew, Supernovas), attributes = Set(Strike))

  private def redChar(id: String, name: String, cost: Int, power: Int, counter: Int = 0,
                      keywords: Set[Keyword] = Set.empty, abilities: List[Ability] = Nil,
                      permanents: List[Permanent] = Nil, trigger: Option[Effect] = None): Character =
    Character(id, name, Set(Color.Red), cost, power, counter, keywords, abilities, permanents, trigger = trigger)

  // Gives a card its type line and attributes
  extension (c: Character)
    private def is(types: CardType*)(attributes: Attribute*): Character =
      c.copy(types = types.toList, attributes = attributes.toSet)

  private def thisBattle(timing: Timing, amount: Int, target: Target = Target.This) =
    Ability(timing, Effect.PowerMod(target, amount, Duration.ThisBattle))

  // "up to 1 of your opponent's Characters (with a cost of n or less)"
  private def upTo1(side: Side, kinds: Set[Kind] = Set(Kind.Character), where: List[Predicate] = Nil) =
    Target.Choose(CardFilter(side, kinds, where), 1, upTo = true)

  val pool: List[Character] = List(
    redChar("R-01", "Deckhand",   1, 2000, 1000, trigger = Some(Effect.PlayThis)).is(StrawHatCrew)(Strike),
    redChar("R-02", "Lookout",    1, 1000, keywords = Set(Keyword.Blocker),
            abilities = List(Ability(Timing.OnPlay, Effect.Draw(1), List(Condition.CountAtLeast(CardFilter(Side.Yours), 3)))))
      .is(StrawHatCrew)(Ranged),
    redChar("R-03", "Scout",      1, 2000, keywords = Set(Keyword.Rush), trigger = Some(Effect.Draw(1))).is(Supernovas)(Slash),
    redChar("R-04", "Brawler",    2, 3000, 1000,
            permanents = List(Permanent(PermanentEffect.Power(Target.This, 1000), List(Condition.DonAtLeast(1), Condition.YourTurn))))
      .is(StrawHatCrew, Supernovas)(Strike),
    redChar("R-05", "Cook",       2, 3000, 2000, abilities = List(thisBattle(Timing.OnOpponentsAttack, 1000, Target.YourLeader)),
            trigger = Some(Effect.PowerMod(Target.YourLeader, 1000, Duration.ThisBattle)))
      .is(StrawHatCrew)(Strike),
    redChar("R-06", "Navigator",  2, 3000, abilities = List(Ability(Timing.OnPlay, Effect.Draw(1)))).is(StrawHatCrew)(Special),
    redChar("R-07", "Gunner",     3, 4000, 1000, abilities = List(
              thisBattle(Timing.WhenAttacking, 1000),
              Ability(Timing.WhenAttacking, Effect.PowerMod(upTo1(Side.Opponents), -1000, Duration.ThisTurn))))
      .is(Supernovas)(Ranged),
    redChar("R-08", "Guard",      3, 4000, keywords = Set(Keyword.Blocker), abilities = List(thisBattle(Timing.OnBlock, 2000)))
      .is(ImpelDown)(Strike),
    redChar("R-09", "Swordsman",  4, 5000, 1000,
            abilities = List(Ability(Timing.OnPlay, Effect.KO(upTo1(Side.Opponents, where = List(Predicate.CostAtMost(2)))))))
      .is(StrawHatCrew)(Slash),
    redChar("R-10", "Raider",     4, 5000, keywords = Set(Keyword.Banish),
            abilities = List(Ability(Timing.OnPlay, Effect.Rest(upTo1(Side.Opponents, Set(Kind.Leader, Kind.Character))))))
      .is(AnimalKingdomPirates)(Slash),
    redChar("R-11", "First Mate", 5, 6000, 1000, abilities = List(Ability(Timing.OnKO, Effect.May(Effect.Draw(1)))))
      .is(StrawHatCrew)(Slash, Strike),
    redChar("R-12", "Captain",    5, 6000, keywords = Set(Keyword.DoubleAttack),
            abilities = List(Ability(Timing.OnKO, Effect.Draw(1), List(Condition.LeaderMatches(List(Predicate.HasType(StrawHatCrew)))))))
      .is(WhitebeardPirates)(Strike),
    // 4e: searching the deck, costs, playing from the trash, [Activate: Main]
    redChar("R-14", "Quartermaster", 1, 2000, 1000, abilities = List(Ability(Timing.OnPlay,
              Effect.LookAtTop(5, Take(1, List(Predicate.HasType(StrawHatCrew), Predicate.Not(Predicate.Named("Quartermaster")))),
                               Placement.Bottom))))
      .is(StrawHatCrew)(Wisdom),
    redChar("R-15", "Shipwright", 2, 3000, 1000, abilities = List(Ability(Timing.OnPlay, Effect.Draw(2),
              cost = List(Cost.TrashFromHand(1)))))
      .is(StrawHatCrew)(Strike),
    redChar("R-16", "Doctor",     3, 3000, 1000, abilities = List(Ability(Timing.OnPlay,
              Effect.Move(Zone.Trash, Destination.Field(rested = true), 1, upTo = true, where = List(Predicate.CostAtMost(2))))))
      .is(StrawHatCrew)(Wisdom),
    redChar("R-17", "Sniper",     3, 4000, abilities = List(Ability(Timing.ActivateMain,
              Effect.KO(upTo1(Side.Opponents, where = List(Predicate.CostAtMost(2)))),
              cost = List(Cost.DonMinus(1), Cost.RestThis), oncePerTurn = true)))
      .is(Supernovas)(Ranged),
    redChar("R-18", "Lookout Bird", 1, 1000, abilities = List(Ability(Timing.OnKO, Effect.TrashFromTop(2))))
      .is(AnimalKingdomPirates)(Wisdom),
    redChar("R-13", "Admiral",    7, 9000, keywords = Set(Keyword.Unblockable),
            abilities = List(Ability(Timing.OnPlay, Effect.ReturnToHand(upTo1(Side.Either, where = List(Predicate.CostAtMost(3)))))))
      .is(Navy)(Special, Wisdom)
  )

  // 4f: Events ([Main], [Counter], adding DON!!) and a Stage, most with a [Trigger]
  val events: List[Event] = List(
    Event("E-01", "Rally", Set(Color.Red), cost = 1, types = List(StrawHatCrew),
          abilities = List(Ability(Timing.Main, Effect.All(List(Effect.Draw(1), Effect.AddDon(1, rested = true))))),
          trigger = Some(Effect.ActivateThisMain)),
    Event("E-02", "Parry", Set(Color.Red), cost = 1, types = List(StrawHatCrew),
          abilities = List(Ability(Timing.Counter, Effect.PowerMod(upTo1(Side.Yours, Set(Kind.Leader, Kind.Character)), 3000,
                                                                   Duration.ThisBattle))),
          trigger = Some(Effect.KO(upTo1(Side.Opponents, where = List(Predicate.CostAtMost(2)))))),
    Event("E-03", "Broadside", Set(Color.Red), cost = 3, types = List(Supernovas),
          abilities = List(Ability(Timing.Main, Effect.KO(upTo1(Side.Opponents, where = List(Predicate.CostAtMost(4)))),
                                   cost = List(Cost.TrashFromHand(1)))))
  )
  val stages: List[Stage] = List(
    Stage("S-01", "Flagship", Set(Color.Red), cost = 1, types = List(StrawHatCrew),
          abilities = List(Ability(Timing.ActivateMain,
            Effect.PowerMod(upTo1(Side.Yours, where = List(Predicate.HasType(StrawHatCrew))), 1000, Duration.ThisTurn),
            cost = List(Cost.RestThis))),
          trigger = Some(Effect.PlayThis))
  )

  // 22 card numbers: the cheap staples and Parry × 3, everything else × 2: 6 × 3 + 16 × 2 = 50
  private val threeCopies = Set("R-01", "R-05", "R-06", "R-09", "R-14", "E-02")
  // widen the first list, so ++ keeps the deck's union type instead of the common supertype Card
  private val cards: List[DeckCard] = (pool: List[DeckCard]) ++ events ++ stages
  val red: Deck = Deck(leader, cards.flatMap(c => List.fill(if threeCopies(c.id) then 3 else 2)(c)))

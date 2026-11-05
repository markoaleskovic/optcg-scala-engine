package optcg.driver

import optcg.model.*
import CardType.*
import Attribute.*

object SampleDecks:
  val leader = Leader("LDR-R", "Red Captain", Set(Color.Red), life = 5, power = 5000,
    permanents = List(Permanent(PermanentEffect.Power(Target.This, 1000), List(Condition.DonAtLeast(1), Condition.YourTurn))),
    types = List(StrawHatCrew, Supernovas), attributes = Set(Strike))

  private def redChar(id: String, name: String, cost: Int, power: Int, counter: Int = 0,
                      keywords: Set[Keyword] = Set.empty, abilities: List[Ability] = Nil,
                      permanents: List[Permanent] = Nil): Character =
    Character(id, name, Set(Color.Red), cost, power, counter, keywords, abilities, permanents)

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
    redChar("R-01", "Deckhand",   1, 2000, 1000).is(StrawHatCrew)(Strike),
    redChar("R-02", "Lookout",    1, 1000, keywords = Set(Keyword.Blocker),
            abilities = List(Ability(Timing.OnPlay, Effect.Draw(1), List(Condition.CountAtLeast(CardFilter(Side.Yours), 3)))))
      .is(StrawHatCrew)(Ranged),
    redChar("R-03", "Scout",      1, 2000, keywords = Set(Keyword.Rush)).is(Supernovas)(Slash),
    redChar("R-04", "Brawler",    2, 3000, 1000,
            permanents = List(Permanent(PermanentEffect.Power(Target.This, 1000), List(Condition.DonAtLeast(1), Condition.YourTurn))))
      .is(StrawHatCrew, Supernovas)(Strike),
    redChar("R-05", "Cook",       2, 3000, 2000, abilities = List(thisBattle(Timing.OnOpponentsAttack, 1000, Target.YourLeader)))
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
    redChar("R-13", "Admiral",    7, 9000, keywords = Set(Keyword.Unblockable),
            abilities = List(Ability(Timing.OnPlay, Effect.ReturnToHand(upTo1(Side.Either, where = List(Predicate.CostAtMost(3)))))))
      .is(Navy)(Special, Wisdom)
  )

  // 12 cards × 4 + Admiral × 2 = 50
  val red: Deck = Deck(leader, pool.flatMap(c => List.fill(4)(c)).take(50))

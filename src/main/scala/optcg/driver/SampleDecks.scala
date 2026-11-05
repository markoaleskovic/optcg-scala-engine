package optcg.driver

import optcg.model.*

object SampleDecks:
  val leader = Leader("LDR-R", "Red Captain", Set(Color.Red), life = 5, power = 5000,
    permanents = List(Permanent(PermanentEffect.Power(Target.This, 1000), List(Condition.DonAtLeast(1), Condition.YourTurn))))

  private def redChar(id: String, name: String, cost: Int, power: Int, counter: Int = 0,
                      keywords: Set[Keyword] = Set.empty, abilities: List[Ability] = Nil,
                      permanents: List[Permanent] = Nil): Character =
    Character(id, name, Set(Color.Red), cost, power, counter, keywords, abilities, permanents)

  private def thisBattle(timing: Timing, amount: Int, target: Target = Target.This) =
    Ability(timing, Effect.PowerMod(target, amount, Duration.ThisBattle))

  val pool: List[Character] = List(
    redChar("R-01", "Deckhand",   1, 2000, 1000),
    redChar("R-02", "Lookout",    1, 1000, keywords = Set(Keyword.Blocker)),
    redChar("R-03", "Scout",      1, 2000, keywords = Set(Keyword.Rush)),
    redChar("R-04", "Brawler",    2, 3000, 1000,
            permanents = List(Permanent(PermanentEffect.Power(Target.This, 1000), List(Condition.DonAtLeast(1), Condition.YourTurn)))),
    redChar("R-05", "Cook",       2, 3000, 2000, abilities = List(thisBattle(Timing.OnOpponentsAttack, 1000, Target.YourLeader))),
    redChar("R-06", "Navigator",  2, 3000, abilities = List(Ability(Timing.OnPlay, Effect.Draw(1)))),
    redChar("R-07", "Gunner",     3, 4000, 1000, abilities = List(thisBattle(Timing.WhenAttacking, 1000))),
    redChar("R-08", "Guard",      3, 4000, keywords = Set(Keyword.Blocker), abilities = List(thisBattle(Timing.OnBlock, 2000))),
    redChar("R-09", "Swordsman",  4, 5000, 1000),
    redChar("R-10", "Raider",     4, 5000, keywords = Set(Keyword.Banish)),
    redChar("R-11", "First Mate", 5, 6000, 1000, abilities = List(Ability(Timing.OnKO, Effect.Draw(1)))),
    redChar("R-12", "Captain",    5, 6000, keywords = Set(Keyword.DoubleAttack)),
    redChar("R-13", "Admiral",    7, 9000, keywords = Set(Keyword.Unblockable))
  )

  // 12 cards × 4 + Admiral × 2 = 50
  val red: Deck = Deck(leader, pool.flatMap(c => List.fill(4)(c)).take(50))

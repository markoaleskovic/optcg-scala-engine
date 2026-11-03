package optcg.driver

import optcg.model.*

object SampleDecks:
  val leader  = Leader("LDR-R", "Red Captain", Set(Color.Red), life = 5, power = 5000)
  val scout   = Character("SCOUT", "Scout", Set(Color.Red), cost = 1, power = 2000, counter = 1000)
  val brawler = Character("BRAWL", "Brawler", Set(Color.Red), cost = 2, power = 3000, counter = 1000)
  val guard   = Character("GUARD", "Guard", Set(Color.Red), cost = 3, power = 4000, counter = 2000)
  val captain = Character("CAPT", "Captain", Set(Color.Red), cost = 5, power = 7000)

  val red: Deck = Deck(leader, List.fill(16)(scout) ++ List.fill(14)(brawler) ++ List.fill(12)(guard) ++ List.fill(8)(captain))



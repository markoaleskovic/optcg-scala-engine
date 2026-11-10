package optcg.driver

import optcg.model.*
import optcg.cards.ExampleSet.*

object SampleDecks:
  // 22 card numbers: the cheap staples and Parry × 3, everything else × 2: 6 × 3 + 16 × 2 = 50
  private val threeCopies = Set("R-01", "R-05", "R-06", "R-09", "R-14", "E-02")
  // widen the first list, so ++ keeps the deck's union type instead of the common supertype Card
  private val cards: List[DeckCard] = (pool: List[DeckCard]) ++ events ++ stages
  val red: Deck = Deck(leader, cards.flatMap(c => List.fill(if threeCopies(c.id) then 3 else 2)(c)))

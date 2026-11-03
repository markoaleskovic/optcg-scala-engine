package optcg.model

case class Player(
  leader: Leader,
  hand: List[Card],
  deck: List[Card],
  life: List[Card],
  board: List[CardInPlay],
  don: Int,
  activeDon: Int,
  leaderRested: Boolean = false,
  leaderDon: Int = 0,
  trash: List[Card] = Nil
  )



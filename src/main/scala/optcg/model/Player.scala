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
  trash: List[Card] = Nil,
  stage: Option[StageInPlay] = None, // the Stage area holds at most 1 Stage (3-8-5)
  // a life card whose [Trigger] is being activated: it's in no area meanwhile (10-1-5-3). Only set
  // while that [Trigger] resolves, which can wait for decisions; then it's trashed.
  resolving: Option[Card] = None
  )



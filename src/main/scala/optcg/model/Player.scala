package optcg.model

case class Player(
  leader: InPlay[Leader], // the Leader area (3-6): the card, rested or not, the DON!! given to it
  hand: List[Card],
  deck: List[Card],
  life: List[Card],
  board: List[CardInPlay],
  don: Int,
  activeDon: Int,
  trash: List[Card] = Nil,
  stage: Option[StageInPlay] = None, // the Stage area holds at most 1 Stage (3-8-5)
  // a life card whose [Trigger] is being activated: it's in no area meanwhile (10-1-5-3). Only set
  // while that [Trigger] resolves, which can wait for decisions; then it's trashed.
  resolving: Option[Card] = None
  )



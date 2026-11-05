package optcg.model

//Card
sealed trait Card:
  def id: String 
  def name: String
  def colors: Set[Color]

case class Leader(id: String, name: String, colors: Set[Color], life: Int, power: Int, maxDon: Int = 10) extends Card

case class Character(id: String, name: String, colors: Set[Color], cost: Int, power: Int, counter: Int = 0) extends Card

case class Event(id: String, name: String, colors: Set[Color], cost: Int) extends Card

case class Stage(id: String, name: String, colors: Set[Color], cost: Int) extends Card

// What may go in the 50-card deck (5-1-2-1). Leaders can't: Deck(leader, List(leader)) won't compile.
type DeckCard = Character | Event | Stage

case class Deck(leader: Leader, cards: List[DeckCard])

//Status effects
enum Status:
  case CantAttack, CantBlock, CantUnrestNextTurn, CantUseAbility

case class CardInPlay(
    instanceId: String,
    card: Character,
    rested: Boolean,
    playedThisTurn: Boolean,
    attachedDon: Int = 0,
    statuses: Set[Status] = Set.empty
  )

enum CardRef:
  case Leader
  case Char(instanceId: String)

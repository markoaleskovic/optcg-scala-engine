package optcg.model

//Card
sealed trait Card:
  def id: String            // the card number; the 4-copy limit counts it (5-1-2-3)
  def name: String          // 2-1
  def colors: Set[Color]    // 2-3
  def types: List[CardType] // 2-4, in printed order ("Impel Down/Straw Hat Crew")
  // What any kind of card can carry, so code reads it without asking which kind it is. A kind that
  // can't have one returns the empty value (see each case class).
  def abilities: List[Ability]
  def permanents: List[Permanent]
  def trigger: Option[Effect]     // [Trigger] (2-11), on cards that can be life cards
  def keywords: Set[Keyword]
  def attributes: Set[Attribute]  // only Leaders and Characters have attributes (2-5-5)
  def deckRules: List[DeckRule]   // deck-construction text (5-1-2-4)
  def identityText: List[IdentityText] // a name, type or attribute the card also has (2-1-3, 2-4-4, 2-5-7)

// Card text that changes the deck rules (5-1-2-4, 5-1-2-4-1): "Under the rules of this game, ...".
// It's checked when the deck is built, never during play.
enum DeckRule:
  case CopyLimit(max: Option[Int])         // on a card: "up to `max` copies of this card", or any number (None)
  case CantInclude(where: List[Predicate]) // on a Leader: "your deck can't include <cards matching all of these>"

// Card text that gives a card more identity: "Also treat this card's name as [X] according to the
// rules", and the same for a type or an attribute (2-1-3, 2-4-4, 2-5-7). The card has it by default,
// wherever it is and in deck construction too; the identity checks (engine/Identity.scala) count it.
enum IdentityText:
  case AlsoNamed(name: String)
  case AlsoType(t: CardType)
  case AlsoAttribute(a: Attribute) // only Leaders and Characters have attributes (2-5-5)

// Printed keyword abilities (section 10). The Set is only used for membership checks.
enum Keyword:
  case Rush         // 10-1-1-1: can attack the turn it's played
  case DoubleAttack // 10-1-2-1: deals 2 damage to the Leader instead of 1
  case Banish       // 10-1-3-1: the Life card it hits is trashed, not added to hand, and its [Trigger] doesn't activate
  case Blocker      // 10-1-4-1: rest it in the Block Step to become the target of an attack on one of your other cards
  case Unblockable  // 10-1-7-1: the opponent can't activate [Blocker] against this card's attacks
  case RushCharacter // 10-1-6-1: [Rush: Character]: can attack the opponent's Characters, not the Leader, the turn it's played

case class Leader(id: String, name: String, colors: Set[Color], life: Int, power: Int, maxDon: Int = 10,
                  keywords: Set[Keyword] = Set.empty, abilities: List[Ability] = Nil,
                  permanents: List[Permanent] = Nil,
                  types: List[CardType] = Nil, attributes: Set[Attribute] = Set.empty,
                  deckRules: List[DeckRule] = Nil, identityText: List[IdentityText] = Nil) extends Card:
  def trigger: Option[Effect] = None // a Leader is never a life card

// `trigger`: the card's [Trigger] (2-11, 10-1-5), activated instead of taking it as a life card
case class Character(id: String, name: String, colors: Set[Color], cost: Int, power: Int, counter: Int = 0,
                     keywords: Set[Keyword] = Set.empty, abilities: List[Ability] = Nil,
                     permanents: List[Permanent] = Nil,
                     types: List[CardType] = Nil, attributes: Set[Attribute] = Set.empty,
                     trigger: Option[Effect] = None, deckRules: List[DeckRule] = Nil,
                     identityText: List[IdentityText] = Nil) extends Card

// An Event's effects are activated by trashing it from the hand (2-2-5). Abilities use the timings
// [Main] and [Counter]; an Event has at most one ability per timing, as printed cards do.
case class Event(id: String, name: String, colors: Set[Color], cost: Int, types: List[CardType] = Nil,
                 abilities: List[Ability] = Nil, trigger: Option[Effect] = None,
                 deckRules: List[DeckRule] = Nil, identityText: List[IdentityText] = Nil) extends Card:
  def permanents: List[Permanent] = Nil
  def keywords: Set[Keyword]      = Set.empty
  def attributes: Set[Attribute]  = Set.empty

// A Stage is played to the Stage area (2-2-6, 3-8); its text only works there (2-8-2). No power (2-6-2).
case class Stage(id: String, name: String, colors: Set[Color], cost: Int, types: List[CardType] = Nil,
                 abilities: List[Ability] = Nil, permanents: List[Permanent] = Nil,
                 trigger: Option[Effect] = None, deckRules: List[DeckRule] = Nil,
                 identityText: List[IdentityText] = Nil) extends Card:
  def keywords: Set[Keyword]     = Set.empty
  def attributes: Set[Attribute] = Set.empty

// What may go in the 50-card deck (5-1-2-1). Leaders can't: Deck(leader, List(leader)) won't compile.
type DeckCard = Character | Event | Stage

case class Deck(leader: Leader, cards: List[DeckCard])

// A card in play: in the Leader area, the Character area or the Stage area (3-6 to 3-8). One shape for
// all three, so a card in play is read and changed the same way whatever its kind; `C` is that kind.
// - `instanceId`: a new card each time it enters play (3-1-6). The Leader never leaves, so its id is fixed.
// - `rested` (4-4-1); `attachedDon`: DON!! given to it (6-5-5), only ever to a Leader or Character
// - `playedThisTurn`: can't attack yet without [Rush] (Characters)
// Effects on it with a duration (power, keywords, "can't") are Modifiers in GameState, not here.
// The identity of one card in play: a new one each time a card enters play (3-1-6). A type of its own
// (an opaque type: a String underneath, but only this file knows), so a card number, which is also
// text, can't be passed where a card in play is meant, and the engine can find every id in a state
// (Ids.scala).
opaque type InstanceId = String
object InstanceId:
  def apply(text: String): InstanceId = text
  extension (id: InstanceId) def text: String = id

case class InPlay[+C <: Card](instanceId: InstanceId, card: C, rested: Boolean = false, playedThisTurn: Boolean = false,
                             attachedDon: Int = 0)
type CardInPlay  = InPlay[Character]
type StageInPlay = InPlay[Stage]
val LeaderId: InstanceId = "leader" // the Leader's instance id

enum CardRef:
  case Leader
  case Char(instanceId: InstanceId)
  case Stage(instanceId: InstanceId) // the card in the Stage area; it has no power and can't attack or be attacked

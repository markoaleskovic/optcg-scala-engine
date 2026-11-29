package optcg.model

// Which cards an effect may refer to: "up to 1 of your opponent's {Navy} type Characters with a
// cost of 3 or less". Built on card identity (chapter 2). Data only, like the rest of an effect.

// Whose cards, seen from the effect's controller. Effects can target your own cards too.
enum Side:
  case Yours, Opponents, Either

// Which kind of card in play (2-2-3-1 "Leader", 2-2-4-1 "Character")
enum Kind:
  case Leader, Character
  case Stage // a Stage in the Stage area (2-2-6-1): no power, never K.O.'d

// Card categories that can be in a deck, hand or trash (2-2, 5-1-2-1)
enum Category:
  case Character, Event, Stage

// One requirement; a filter needs all of its predicates to hold
enum Predicate:
  case CostAtMost(n: Int)       // current cost (2-7-6); a Leader has no cost, so it never matches
  case PowerAtMost(n: Int)      // current power, with DON!! and effects (2-6-3)
  case BaseCostAtMost(n: Int)   // "base cost": printed, or as an effect sets it (4-9-2)
  case BasePowerAtMost(n: Int)  // "base power" (4-9-2)
  case HasKeyword(k: Keyword)   // "[Blocker] Characters": the keywords it has now; outside play, the printed ones
  case Other                    // "your other Characters": not the card the effect comes from; another copy of it is fine
  case Rested, Active
  case HasType(t: CardType)     // {Type} (2-4-3)
  case TypeContains(part: String) // a type including "part" (2-4-3-1)
  case Named(name: String)      // [Name] (2-1-2)
  case NameContains(part: String) // a name including "part" (2-1-2-1)
  case HasColor(c: Color)
  case HasAttribute(a: Attribute) // <Attribute> (2-5-6)
  case OfCategory(c: Category)    // "a Character card", "an Event"
  case Multicolor                 // "multicolor": more than one color (2-3-6)
  case NoBaseEffect               // "no base effect": a card without card text (2-8-5)
  case CardNumber(id: String)     // a card number in text (2-14-3), e.g. "other than OP01-016"
  case Not(p: Predicate)          // "other than [X]"

case class CardFilter(side: Side, kinds: Set[Kind] = Set(Kind.Character), where: List[Predicate] = Nil)

// A card in play, with its owner: a target can be on either side
case class Chosen(owner: PlayerId, ref: CardRef)

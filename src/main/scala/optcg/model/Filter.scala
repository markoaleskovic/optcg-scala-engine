package optcg.model

// Which cards an effect may refer to: "up to 1 of your opponent's {Navy} type Characters with a
// cost of 3 or less". Built on card identity (chapter 2). Data only, like the rest of an effect.

// Whose cards, seen from the effect's controller. Effects can target your own cards too.
enum Side:
  case Yours, Opponents, Either

// Which kind of card in play (2-2-3-1 "Leader", 2-2-4-1 "Character")
enum Kind:
  case Leader, Character

// Card categories that can be in a deck, hand or trash (2-2, 5-1-2-1)
enum Category:
  case Character, Event, Stage

// One requirement; a filter needs all of its predicates to hold
enum Predicate:
  case CostAtMost(n: Int)       // printed cost; a Leader has no cost, so it never matches
  case PowerAtMost(n: Int)      // current power, with DON!! and effects (2-6-3)
  case Rested, Active
  case HasType(t: CardType)     // {Type} (2-4-3)
  case TypeContains(part: String) // a type including "part" (2-4-3-1)
  case Named(name: String)      // [Name] (2-1-2)
  case NameContains(part: String) // a name including "part" (2-1-2-1)
  case HasColor(c: Color)
  case HasAttribute(a: Attribute) // <Attribute> (2-5-6)
  case OfCategory(c: Category)    // "a Character card", "an Event"
  case Not(p: Predicate)          // "other than [X]"

case class CardFilter(side: Side, kinds: Set[Kind] = Set(Kind.Character), where: List[Predicate] = Nil)

// A card in play, with its owner: a target can be on either side
case class Chosen(owner: PlayerId, ref: CardRef)

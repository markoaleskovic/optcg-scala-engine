package optcg.cards

import optcg.model.*

// Every known card, by card number. Cards are Scala values in sets (see ExampleSet), so a card is
// checked when compiling; a deck list only names card numbers, and only cards in the catalog exist.

// A set of cards, e.g. one booster or starter deck: its code ("EX", "OP12") and its cards, Leaders included
case class CardSet(code: String, name: String, cards: List[Card])

enum CatalogError:
  case DuplicateCardNumber(cardNumber: String, sets: List[String]) // two cards claim the same number
  case BadCardNumber(cardNumber: String, set: String)              // see Catalog.isCardNumber

// Proof the sets passed the checks: Catalog.from is the only way to get one, like ValidDeck
final case class Catalog private (sets: List[CardSet], byNumber: Map[String, Card]):
  def find(cardNumber: String): Option[Card] = byNumber.get(cardNumber)
  def cards: List[Card] = sets.flatMap(_.cards) // in set order, then the order each set lists them

object Catalog:
  // Card numbers as printed: blocks of capital letters and digits joined by "-" ("OP12-061", "P-093",
  // "ST10-010"). No "_": a deck list's "OP12-061_p1" is that card with another art.
  def isCardNumber(s: String): Boolean = s.matches("[A-Z0-9]+(-[A-Z0-9]+)+")

  // Every problem at once, in a stable order: malformed numbers, then duplicates (first-seen order)
  def from(sets: List[CardSet]): Either[List[CatalogError], Catalog] =
    val all = sets.flatMap(set => set.cards.map(c => (c, set.code)))
    val malformed = all.collect { case (c, set) if !isCardNumber(c.id) => CatalogError.BadCardNumber(c.id, set) }
    val duplicates = all.map(_._1.id).distinct.flatMap { n =>
      val inSets = all.collect { case (c, set) if c.id == n => set }
      Option.when(inSets.size > 1)(CatalogError.DuplicateCardNumber(n, inSets))
    }
    malformed ++ duplicates match
      case Nil    => Right(Catalog(sets, all.map((c, _) => c.id -> c).toMap))
      case errors => Left(errors)

// A catalog problem, readably
def describeCatalogProblem(e: CatalogError): String = e match
  case CatalogError.DuplicateCardNumber(number, sets) => s"$number is in the catalog twice (sets ${sets.mkString(", ")})"
  case CatalogError.BadCardNumber(number, set)        => s"$number (set $set) doesn't look like a card number"

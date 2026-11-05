package optcg.engine

import optcg.model.*

// Deck construction (5-1-2). Card text that changes these rules (5-1-2-4) comes with the card database.
val DeckSize  = 50
val MaxCopies = 4

enum DeckError:
  case WrongSize(actual: Int)                         // 5-1-2: exactly 50 cards
  case WrongColor(cardId: String, colors: Set[Color]) // 5-1-2-2: every card color must be on the leader
  case TooManyCopies(cardId: String, count: Int)      // 5-1-2-3: max 4 per card number

// Every rule the deck breaks, in a stable order: size first, then per card number
// in the order it first appears. Empty = legal.
def deckErrors(deck: Deck): List[DeckError] =
  val size =
    if deck.cards.size == DeckSize then Nil
    else List(DeckError.WrongSize(deck.cards.size))
  // one entry per card number, first-seen order (groupBy's Map order would be arbitrary)
  val distinct = deck.cards.distinctBy(_.id)
  // 2-3-5: a multicolor card is every one of its colors, so all of them must be on the leader
  val colors = distinct.collect {
    case c if !c.colors.subsetOf(deck.leader.colors) => DeckError.WrongColor(c.id, c.colors)
  }
  val copies = distinct.flatMap { c =>
    val n = deck.cards.count(_.id == c.id)
    Option.when(n > MaxCopies)(DeckError.TooManyCopies(c.id, n))
  }
  size ++ colors ++ copies

// Proof that a deck passed validation. The constructor (and so apply/copy) is private,
// so ValidDeck.from is the only way to get one.
final case class ValidDeck private (deck: Deck)

object ValidDeck:
  def from(deck: Deck): Either[List[DeckError], ValidDeck] =
    deckErrors(deck) match
      case Nil    => Right(ValidDeck(deck))
      case errors => Left(errors)

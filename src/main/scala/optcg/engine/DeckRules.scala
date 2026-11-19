package optcg.engine

import optcg.model.*

// Deck construction (5-1-2), and the card text that replaces parts of it (5-1-2-4)
val DeckSize  = 50
val MaxCopies = 4

enum DeckError:
  case WrongSize(actual: Int)                         // 5-1-2: exactly 50 cards
  case WrongColor(cardId: String, colors: Set[Color]) // 5-1-2-2: every card color must be on the leader
  case TooManyCopies(cardId: String, count: Int, max: Int) // 5-1-2-3: max 4 per card number, or the card's own limit
  case NotAllowed(cardId: String, leaderId: String)   // 5-1-2-4: the Leader's text excludes this card

// How many copies of `card` a deck may hold: its own "Under the rules of this game" limit, if it
// has one (5-1-2-4), otherwise 4 (5-1-2-3). None: any number.
private[optcg] def copyLimit(card: Card): Option[Int] =
  card.deckRules.collectFirst { case DeckRule.CopyLimit(max) => max }.getOrElse(Some(MaxCopies))

// Does the Leader's deck-construction text exclude `card`? (5-1-2-4-1)
private[optcg] def excludedBy(leader: Leader, card: Card): Boolean =
  leader.deckRules.exists {
    case DeckRule.CantInclude(where) => where.forall(cardHolds(card, _))
    case DeckRule.CopyLimit(_)       => false
  }

// Every rule the deck breaks, in a stable order: size first, then per card number
// in the order it first appears. Empty = legal.
private[optcg] def deckErrors(deck: Deck): List[DeckError] =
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
    copyLimit(c).filter(n > _).map(max => DeckError.TooManyCopies(c.id, n, max))
  }
  val excluded = distinct.collect { case c if excludedBy(deck.leader, c) => DeckError.NotAllowed(c.id, deck.leader.id) }
  size ++ colors ++ copies ++ excluded

// Proof that a deck passed validation. The constructor (and so apply/copy) is private,
// so ValidDeck.from is the only way to get one.
final case class ValidDeck private (deck: Deck)

object ValidDeck:
  def from(deck: Deck): Either[List[DeckError], ValidDeck] =
    deckErrors(deck) match
      case Nil    => Right(ValidDeck(deck))
      case errors => Left(errors)

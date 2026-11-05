package optcg.engine

import optcg.model.*

// Choosing cards in a hand or trash and moving them (Effect.Move).
// - Who chooses: a hand is secret (3-4-2), so its owner chooses; the trash is open (3-5), so the
//   effect's player chooses.
// - How many (8-4-4-1): as many as possible up to `count`, or 0 to `count` with "up to". Also 0
//   when choosing from a hand by a property ("1 {Navy} card"): the opponent can't check it, so the
//   owner may choose none even if one matches (8-4-4-2).
// - Cards go to their destination in the order chosen (3-1-7); to the bottom of the deck each
//   goes under the previous one, so the last chosen ends at the very bottom.

def zoneCards(state: GameState, owner: PlayerId, zone: Zone): List[Card] = zone match
  case Zone.Hand  => state.players(owner).hand
  case Zone.Trash => state.players(owner).trash

def startMove(state: GameState, controller: PlayerId, m: Effect.Move, rest: Continuation): Outcome =
  val owner = if m.whose == Side.Opponents then opponent(controller) else controller
  val cards = zoneCards(state, owner, m.from)
  val candidates = cards.indices.toList.filter(i => m.where.forall(cardHolds(cards(i), _)))
  val max = m.count min candidates.size
  val secretByProperty = m.from == Zone.Hand && m.where.nonEmpty // 8-4-4-2
  val min = if m.upTo || secretByProperty then 0 else max
  val chooser = if m.from == Zone.Hand then owner else controller
  val sameZone = (m.from, m.to) match
    case (Zone.Hand, Destination.Hand) | (Zone.Trash, Destination.Trash) => true
    case _                                                            => false
  if max == 0 || sameZone then continueAfter(state, rest)
  else if forcedPick(cards, candidates, min, max) then finishMove(state, owner, m.from, m.to, cards, candidates.take(max), rest)
  else Outcome(state.copy(pending = Some(
    Pending.ChooseCards(chooser, owner, m.from, cards, candidates, min, max, Nil, m.to, rest))))

// No real choice: every candidate must be taken, or all candidates are the same card (so which
// copy doesn't matter) and exactly that many must be taken. Same idea as canAutoPick.
def forcedPick(cards: List[Card], candidates: List[Int], min: Int, max: Int): Boolean =
  min == candidates.size || (min == max && candidates.map(cards).distinct.size == 1)

// Move the chosen cards (indexes into `cards`, the zone as it was when the choice started)
def finishMove(state: GameState, owner: PlayerId, from: Zone, to: Destination, cards: List[Card],
               chosen: List[Int], rest: Continuation): Outcome =
  val moved = chosen.map(cards)
  val left = cards.indices.toList.filterNot(chosen.contains).map(cards)
  val updated = updatePlayer(state, owner) { p =>
    val emptied = from match
      case Zone.Hand  => p.copy(hand = left)
      case Zone.Trash => p.copy(trash = left)
    to match
      case Destination.Hand       => emptied.copy(hand = emptied.hand ++ moved)
      case Destination.Trash      => emptied.copy(trash = emptied.trash ++ moved)
      case Destination.DeckBottom => emptied.copy(deck = emptied.deck ++ moved)
  }
  val o = if moved.isEmpty then Outcome(updated) else Outcome(updated).emit(GameEvent.CardsMoved(owner, moved, from, to))
  o.map(checkDefeat).flatMap(continueAfter(_, rest))

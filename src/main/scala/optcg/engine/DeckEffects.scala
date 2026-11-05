package optcg.engine

import optcg.model.*

// Effects on a player's deck. The deck is a secret area (3-2-2): only effects look at it or
// change its order. Cards that are looked at stay in the deck while the player decides
// (11-3-2), so every card is always in exactly one zone. Cards moved together move one at a
// time (3-2-3), in the order their owner chooses (3-1-7).

// "Trash n cards from the top of your deck": as many as there are
def trashFromTop(state: GameState, player: PlayerId, n: Int): Outcome =
  val (trashed, rest) = state.players(player).deck.splitAt(n)
  if trashed.isEmpty then Outcome(state)
  else Outcome(updatePlayer(state, player)(p => p.copy(deck = rest, trash = p.trash ++ trashed)))
         .emit(GameEvent.TrashedFromDeck(player, trashed))

// Look at the top n cards (as many as there are). If some match `take`, the player picks which
// to add to their hand (up to take.count; choosing none is always allowed, 8-4-4-2). Then the
// rest are placed.
def startSearch(state: GameState, player: PlayerId, n: Int, take: Take, restTo: Placement, rest: Continuation): Outcome =
  val looked = state.players(player).deck.take(n)
  val lookedAt = if looked.isEmpty then Outcome(state) else Outcome(state).emit(GameEvent.LookedAtTop(player, looked.size))
  val candidates = looked.indices.toList.filter(i => take.where.forall(cardHolds(looked(i), _)))
  val max = take.count min candidates.size
  if max == 0 then lookedAt.flatMap(s => placeRemaining(s, player, looked, restTo, rest))
  else lookedAt.map(_.copy(pending = Some(Pending.Search(player, looked, candidates, max, Nil, restTo, rest))))

// The search answer: the chosen cards go from the top of the deck to the hand, revealed
// (11-2-1); the others stay on top, in their order, until they're placed
def finishSearch(state: GameState, p: Pending.Search, chosen: List[Int]): Outcome =
  val picked = chosen.map(p.looked)
  val remaining = p.looked.indices.toList.filterNot(chosen.contains).map(p.looked)
  val moved = updatePlayer(state, p.chooser)(pl =>
    pl.copy(deck = remaining ++ pl.deck.drop(p.looked.size), hand = pl.hand ++ picked))
  val revealed = if picked.isEmpty then Outcome(moved) else Outcome(moved).emit(GameEvent.RevealedToHand(p.chooser, picked))
  revealed.map(checkDefeat).flatMap(s => if isOver(s) then Outcome(s) else placeRemaining(s, p.chooser, remaining, p.restTo, p.rest))

// Place the `remaining` cards, which are on top of the deck. Trash: all at once (the trash is
// open, 3-1-5). Bottom / Top: one at a time in the owner's order, unless the order can't matter.
def placeRemaining(state: GameState, player: PlayerId, remaining: List[Card], to: Placement, rest: Continuation): Outcome =
  to match
    case Placement.Trash =>
      trashFromTop(state, player, remaining.size).map(checkDefeat).flatMap(continueAfter(_, rest))
    case Placement.Bottom | Placement.Top =>
      if orderMatters(remaining) then Outcome(state.copy(pending = Some(Pending.PlaceCards(player, remaining, Nil, to, rest))))
      else finishPlacing(state, player, remaining, Nil, to, rest)

// Put remaining(index) in its spot next. Each card placed at the bottom goes under the ones
// placed before it, so the last one placed ends at the very bottom; at the top, the last one
// placed ends on top.
def placeNext(state: GameState, p: Pending.PlaceCards, index: Int): Outcome =
  val card = p.remaining(index)
  val remaining = p.remaining.patch(index, Nil, 1)
  val placed = p.placed :+ card
  val laidOut = relayout(state, p.chooser, p.remaining, p.placed, remaining, placed, p.to)
  if orderMatters(remaining) then Outcome(laidOut.copy(pending = Some(p.copy(remaining = remaining, placed = placed))))
  else finishPlacing(laidOut, p.chooser, remaining, placed, p.to, p.rest)

// The order of the rest doesn't matter (one card left, or all identical): place them as they are
def finishPlacing(state: GameState, player: PlayerId, remaining: List[Card], placed: List[Card], to: Placement, rest: Continuation): Outcome =
  val allPlaced = placed ++ remaining
  val laidOut = relayout(state, player, remaining, placed, Nil, allPlaced, to)
  val o = if allPlaced.isEmpty then Outcome(laidOut) else Outcome(laidOut).emit(GameEvent.PlacedOnDeck(player, allPlaced.size, to))
  o.flatMap(continueAfter(_, rest))

// The deck while placing: the cards still to place stay on top; placed cards are already in
// their spot (Top: under the undecided ones, last placed first; Bottom: at the end, in order)
def relayout(state: GameState, player: PlayerId, oldRemaining: List[Card], oldPlaced: List[Card],
             remaining: List[Card], placed: List[Card], to: Placement): GameState =
  updatePlayer(state, player) { p =>
    val middle = to match
      case Placement.Top    => p.deck.drop(oldRemaining.size + oldPlaced.size)
      case Placement.Bottom => p.deck.drop(oldRemaining.size).dropRight(oldPlaced.size)
      case Placement.Trash  => p.deck.drop(oldRemaining.size) // not used: the trash has no order to choose
    val deck = to match
      case Placement.Top    => remaining ++ placed.reverse ++ middle
      case Placement.Bottom => remaining ++ middle ++ placed
      case Placement.Trash  => remaining ++ middle
    p.copy(deck = deck)
  }

// After a deck effect: the rest of the effect, unless the game is over
def continueAfter(state: GameState, rest: Continuation): Outcome =
  if isOver(state) then Outcome(state) else resolveList(state, rest)

// Does the order of these cards matter? Identical cards can't be told apart.
def orderMatters(cards: List[Card]): Boolean = cards.distinct.size > 1

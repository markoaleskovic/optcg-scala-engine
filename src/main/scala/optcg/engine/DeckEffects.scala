package optcg.engine

import optcg.model.*

// Effects on a player's deck. The deck is a secret area (3-2-2): only effects look at it or
// change its order. Cards that are looked at stay in the deck while the player decides
// (11-3-2), so every card is always in exactly one zone. Cards moved together move one at a
// time (3-2-3), in the order their owner chooses (3-1-7).

// "Trash n cards from the top of your deck": as many as there are
private[optcg] def trashFromTop(state: GameState, player: PlayerId, n: Int): Outcome =
  val (trashed, rest) = state.players(player).deck.splitAt(n)
  if trashed.isEmpty then Outcome(state)
  else Outcome(updatePlayer(state, player)(p => p.copy(deck = rest, trash = p.trash ++ trashed)))
         .emit(GameEvent.TrashedFromDeck(player, trashed))

// Look at the top n cards (as many as there are). The player picks which matching cards to add to
// their hand (up to take.count; choosing none is always allowed, 8-4-4-2). Then the rest are
// placed. Asked whenever cards were looked at, even if none match (then only "Done"): whether any
// match is secret, and a skipped question would tell the other player (C10).
private[optcg] def startSearch(state: GameState, player: PlayerId, n: Int, take: Take, restTo: Placement, rest: Continuation): Outcome =
  val looked = state.players(player).deck.take(n)
  val lookedAt = if looked.isEmpty then Outcome(state) else Outcome(state).emit(GameEvent.LookedAtTop(player, looked.size))
  val candidates = looked.indices.toList.filter(i => take.where.forall(cardHolds(looked(i), _)))
  val max = take.count min candidates.size
  if looked.isEmpty then resolveList(state, rest) // an empty deck: nothing to look at, and both players know it
  else lookedAt.map(asking(_, player, Question.Search(looked, Selection(candidates, 0, max), restTo), rest))

// The search answer: the chosen cards go from the top of the deck to the hand, revealed
// (11-2-1); the others stay on top, in their order, until they're placed
private[optcg] def finishSearch(state: GameState, player: PlayerId, q: Question.Search, chosen: List[Int], rest: Continuation): Outcome =
  val picked = chosen.map(q.looked)
  val remaining = q.looked.indices.toList.filterNot(chosen.contains).map(q.looked)
  val moved = updatePlayer(state, player)(pl =>
    pl.copy(deck = remaining ++ pl.deck.drop(q.looked.size), hand = pl.hand ++ picked))
  val revealed = if picked.isEmpty then Outcome(moved) else Outcome(moved).emit(GameEvent.RevealedToHand(player, picked))
  revealed.map(checkDefeat).flatMap(s => if isOver(s) then Outcome(s) else placeRemaining(s, player, remaining, q.restTo, rest))

// Place the `remaining` cards, which are on top of the deck. Trash: all at once (the trash is
// open, 3-1-5). Bottom / Top: one at a time in the owner's order, while 2 or more are left. Even
// identical cards are asked about: skipping would tell the other player they're identical (C10).
private[optcg] def placeRemaining(state: GameState, player: PlayerId, remaining: List[Card], to: Placement, rest: Continuation): Outcome =
  to match
    case Placement.Trash =>
      trashFromTop(state, player, remaining.size).map(checkDefeat).flatMap(resolveList(_, rest))
    case Placement.Bottom | Placement.Top =>
      if remaining.size > 1 then ask(state, player, Question.PlaceCards(remaining, Nil, to), rest)
      else finishPlacing(state, player, remaining, Nil, to, rest)

// Put remaining(index) in its spot next. Each card placed at the bottom goes under the ones
// placed before it, so the last one placed ends at the very bottom; at the top, the last one
// placed ends on top.
private[optcg] def placeNext(state: GameState, player: PlayerId, q: Question.PlaceCards, index: Int, rest: Continuation): Outcome =
  val card = q.remaining(index)
  val remaining = q.remaining.patch(index, Nil, 1)
  val placed = q.placed :+ card
  val laidOut = relayout(state, player, q.remaining, q.placed, remaining, placed, q.to)
  if remaining.size > 1 then ask(laidOut, player, q.copy(remaining = remaining, placed = placed), rest)
  else finishPlacing(laidOut, player, remaining, placed, q.to, rest)

// One card or none left: place it as it is
private[optcg] def finishPlacing(state: GameState, player: PlayerId, remaining: List[Card], placed: List[Card], to: Placement, rest: Continuation): Outcome =
  val allPlaced = placed ++ remaining
  val laidOut = relayout(state, player, remaining, placed, Nil, allPlaced, to)
  val o = if allPlaced.isEmpty then Outcome(laidOut) else Outcome(laidOut).emit(GameEvent.PlacedOnDeck(player, allPlaced.size, to))
  o.flatMap(resolveList(_, rest))

// The deck while placing: the cards still to place stay on top; placed cards are already in
// their spot (Top: under the undecided ones, last placed first; Bottom: at the end, in order)
private[optcg] def relayout(state: GameState, player: PlayerId, oldRemaining: List[Card], oldPlaced: List[Card],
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


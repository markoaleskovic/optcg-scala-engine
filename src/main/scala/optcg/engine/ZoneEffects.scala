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

private[optcg] def zoneCards(state: GameState, owner: PlayerId, zone: Zone): List[Card] = zone match
  case Zone.Hand   => state.players(owner).hand
  case Zone.Trash  => state.players(owner).trash
  case Zone.NoArea => state.players(owner).resolving.toList
  case Zone.Life    => state.players(owner).lifeCards
  case Zone.DeckTop => state.players(owner).deck

// A secret zone (3-1-5): its owner chooses from it, and may choose nothing even if a card matches
// (8-4-4-2). The trash is open (3-5); the [Trigger] card in no area has been revealed (10-1-5-1).
private[optcg] def isSecret(zone: Zone): Boolean = zone match
  case Zone.Hand | Zone.Life | Zone.DeckTop => true
  case Zone.Trash | Zone.NoArea             => false

private[optcg] def startMove(state: GameState, controller: PlayerId, m: Effect.Move, rest: Continuation): Outcome =
  val owner = if m.whose == Side.Opponents then opponent(controller) else controller
  if m.from == Zone.Life || m.from == Zone.DeckTop then moveFromTop(state, controller, owner, m, rest)
  else chooseAndMove(state, controller, owner, m, rest)

// From the top of the Life area or the deck there's nothing to choose: the top cards go, one at a time
// (3-10-2, 3-2-3); "up to" asks before each one. Playing them isn't one of these moves.
private[optcg] def moveFromTop(state: GameState, controller: PlayerId, owner: PlayerId, m: Effect.Move, rest: Continuation): Outcome =
  val available = zoneCards(state, owner, m.from).size
  m.to match
    case Destination.Field(_) => resolveList(state, rest)
    case _ if m.upTo =>
      upToOneAtATime(state, controller, rest.source, m.count, available, m.copy(count = 1, upTo = false), k => m.copy(count = k))
    case to =>
      val k = m.count min available
      if k <= 0 then resolveList(state, rest)
      else
        val moved = zoneCards(state, owner, m.from).take(k)
        val taken = updatePlayer(state, owner)(p =>
          if m.from == Zone.Life then p.copy(life = p.life.drop(k)) else p.copy(deck = p.deck.drop(k)))
        val placed = updatePlayer(taken, owner)(placeMoved(_, to, moved))
        Outcome(placed).emit(GameEvent.CardsMoved(owner, moved, m.from, to)).map(checkDefeat).flatMap(resolveList(_, rest))

private[optcg] def chooseAndMove(state: GameState, controller: PlayerId, owner: PlayerId, m: Effect.Move, rest: Continuation): Outcome =
  val cards = zoneCards(state, owner, m.from)
  // only Character cards can be played to the field this way (a Stage from a [Trigger] uses PlayThis)
  val playable: Card => Boolean = m.to match
    case Destination.Field(_) => c => cardHolds(c, Predicate.OfCategory(Category.Character))
    case _                    => _ => true
  // in the hand a cost can be changed (2-7-6); in the trash or no area, cards have their printed values
  def matches(card: Card, p: Predicate) = if m.from == Zone.Hand then handCardHolds(state, owner, card, p) else cardHolds(card, p)
  val candidates = cards.indices.toList.filter(i => playable(cards(i)) && m.where.forall(matches(cards(i), _)))
  val max = m.count min candidates.size
  val secretByProperty = isSecret(m.from) && m.where.nonEmpty // 8-4-4-2
  val min = if m.upTo || secretByProperty then 0 else max
  val chooser = if isSecret(m.from) then owner else controller
  val sameZone = (m.from, m.to) match
    case (Zone.Hand, Destination.Hand) | (Zone.Trash, Destination.Trash) => true
    case _                                                            => false
  val question = Question.ChooseCards(owner, m.from, cards, Selection(candidates, min, max), m.to)
  // From a secret area (the hand) which cards match is secret, so its owner is asked whenever the
  // area has cards, even with nothing to choose (only "Done"), and never chosen for: a skipped
  // question would tell the other player (C10). From an open area a choice with nothing to choose,
  // or only one way to choose, is made at once.
  if sameZone then resolveList(state, rest)
  else if isSecret(m.from) then
    if cards.isEmpty then resolveList(state, rest) else ask(state, chooser, question, rest)
  else if max == 0 then resolveList(state, rest)
  else if forcedPick(cards, candidates, min, max) then finishMove(state, owner, m.from, m.to, cards, candidates.take(max), rest)
  else ask(state, chooser, question, rest)

// No real choice: every candidate must be taken, or all candidates are the same card (so which
// copy doesn't matter) and exactly that many must be taken. Same idea as canAutoPick. Only for
// open areas: in a secret one, making the choice by itself would give the cards away.
private[optcg] def forcedPick(cards: List[Card], candidates: List[Int], min: Int, max: Int): Boolean =
  min == candidates.size || (min == max && candidates.map(cards).distinct.size == 1)

// Move the chosen cards (indexes into `cards`, the zone as it was when the choice started)
private[optcg] def finishMove(state: GameState, owner: PlayerId, from: Zone, to: Destination, cards: List[Card],
               chosen: List[Int], rest: Continuation): Outcome =
  to match
    case Destination.Field(rested) =>
      playCards(state, owner, from, chosen.map(cards).collect { case c: Character => c }, rested, rest)
    case _ => moveAll(state, owner, from, to, cards, chosen, rest)

private[optcg] def moveAll(state: GameState, owner: PlayerId, from: Zone, to: Destination, cards: List[Card],
            chosen: List[Int], rest: Continuation): Outcome =
  val moved = chosen.map(cards)
  val left = cards.indices.toList.filterNot(chosen.contains).map(cards)
  val updated = updatePlayer(state, owner) { p =>
    val emptied = from match
      case Zone.Hand    => p.copy(hand = left)
      case Zone.Trash   => p.copy(trash = left)
      case Zone.NoArea  => p.copy(resolving = left.headOption)
      case Zone.Life | Zone.DeckTop => p // never chosen from (moveFromTop)
    placeMoved(emptied, to, moved)
  }
  val o = if moved.isEmpty then Outcome(updated) else Outcome(updated).emit(GameEvent.CardsMoved(owner, moved, from, to))
  o.map(checkDefeat).flatMap(resolveList(_, rest))

// Put cards that left their zone where a move sends them: the hand, the trash (on top, 3-5-2), the
// bottom of the deck in the order given, or the top of the Life area one at a time (so the last one
// ends on top). The Field isn't here: cards are played one by one by playCards.
private[optcg] def placeMoved(p: Player, to: Destination, moved: List[Card]): Player = to match
  case Destination.Hand           => p.copy(hand = p.hand ++ moved)
  case Destination.Trash          => p.copy(trash = p.trash ++ moved)
  case Destination.DeckBottom     => p.copy(deck = p.deck ++ moved)
  case Destination.LifeTop(faceUp) => p.copy(life = moved.reverse.map(InLife(_, faceUp)) ++ p.life)
  case Destination.Field(_)       => p

// Play the chosen Character cards one at a time, in the order chosen, without paying their cost.
// Each goes through placeCharacter, so [On Play] fires (10-2-6-1). On a full board the player
// first chooses which Character to trash (3-7-6-1); meanwhile the card stays in its zone, so every
// card is always in exactly one zone. That trash is rule processing, not a K.O. (3-7-6-1-1).
private[optcg] def playCards(state: GameState, owner: PlayerId, from: Zone, cards: List[Character], rested: Boolean,
              rest: Continuation): Outcome =
  if isOver(state) then Outcome(state)
  else cards match
    case Nil => resolveList(state, rest)
    case card :: more =>
      val board = state.players(owner).board
      if board.size < 5 then playOne(state, owner, from, card, rested, None).flatMap(playCards(_, owner, from, more, rested, rest))
      else ask(state, owner, Question.ChooseTrashToPlay(card, from, rested, board.map(c => CardRef.Char(c.instanceId)), more), rest)

// Take `card` out of its zone and play it, trashing `replacing` first if the board was full
private[optcg] def playOne(state: GameState, owner: PlayerId, from: Zone, card: Character, rested: Boolean,
            replacing: Option[InstanceId]): Outcome =
  val taken = updatePlayer(state, owner) { p =>
    from match
      case Zone.Hand   => p.copy(hand = removeFirst(p.hand, card))
      case Zone.Trash  => p.copy(trash = removeFirst(p.trash, card))
      case Zone.NoArea => p.copy(resolving = p.resolving.filterNot(_ == card))
      case Zone.Life | Zone.DeckTop => p // never played from (moveFromTop)
  }
  Outcome(taken).emit(GameEvent.CardsMoved(owner, List(card), from, Destination.Field(rested)))
    .flatMap(placeCharacter(_, owner, card, replacing, rested))

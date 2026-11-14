package optcg.model

// A question the engine is waiting on, during the resolution of an effect (8-4-4). Kept in
// GameState so the game can stop mid-effect and continue on the next step. Data only, like
// everything else in the state, so equality, printing and replays keep working.

// The rest of an effect still to run after the answer: who controls it, the card it comes from,
// and the effects left, in order (8-3-1-1, "from the text closest to the top")
case class Continuation(controller: PlayerId, source: CardRef, remaining: List[Effect]):
  // Then the rest of an outer effect. It joins this list when it's the same controller's, from the same
  // card; otherwise it stays its own (Effect.Resume), so it still resolves as its controller's, with
  // "this card" still its card (e.g. the rest of an effect after the damage it dealt was answered).
  def andThen(outer: Continuation): Continuation =
    if outer.remaining.isEmpty then this
    else if outer.controller == controller && outer.source == source then copy(remaining = remaining ++ outer.remaining)
    else copy(remaining = remaining :+ Effect.Resume(outer))

// "Choose between `min` and `max` of these", one at a time (8-4-4, 8-4-4-1), for any kind of thing:
// targets in play (A = Chosen) or cards in a zone (A = index). `chosen` so far, in the order picked.
// An open question is never full: it completes the moment it reaches `max` (pendingStep). It's only
// asked with `max` 0 from a secret area, where it offers just "Done" (asking anyway hides whether
// any card matched, C10). So every candidate not chosen yet is an option.
case class Selection[A](candidates: List[A], min: Int, max: Int, chosen: List[A] = Nil):
  def options: List[A] = candidates.filterNot(chosen.contains)
  def pick(a: A): Option[Selection[A]] = Option.when(options.contains(a))(copy(chosen = chosen :+ a))
  def full: Boolean    = chosen.size == max // nothing left to decide: the answer is complete
  def canStop: Boolean = chosen.size >= min

// `decider` must answer `question`; then the effect goes on with `rest`
case class Pending(decider: PlayerId, question: Question, rest: Continuation):
  // The rest of an outer effect after the current one finishes (used when an effect inside it pauses)
  def andThen(outer: Continuation): Pending = copy(rest = rest.andThen(outer))

enum Question:
  // "you may ..." (8-1-2): Yes runs `effect` then the rest, No runs only the rest. `once`: a
  // [Once Per Turn] ability that only counts as used when the answer is Yes (10-2-13)
  case YesNo(effect: Effect, once: Option[OnceKey] = None)
  // choose targets for `effect` (8-4-4); then `effect` applies to them, in the order picked
  case ChooseTargets(sel: Selection[Chosen], effect: TargetedEffect)
  // which of the decider's simultaneous triggers resolves next (the front group of the queue).
  // Asked between effects, never inside one, so its `rest` stays empty.
  case OrderTriggers(options: List[Trigger])
  // a search: `looked` are the top cards of the deck, still in the deck (11-3-2); `sel` picks
  // indexes into them (min 0: choosing none is always allowed, 8-4-4-2); then the rest are placed
  case Search(looked: List[Card], sel: Selection[Int], restTo: Placement)
  // the order the remaining cards go to the bottom or top of the deck, one at a time (3-1-7,
  // 3-2-3). `remaining` are still on top of the deck; `placed` are already in their new spot.
  case PlaceCards(remaining: List[Card], placed: List[Card], to: Placement)
  // choose cards in the `owner`'s zone (`sel` picks indexes into `cards`, the zone as it is now);
  // then they move to `to` in the order chosen
  case ChooseCards(owner: PlayerId, from: Zone, cards: List[Card], sel: Selection[Int], to: Destination)
  // the decider's board is full and they're playing `card` (still in its zone `from`): which of
  // their Characters (`candidates`, their whole board) to trash first (3-7-6-1). `toPlay` are the
  // chosen cards still to play after it.
  case ChooseTrashToPlay(card: Character, from: Zone, rested: Boolean, candidates: List[CardRef], toPlay: List[Character])
  // DON!! −X: `remaining` DON!! still to return; `options` are where the decider has DON!! (8-3-1-6)
  case ReturnDon(remaining: Int, options: List[DonSource])
  // damage reached `card`, the decider's top life card. Yes (only if it has a [Trigger]): reveal it
  // and activate the [Trigger] instead of taking it (10-1-5-1); No: add it to the hand unrevealed
  // (10-1-5-2). Asked for every life card, with a [Trigger] or not, so the pause alone doesn't tell
  // the other player the card has one (C10). Damage processing is paused (8-6-2-1): `remaining`
  // more life cards follow. The card stays on top of life until the answer.
  case LifeCard(card: Card, remaining: Int)
  // looking at the top Life cards of `owner` (3-10-3): each of `remaining` goes to the top or the bottom
  // of their Life, one at a time; `top` and `bottom` are placed already. The cards stay in the Life area
  // meanwhile (11-3-2), and keep their side, face-up or face-down.
  case ArrangeLife(owner: PlayerId, remaining: List[InLife], top: List[InLife], bottom: List[InLife])
  // one of `options` (Effect.ChooseOne): it then resolves for the effect's controller, before the rest
  case ChooseOption(options: List[ChoiceOption])

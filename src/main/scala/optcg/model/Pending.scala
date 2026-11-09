package optcg.model

// A question the engine is waiting on, during the resolution of an effect (8-4-4). Kept in
// GameState so the game can stop mid-effect and continue on the next step. Data only, like
// everything else in the state, so equality, printing and replays keep working.

// The rest of an effect still to run after the answer: who controls it, the card it comes from,
// and the effects left, in order (8-3-1-1, "from the text closest to the top")
case class Continuation(controller: PlayerId, source: CardRef, remaining: List[Effect]):
  def andThen(more: List[Effect]): Continuation = copy(remaining = remaining ++ more)

enum Pending:
  // "you may ..." (8-1-2): Yes runs `effect` then the rest, No runs only the rest. `once`: a
  // [Once Per Turn] ability that only counts as used when the answer is Yes (10-2-13)
  case YesNo(chooser: PlayerId, effect: Effect, rest: Continuation, once: Option[OnceKey] = None)
  // choose targets for `effect`, one at a time (8-4-4): between `min` and `max` of `candidates`,
  // `chosen` so far in the order picked. Then `effect` applies to them and the rest runs.
  case ChooseTargets(chooser: PlayerId, candidates: List[Chosen], min: Int, max: Int,
                     chosen: List[Chosen], effect: Effect, rest: Continuation)
  // which of the chooser's simultaneous triggers resolves next (the front group of the queue)
  case OrderTriggers(chooser: PlayerId, options: List[Trigger])
  // a search: `looked` are the top cards of the chooser's deck, still in the deck (11-3-2);
  // pick up to `max` of the `candidates` (indexes into `looked`), then the rest are placed
  case Search(chooser: PlayerId, looked: List[Card], candidates: List[Int], max: Int,
              chosen: List[Int], restTo: Placement, rest: Continuation)
  // the order the remaining cards go to the bottom or top of the deck, one at a time (3-1-7,
  // 3-2-3). `remaining` are still on top of the deck; `placed` are already in their new spot.
  case PlaceCards(chooser: PlayerId, remaining: List[Card], placed: List[Card], to: Placement, rest: Continuation)
  // choose between `min` and `max` of `candidates` (indexes into `cards`, the `owner`'s zone as it
  // is now), one at a time; then they move to `to` in the order chosen
  case ChooseCards(chooser: PlayerId, owner: PlayerId, from: Zone, cards: List[Card], candidates: List[Int],
                   min: Int, max: Int, chosen: List[Int], to: Destination, rest: Continuation)
  // the chooser's board is full and they're playing `card` (still in its zone `from`): which of
  // their Characters (`candidates`, their whole board) to trash first (3-7-6-1). `toPlay` are the
  // chosen cards still to play after it.
  case ChooseTrashToPlay(chooser: PlayerId, card: Character, from: Zone, rested: Boolean,
                         candidates: List[String], toPlay: List[Character], rest: Continuation)
  // DON!! −X: `remaining` DON!! still to return; `options` are where the chooser has DON!! (8-3-1-6)
  case ReturnDon(chooser: PlayerId, remaining: Int, options: List[DonSource], rest: Continuation)
  // damage reached `card`, the chooser's top life card, which has a [Trigger] (`effect`). Yes:
  // reveal it and activate the [Trigger] instead of taking it (10-1-5-1); No: add it to the hand
  // unrevealed (10-1-5-2). Damage processing is paused (8-6-2-1): `remaining` more life cards
  // follow. The card stays on top of life until the answer.
  case LifeTrigger(chooser: PlayerId, card: Card, effect: Effect, remaining: Int, rest: Continuation)

  // The player who must answer (any pending kind)
  def decider: PlayerId = this match
    case YesNo(chooser, _, _, _)                 => chooser
    case ChooseTargets(chooser, _, _, _, _, _, _) => chooser
    case OrderTriggers(chooser, _)               => chooser
    case Search(chooser, _, _, _, _, _, _)        => chooser
    case PlaceCards(chooser, _, _, _, _)          => chooser
    case ChooseCards(chooser, _, _, _, _, _, _, _, _, _) => chooser
    case ChooseTrashToPlay(chooser, _, _, _, _, _, _)   => chooser
    case ReturnDon(chooser, _, _, _)                    => chooser
    case LifeTrigger(chooser, _, _, _, _)               => chooser

  // Effects left after the current one finishes (used when an effect inside All pauses)
  def andThen(more: List[Effect]): Pending = this match
    case p: YesNo                => p.copy(rest = p.rest.andThen(more))
    case p: ChooseTargets        => p.copy(rest = p.rest.andThen(more))
    case p: OrderTriggers        => p // asked between effects, never inside one
    case p: Search               => p.copy(rest = p.rest.andThen(more))
    case p: PlaceCards           => p.copy(rest = p.rest.andThen(more))
    case p: ChooseCards          => p.copy(rest = p.rest.andThen(more))
    case p: ChooseTrashToPlay    => p.copy(rest = p.rest.andThen(more))
    case p: ReturnDon            => p.copy(rest = p.rest.andThen(more))
    case p: LifeTrigger          => p.copy(rest = p.rest.andThen(more))

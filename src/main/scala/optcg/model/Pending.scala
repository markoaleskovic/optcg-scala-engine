package optcg.model

// A question the engine is waiting on, during the resolution of an effect (8-4-4). Kept in
// GameState so the game can stop mid-effect and continue on the next step. Data only, like
// everything else in the state, so equality, printing and replays keep working.

// The rest of an effect still to run after the answer: who controls it, the card it comes from,
// and the effects left, in order (8-3-1-1, "from the text closest to the top")
case class Continuation(controller: PlayerId, source: CardRef, remaining: List[Effect]):
  def andThen(more: List[Effect]): Continuation = copy(remaining = remaining ++ more)

enum Pending:
  // "you may ..." (8-1-2): Yes runs `effect` then the rest, No runs only the rest
  case YesNo(chooser: PlayerId, effect: Effect, rest: Continuation)
  // choose targets for `effect`, one at a time (8-4-4): between `min` and `max` of `candidates`,
  // `chosen` so far in the order picked. Then `effect` applies to them and the rest runs.
  case ChooseTargets(chooser: PlayerId, candidates: List[Chosen], min: Int, max: Int,
                     chosen: List[Chosen], effect: Effect, rest: Continuation)
  // which of the chooser's simultaneous triggers resolves next (the front group of the queue)
  case OrderTriggers(chooser: PlayerId, options: List[Trigger])

  // The player who must answer (any pending kind)
  def decider: PlayerId = this match
    case YesNo(chooser, _, _)                    => chooser
    case ChooseTargets(chooser, _, _, _, _, _, _) => chooser
    case OrderTriggers(chooser, _)               => chooser

  // Effects left after the current one finishes (used when an effect inside All pauses)
  def andThen(more: List[Effect]): Pending = this match
    case YesNo(c, e, rest)       => YesNo(c, e, rest.andThen(more))
    case p: ChooseTargets        => p.copy(rest = p.rest.andThen(more))
    case p: OrderTriggers        => p // asked between effects, never inside one

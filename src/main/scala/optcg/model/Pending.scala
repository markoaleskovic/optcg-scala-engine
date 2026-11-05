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

  // The player who must answer (any pending kind)
  def decider: PlayerId = this match
    case YesNo(chooser, _, _) => chooser

  // Effects left after the current one finishes (used when an effect inside All pauses)
  def andThen(more: List[Effect]): Pending = this match
    case YesNo(c, e, rest) => YesNo(c, e, rest.andThen(more))

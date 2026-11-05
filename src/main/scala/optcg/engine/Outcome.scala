package optcg.engine

import optcg.model.*

// A new state plus the events that happened while computing it, in order.
// This is the "Writer" pattern: a value with a log that gets combined as steps are chained.
//
//   placeCharacter(...)              : Outcome   (state + CharacterPlayed)
//   o.flatMap(s => drawCards(s, …))  : Outcome   (both states chained, both event lists joined)
//   o.map(checkDefeat)               : Outcome   (state changed, events kept)
//
// map and flatMap also make Outcome usable in a for-comprehension.
case class Outcome(state: GameState, events: List[GameEvent] = Nil):

  // Change the state with a function that emits nothing; events are kept
  def map(f: GameState => GameState): Outcome = copy(state = f(state))

  // Chain a step that emits its own events; they go after ours
  def flatMap(f: GameState => Outcome): Outcome =
    val next = f(state)
    Outcome(next.state, events ++ next.events)

  def emit(more: GameEvent*): Outcome = copy(events = events ++ more)

object Outcome:
  // Lifts an existing GameState-returning handler, for actions that emit no events yet
  extension (result: Either[GameError, GameState])
    def noEvents: Either[GameError, Outcome] = result.map(Outcome(_))

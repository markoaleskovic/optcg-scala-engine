package optcg.engine

import optcg.model.*

// Auto effects (8-1-3-1): events -> triggers -> queue -> activate and resolve.
//
// Order (8-6): triggers found in one batch of events are queued with the turn player's first.
// The queue is first in, first out, and triggers caused while resolving go to the back. That
// gives both 8-6-1 (the non-turn player's pending effect resolves before the turn player's
// newly triggered one) and 8-6-1-1 (A, B pending; A triggers C; C comes after B).
// Known deviation until 4d: a player's simultaneous triggers come in a fixed order (leader
// first, then board order) instead of the order that player chooses.

// The abilities that a batch of events triggers, turn player's first (8-6-1)
def collectTriggers(state: GameState, events: List[GameEvent]): List[Trigger] =
  val found = events.flatMap {
    case GameEvent.CharacterPlayed(owner, id) =>
      state.players(owner).board.find(_.instanceId == id).toList.flatMap { c =>
        c.card.abilities.filter(_.timing == Timing.OnPlay).map(Trigger(owner, CardRef.Char(id), _))
      }
    case GameEvent.CardsDrawn(_, _) => Nil
  }
  // sortBy is stable, so each player's triggers keep the order they were found in
  found.sortBy(t => if t.controller == state.turn then 0 else 1)

def enqueue(state: GameState, events: List[GameEvent]): GameState =
  collectTriggers(state, events) match
    case Nil      => state
    case triggers => state.copy(queue = state.queue ++ triggers)

// Queue the triggers caused by `o`'s events, then activate and resolve until the queue is
// empty. Every event (the original ones and those from resolving) is returned in order.
def resolveTriggers(o: Outcome): Outcome =
  @annotation.tailrec
  def drain(state: GameState, events: List[GameEvent]): Outcome =
    if isOver(state) then Outcome(state.copy(queue = Nil), events) // nothing resolves after the game ends
    else state.queue match
      case Nil => Outcome(state, events)
      case t :: rest =>
        val resolved = activate(state.copy(queue = rest), t)
        drain(enqueue(resolved.state, resolved.events), events ++ resolved.events)
  drain(enqueue(o.state, o.events), o.events)

// 8-4-1: an auto effect activates only if its source is still in play (8-1-3-1-3)
// and its conditions are met (8-4-1-1); then it resolves.
def activate(state: GameState, t: Trigger): Outcome =
  val sourceInPlay = t.source match
    case CardRef.Leader   => true
    case CardRef.Char(id) => state.players(t.controller).board.exists(_.instanceId == id)
  if sourceInPlay && conditionMet(state, t.ability.condition) then resolve(state, t.controller, t.ability.effect)
  else Outcome(state)

def conditionMet(state: GameState, condition: Condition): Boolean = condition match
  case Condition.Always => true

// Carry out an effect for `controller`. Rule processing is immediate (9-1-2): defeat is
// checked after every part of an effect, and the rest doesn't happen once the game is over.
def resolve(state: GameState, controller: PlayerId, effect: Effect): Outcome = effect match
  case Effect.Draw(n) => drawCards(state, controller, n).map(checkDefeat)
  case Effect.All(effects) =>
    effects.foldLeft(Outcome(state)) { (o, e) =>
      if isOver(o.state) then o else o.flatMap(resolve(_, controller, e))
    }

// Draw up to n cards: as many as the deck has (8-1-2, "to the extent possible")
def drawCards(state: GameState, player: PlayerId, n: Int): Outcome =
  val (drawn, rest) = draw(state.players(player).deck, n)
  if drawn.isEmpty then Outcome(state)
  else Outcome(updatePlayer(state, player)(p => p.copy(hand = p.hand ++ drawn, deck = rest)))
         .emit(GameEvent.CardsDrawn(player, drawn.size))

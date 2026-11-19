package optcg.engine

import optcg.model.*

// Damage to a Leader, one life card at a time (7-1-4-1-1-2, 7-1-4-1-1-3, 4-6-2), with [Trigger]
// (10-1-5):
// - every life card stops damage processing with a question for its owner (8-6-2-1), with a
//   [Trigger] or not, so the pause doesn't give the card away (C10)
//   - Yes (only with a [Trigger]): the card is revealed and leaves the life area for no area (10-1-5-3); its [Trigger]
//     resolves for its owner; then it's trashed, and the remaining damage continues
//   - No: it goes to the hand unrevealed (10-1-5-2), and the damage continues
// - [Banish] trashes the card and never asks (10-1-3-1)
// Auto effects that become due meanwhile wait in the queue until all damage is done (8-6-2): the
// queue never resolves while a decision is pending.
// Damage is resumable because the rest of it is an internal effect, ContinueDamage, in the
// [Trigger]'s continuation, the same way costs run before an effect (`Effect.WithCost`).

// Move up to `n` life cards of `player`, then run `rest`. An empty life area moves nothing more:
// the 0-life win was already decided when damage was determined (7-1-4-1-1-1).
private[optcg] def takeLife(state: GameState, player: PlayerId, n: Int, banish: Boolean, rest: Continuation): Outcome =
  state.players(player).life match
    case top :: others if n > 0 =>
      if !banish then ask(state, player, Question.LifeCard(top.card, n - 1), rest)
      else
        val moved = updatePlayer(state, player)(p => p.copy(life = others, trash = p.trash :+ top.card))
        Outcome(moved).emit(GameEvent.LeaderDamaged(player, 1, banished = true))
          .flatMap(takeLife(_, player, n - 1, banish, rest))
    case _ => resolveList(state, rest)

// Yes: reveal the top life card, put it in no area, resolve its [Trigger], trash it, continue
private[optcg] def activateLifeTrigger(state: GameState, player: PlayerId, q: Question.LifeCard, effect: Effect, rest: Continuation): Outcome =
  val revealed = updatePlayer(state, player)(p => p.copy(life = p.life.drop(1), resolving = Some(q.card)))
  // the effect's source: a fresh instance id, like an Event's (nothing in play is "this card")
  val (id, withId) = mintInstanceId(revealed)
  val steps = List(effect, Effect.TrashTriggerCard, Effect.ContinueDamage(q.remaining)) ++ rest.remaining
  Outcome(withId).emit(GameEvent.TriggerRevealed(player, q.card))
    .flatMap(resolveList(_, Continuation(player, CardRef.Char(id), steps)))

// No: the card goes to the hand without being revealed, and the damage continues
private[optcg] def declineLifeTrigger(state: GameState, player: PlayerId, q: Question.LifeCard, rest: Continuation): Outcome =
  val taken = updatePlayer(state, player)(p => p.copy(life = p.life.drop(1), hand = p.hand :+ q.card))
  Outcome(taken).emit(GameEvent.LeaderDamaged(player, 1, banished = false))
    .flatMap(takeLife(_, player, q.remaining, banish = false, rest))

// Looking at Life (3-10-3): place one of the cards looked at on top of the ones placed on top so far, or
// under the ones placed at the bottom. Once all are placed, the Life area becomes: the top ones (the
// last placed on top), the cards that weren't looked at, the bottom ones (the last placed at the bottom).
// Each keeps its side.
private[optcg] def arrangeLife(state: GameState, decider: PlayerId, q: Question.ArrangeLife, index: Int, onTop: Boolean,
                rest: Continuation): Outcome =
  val card = q.remaining(index)
  val next = q.copy(remaining = q.remaining.patch(index, Nil, 1),
                    top = if onTop then card :: q.top else q.top, bottom = if onTop then q.bottom else q.bottom :+ card)
  if next.remaining.nonEmpty then ask(state, decider, next, rest)
  else
    val looked = next.top.size + next.bottom.size
    val arranged = updatePlayer(state, q.owner)(p => p.copy(life = next.top ++ p.life.drop(looked) ++ next.bottom))
    Outcome(arranged).emit(GameEvent.LifeArranged(q.owner, next.top.size, next.bottom.size)).flatMap(resolveList(_, rest))

// After the [Trigger]: its card goes to the trash, unless its effect already moved it (10-1-5-3)
private[optcg] def trashTriggerCard(state: GameState, player: PlayerId): Outcome =
  state.players(player).resolving match
    case None       => Outcome(state)
    case Some(card) =>
      Outcome(updatePlayer(state, player)(p => p.copy(resolving = None, trash = p.trash :+ card)))
        .emit(GameEvent.TriggerCardTrashed(player, card))

// "Play this card" (as a [Trigger]): the card in no area goes into play without paying, and so isn't
// trashed afterwards. A Character goes through playCards, so a full board asks which Character
// to trash first (3-7-6-1) and its [On Play] fires; a Stage replaces the one in the Stage area.
// The [On Play] waits until all damage is done (8-6-2), like any auto effect caused meanwhile.
private[optcg] def playTriggerCard(state: GameState, player: PlayerId, source: CardRef): Outcome =
  state.players(player).resolving match
    case Some(c: Character) => playCards(state, player, Zone.NoArea, List(c), rested = false, Continuation(player, source, Nil))
    case Some(s: Stage)     => placeStage(updatePlayer(state, player)(_.copy(resolving = None)), player, s)
    case _                  => Outcome(state) // an Event can't be played; nothing in no area: nothing to play

// "Activate this card's [Main] effect" (10-2-3-1-1) and "... [Counter] effect" (10-2-4-1-1): an
// Event's ability with that timing resolves from no area, without paying the Event's cost. Its own
// "You may [cost]:" still asks (withCost). It isn't card activation, which means using an Event from
// the hand (8-5-2), so no EventActivated. Each activates only its own timing (10-2-4-1-2).
private[optcg] def activateTriggerEvent(state: GameState, player: PlayerId, source: CardRef, timing: Timing): Outcome =
  state.players(player).resolving match
    case Some(e: Event) =>
      eventAbility(e, timing).fold(Outcome(state))(a =>
        withCost(state, player, source, None, AbilityNow.printed(a), OnceKey(player, source, 0)))
    case _ => Outcome(state)

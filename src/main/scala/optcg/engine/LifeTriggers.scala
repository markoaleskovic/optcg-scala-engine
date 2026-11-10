package optcg.engine

import optcg.model.*

// Damage to a Leader, one life card at a time (7-1-4-1-1-2, 7-1-4-1-1-3, 4-6-2), with [Trigger]
// (10-1-5):
// - a life card with a [Trigger] stops damage processing with a question for its owner (8-6-2-1)
//   - Yes: the card is revealed and leaves the life area for no area (10-1-5-3); its [Trigger]
//     resolves for its owner; then it's trashed, and the remaining damage continues
//   - No: it goes to the hand unrevealed (10-1-5-2), and the damage continues
// - [Banish] trashes the card and never asks (10-1-3-1)
// Auto effects that become due meanwhile wait in the queue until all damage is done (8-6-2): the
// queue never resolves while a decision is pending.
// Damage is resumable because the rest of it is an internal effect, ContinueDamage, in the
// [Trigger]'s continuation, the same way costs run before an effect (`Effect.Pay`).

def triggerOf(card: Card): Option[Effect] = card match
  case c: Character => c.trigger
  case e: Event     => e.trigger
  case s: Stage     => s.trigger
  case _: Leader    => None

// Move up to `n` life cards of `player`, then run `rest`. An empty life area moves nothing more:
// the 0-life win was already decided when damage was determined (7-1-4-1-1-1).
def takeLife(state: GameState, player: PlayerId, n: Int, banish: Boolean, rest: Continuation): Outcome =
  state.players(player).life match
    case top :: others if n > 0 =>
      triggerOf(top) match
        case Some(effect) if !banish =>
          Outcome(state.copy(pending = Some(Pending.LifeTrigger(player, top, effect, n - 1, rest))))
        case _ =>
          val moved = updatePlayer(state, player)(p =>
            if banish then p.copy(life = others, trash = p.trash :+ top)
            else p.copy(life = others, hand = p.hand :+ top))
          Outcome(moved).emit(GameEvent.LeaderDamaged(player, 1, banish))
            .flatMap(takeLife(_, player, n - 1, banish, rest))
    case _ => resolveList(state, rest)

// Yes: reveal the top life card, put it in no area, resolve its [Trigger], trash it, continue
def activateLifeTrigger(state: GameState, p: Pending.LifeTrigger): Outcome =
  val revealed = updatePlayer(state, p.chooser)(q => q.copy(life = q.life.drop(1), resolving = Some(p.card)))
  // the effect's source: a fresh instance id, like an Event's (nothing in play is "this card")
  val (id, withId) = mintInstanceId(revealed)
  val steps = List(p.effect, Effect.TrashTriggerCard, Effect.ContinueDamage(p.remaining)) ++ p.rest.remaining
  Outcome(withId).emit(GameEvent.TriggerRevealed(p.chooser, p.card))
    .flatMap(resolveList(_, Continuation(p.chooser, CardRef.Char(id), steps)))

// No: the card goes to the hand without being revealed, and the damage continues
def declineLifeTrigger(state: GameState, p: Pending.LifeTrigger): Outcome =
  val taken = updatePlayer(state, p.chooser)(q => q.copy(life = q.life.drop(1), hand = q.hand :+ p.card))
  Outcome(taken).emit(GameEvent.LeaderDamaged(p.chooser, 1, banished = false))
    .flatMap(takeLife(_, p.chooser, p.remaining, banish = false, p.rest))

// After the [Trigger]: its card goes to the trash, unless its effect already moved it (10-1-5-3)
def trashTriggerCard(state: GameState, player: PlayerId): Outcome =
  state.players(player).resolving match
    case None       => Outcome(state)
    case Some(card) =>
      Outcome(updatePlayer(state, player)(p => p.copy(resolving = None, trash = p.trash :+ card)))
        .emit(GameEvent.TriggerCardTrashed(player, card))

// "Play this card" (as a [Trigger]): the card in no area goes into play without paying, and so isn't
// trashed afterwards. A Character goes through playCards, so a full board asks which Character
// to trash first (3-7-6-1) and its [On Play] fires; a Stage replaces the one in the Stage area.
// The [On Play] waits until all damage is done (8-6-2), like any auto effect caused meanwhile.
def playTriggerCard(state: GameState, player: PlayerId, source: CardRef): Outcome =
  state.players(player).resolving match
    case Some(c: Character) => playCards(state, player, Zone.NoArea, List(c), rested = false, Continuation(player, source, Nil))
    case Some(s: Stage)     => placeStage(updatePlayer(state, player)(_.copy(resolving = None)), player, s)
    case _                  => Outcome(state) // an Event can't be played; nothing in no area: nothing to play

// "Activate this card's [Main] effect" (10-2-3-1-1): an Event's [Main] resolves from no area,
// without paying the Event's cost. Its own "You may [cost]:" still asks (withCost). It isn't card
// activation, which means using an Event from the hand (8-5-2), so no EventActivated.
def activateTriggerMain(state: GameState, player: PlayerId, source: CardRef): Outcome =
  state.players(player).resolving match
    case Some(e: Event) =>
      mainAbility(e).fold(Outcome(state))(a => withCost(state, player, source, None, a, OnceKey(player, source, 0)))
    case _ => Outcome(state)

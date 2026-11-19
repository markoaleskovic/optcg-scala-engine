package optcg.engine

import optcg.model.*

// Event cards (2-2-5): used from the hand, not played to an area.
// Activating one (2-7-3, 8-4-2): reveal it, rest active DON!! equal to its cost, trash it, then
// activate and resolve its effect. So the Event is already in the trash while its effect asks
// questions, and the hand and the 50-card count never hold a half-used card.
// [Main] (10-2-3-1): only the turn player, in the Main Phase, outside a battle (6-5-3-1).
// [Counter] (10-2-4-1, 7-1-3-1-2): only the defender, in the opponent's Counter Step, as often as they
// like alongside counter cards. Its effect resolves with the battle still open, so "during this
// battle" lasts until the End of the Battle, and if it removes the attacker there's no damage (7-1-3-1-3).
//
// The Event is listed when it can be paid for, even if its own "You may [cost]:" can't be: the card
// can still be used (card activation, 8-5); its effect just doesn't activate (8-3-1-3).

private[optcg] def eventAbility(e: Event, timing: Timing): Option[Ability] = e.abilities.find(_.timing == timing)
private[optcg] def mainAbility(e: Event): Option[Ability]    = eventAbility(e, Timing.Main)
private[optcg] def counterAbility(e: Event): Option[Ability] = eventAbility(e, Timing.Counter)

// Every Event activateEvent would accept for `timing`, checked without resolving its effect
private[optcg] def eventActions(state: GameState, player: PlayerId, timing: Timing): List[Action] =
  state.players(player).hand.map(_.id).distinct
    .filter(id => payEvent(state, player, id, timing).isRight).map(Action.ActivateEvent(_))

// The Event `cardId` with an ability for `timing`, paid for (2-7-3), or why not
private[optcg] def payEvent(state: GameState, player: PlayerId, cardId: String, timing: Timing): Either[GameError, (Event, GameState)] =
  val wrongKind = if timing == Timing.Counter then GameError.NotACounterEvent(cardId) else GameError.NotAMainEvent(cardId)
  payFromHand(state, player, cardId, wrongKind) { case e: Event if eventAbility(e, timing).isDefined => e }

// `player` uses the Event `cardId` from their hand for its `timing` ability: the turn player with
// [Main] (from mainStep), the defender with [Counter] in the Counter Step (from battleStep, 7-1-3-1-2)
private[optcg] def activateEvent(state: GameState, player: PlayerId, cardId: String, timing: Timing): Either[GameError, Outcome] =
  for
    (e, paidFor) <- payEvent(state, player, cardId, timing)
    ability      <- eventAbility(e, timing).toRight(GameError.NotAMainEvent(cardId)) // always there: payEvent checked it
  yield
    val paid = updatePlayer(paidFor, player)(q => q.copy(trash = q.trash :+ e))
    // The effect's source: a fresh instance id that no board holds, like a K.O.'d card's. Lookups
    // through it (DON!! given, "this card") find nothing, which is right for a card in the trash.
    val (id, withId) = mintInstanceId(paid)
    val ref = CardRef.Char(id)
    Outcome(withId).emit(GameEvent.EventActivated(player, e))
      .flatMap(withCost(_, player, ref, None, AbilityNow.printed(ability), OnceKey(player, ref, 0)))

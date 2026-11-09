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

def eventAbility(e: Event, timing: Timing): Option[Ability] = e.abilities.find(_.timing == timing)
def mainAbility(e: Event): Option[Ability]    = eventAbility(e, Timing.Main)
def counterAbility(e: Event): Option[Ability] = eventAbility(e, Timing.Counter)

// One ActivateEvent per Event in `p`'s hand that has an ability for `timing` and that `p` can pay for
def eventActions(p: Player, timing: Timing): List[Action] =
  p.hand.collect { case e: Event if eventAbility(e, timing).isDefined && e.cost <= p.activeDon => e.id }
    .distinct.map(Action.ActivateEvent(_))

// `player` uses the Event `cardId` from their hand for its `timing` ability: the turn player with
// [Main] (from mainStep), the defender with [Counter] in the Counter Step (from battleStep, 7-1-3-1-2)
def activateEvent(state: GameState, player: PlayerId, cardId: String, timing: Timing): Either[GameError, Outcome] =
  val p = state.players(player)
  val wrongKind = if timing == Timing.Counter then GameError.NotACounterEvent(cardId) else GameError.NotAMainEvent(cardId)
  for
    card    <- p.hand.find(_.id == cardId).toRight(GameError.CardNotInHand(cardId))
    event   <- (card match
                  case e: Event => eventAbility(e, timing).map(a => (e, a))
                  case _        => None
               ).toRight(wrongKind)
    (e, ability) = event
    _       <- Either.cond(e.cost <= p.activeDon, (), GameError.NotEnoughDon(e.cost, p.activeDon))
  yield
    val paid = updatePlayer(state, player)(q =>
      q.copy(hand = removeFirst(q.hand, e), activeDon = q.activeDon - e.cost, trash = q.trash :+ e))
    // The effect's source: a fresh instance id that no board holds, like a K.O.'d card's. Lookups
    // through it (DON!! given, "this card") find nothing, which is right for a card in the trash.
    val (id, withId) = mintInstanceId(paid)
    val ref = CardRef.Char(id)
    Outcome(withId).emit(GameEvent.EventActivated(player, e))
      .flatMap(withCost(_, player, ref, None, ability, OnceKey(player, ref, 0)))

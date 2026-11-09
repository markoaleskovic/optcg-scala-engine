package optcg.engine

import optcg.model.*

// Event cards (2-2-5): used from the hand, not played to an area.
// Activating one (2-7-3, 8-4-2): reveal it, rest active DON!! equal to its cost, trash it, then
// activate and resolve its effect. So the Event is already in the trash while its effect asks
// questions, and the hand and the 50-card count never hold a half-used card.
// [Main] (10-2-3-1): only the turn player, in the Main Phase, outside a battle (6-5-3-1).
//
// The Event is listed when it can be paid for, even if its own "You may [cost]:" can't be: the card
// can still be used (card activation, 8-5); its effect just doesn't activate (8-3-1-3).

def mainAbility(e: Event): Option[Ability] = e.abilities.find(_.timing == Timing.Main)

// One ActivateEvent per affordable [Main] Event in hand
def eventActions(active: Player): List[Action] =
  active.hand.collect { case e: Event if mainAbility(e).isDefined && e.cost <= active.activeDon => e.id }
    .distinct.map(Action.ActivateEvent(_))

def activateEvent(state: GameState, cardId: String): Either[GameError, Outcome] =
  val active = state.players(state.turn)
  for
    card    <- active.hand.find(_.id == cardId).toRight(GameError.CardNotInHand(cardId))
    event   <- (card match
                  case e: Event => mainAbility(e).map(a => (e, a))
                  case _        => None
               ).toRight(GameError.NotAMainEvent(cardId))
    (e, ability) = event
    _       <- Either.cond(e.cost <= active.activeDon, (), GameError.NotEnoughDon(e.cost, active.activeDon))
  yield
    val paid = updateActive(state)(p =>
      p.copy(hand = removeFirst(p.hand, e), activeDon = p.activeDon - e.cost, trash = p.trash :+ e))
    // The effect's source: a fresh instance id that no board holds, like a K.O.'d card's. Lookups
    // through it (DON!! given, "this card") find nothing, which is right for a card in the trash.
    val (id, withId) = mintInstanceId(paid)
    val ref = CardRef.Char(id)
    Outcome(withId).emit(GameEvent.EventActivated(state.turn, e))
      .flatMap(withCost(_, state.turn, ref, None, ability, OnceKey(state.turn, ref, 0)))

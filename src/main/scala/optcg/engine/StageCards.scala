package optcg.engine

import optcg.model.*

// Stage cards (2-2-6, 3-8). Playing one (2-7-4): reveal it, rest active DON!! equal to its cost,
// then play it to the Stage area, active (3-8-4). The area holds 1 Stage: a new one first trashes
// the old one (3-8-5-1), which is rule processing, not a K.O. Text on a Stage only works while it's
// in the Stage area (2-8-2): its abilities and permanent effects come from `cardsInPlay`.
// A Stage has no power (2-6-2), is never given DON!! (6-5-5-1), and can't attack or be attacked.

// One PlayStage per affordable Stage in hand. Always playable: replacing needs no choice.
def stageActions(active: Player): List[Action] =
  active.hand.collect { case s: Stage if s.cost <= active.activeDon => s.id }.distinct.map(Action.PlayStage(_))

def playStage(state: GameState, cardId: String): Either[GameError, Outcome] =
  val active = state.players(state.turn)
  for
    card  <- active.hand.find(_.id == cardId).toRight(GameError.CardNotInHand(cardId))
    stage <- (card match
                case s: Stage => Some(s)
                case _        => None
             ).toRight(GameError.NotAStage(cardId))
    _     <- Either.cond(stage.cost <= active.activeDon, (), GameError.NotEnoughDon(stage.cost, active.activeDon))
  yield
    val paid = updateActive(state)(p => p.copy(hand = removeFirst(p.hand, stage), activeDon = p.activeDon - stage.cost))
    placeStage(paid, state.turn, stage)

// Primitive: puts a Stage in the owner's Stage area, trashing the one already there. A fresh
// instance id makes it a new card (3-1-6), so its [Once Per Turn] uses start over (10-2-13-4).
// Emits StagePlayed, which [On Play] (10-2-6-1) listens for.
def placeStage(state: GameState, owner: PlayerId, card: Stage, rested: Boolean = false): Outcome =
  val (id, withId) = mintInstanceId(state)
  val old = withId.players(owner).stage
  val placed = updatePlayer(withId, owner)(p =>
    p.copy(stage = Some(StageInPlay(id, card, rested)), trash = p.trash ++ old.map(_.card)))
  Outcome(placed).emit(GameEvent.StagePlayed(owner, id, old.map(_.card)))

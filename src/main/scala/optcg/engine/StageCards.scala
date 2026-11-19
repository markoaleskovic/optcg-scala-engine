package optcg.engine

import optcg.model.*

// Stage cards (2-2-6, 3-8). Playing one (2-7-4): reveal it, rest active DON!! equal to its cost,
// then play it to the Stage area, active (3-8-4). The area holds 1 Stage: a new one first trashes
// the old one (3-8-5-1), which is rule processing, not a K.O. Text on a Stage only works while it's
// in the Stage area (2-8-2): its abilities and permanent effects come from `cardsInPlay`.
// A Stage has no power (2-6-2), is never given DON!! (6-5-5-1), and can't attack or be attacked.

// One PlayStage per Stage in hand that playStage accepts. Replacing the Stage there needs no choice.
private[optcg] def stageActions(state: GameState): List[Action] =
  state.players(state.turn).hand.map(_.id).distinct.filter(playStage(state, _).isRight).map(Action.PlayStage(_))

private[optcg] def playStage(state: GameState, cardId: String): Either[GameError, Outcome] =
  payFromHand(state, state.turn, cardId, GameError.NotAStage(cardId)) { case s: Stage => s }
    .map((stage, paid) => placeStage(paid, state.turn, stage))

// Primitive: puts a Stage in the owner's Stage area, trashing the one already there. A fresh
// instance id makes it a new card (3-1-6), so its [Once Per Turn] uses start over (10-2-13-4).
// Emits StagePlayed, which [On Play] (10-2-6-1) listens for.
private[optcg] def placeStage(state: GameState, owner: PlayerId, card: Stage, rested: Boolean = false): Outcome =
  val (id, withId) = mintInstanceId(state)
  val old = withId.players(owner).stage
  val placed = updatePlayer(withId, owner)(p =>
    p.copy(stage = Some(InPlay(id, card, rested)), trash = p.trash ++ old.map(_.card)))
  Outcome(placed).emit(GameEvent.StagePlayed(owner, id, old.map(_.card)))

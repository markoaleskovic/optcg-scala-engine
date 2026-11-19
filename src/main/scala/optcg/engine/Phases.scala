package optcg.engine

import optcg.model.*

// The turn structure (6-1). Refresh -> Draw -> DON!! -> Main runs in one call and stops in Main,
// waiting for the player. Each phase reports what it did as events.
private[optcg] def enterPhase(phase: Phase, state: GameState): Outcome = phase match
  case Phase.Refresh =>
    // 6-2-1: effects that last "until the start of your next turn" end first; then "at the start of
    // your turn" effects activate (6-2-2) from TurnStarted, and finishRefresh carries on
    val turn = state.turnCount + 1
    val started = expire(state.copy(turnCount = turn, phase = Phase.Refresh), { case Expiry.StartOfTurn(t) => t <= turn; case _ => false })
    Outcome(started).emit(GameEvent.TurnStarted(started.turn, turn))

  case Phase.Draw =>
    // the first player doesn't draw on their first turn (6-3-1). An empty deck can't get here:
    // checkDefeat ends the game as soon as a deck hits 0
    val drawn = if isFirstTurn(state) then Outcome(state) else drawCards(state, state.turn, 1)
    drawn.flatMap(enterPhase(Phase.Don, _))

  case Phase.Don =>
    val amount = if isFirstTurn(state) then 1 else 2
    val o = addDonFromDeck(state, state.turn, amount, rested = false)
    o.flatMap(enterPhase(Phase.Main, _))

  case Phase.Main =>
    // "at the start of the Main Phase" effects activate (6-5-1), then the player acts
    Outcome(state.copy(phase = Phase.Main)).emit(GameEvent.MainPhaseStarted(state.turn))

  case Phase.End =>
    // The End Phase starts (6-6). Its [End of Your Turn] / [End of Your Opponent's Turn] effects
    // (6-6-1-1) resolve in runUntilDecision, then proceed calls finishTurn.
    Outcome(state.copy(phase = Phase.End)).emit(GameEvent.EndPhase(state.turn))

// The rest of the Refresh Phase, after "at the start of your turn" effects: given DON!! go back to the
// cost area and every card in play is set active (6-2-3, 6-2-4); then the Draw Phase
// A card that "won't become active" (Restriction.BecomeActive) stays rested (1-3-3).
private[optcg] def finishRefresh(state: GameState): Outcome =
  val owner = state.turn
  val refreshed = allInPlay(state.players(owner)).foldLeft(state) { case (s, (ref, _)) =>
    val stays = cant(s, owner, ref, Restriction.BecomeActive)
    updatePlayer(s, owner)(updateInPlay(_, ref)(c => c.copy(rested = c.rested && stays, playedThisTurn = false, attachedDon = 0)))
  }
  enterPhase(Phase.Draw, updateActive(refreshed)(p => p.copy(activeDon = p.don)))

// The rest of the End Phase, after its auto effects resolved:
// effects that last "during this turn" end (6-6-1-2, 6-6-1-3), then the turn passes (6-6-1-4)
private[optcg] def finishTurn(state: GameState): Outcome =
  // [Once Per Turn] uses are per turn (10-2-13-1), so they're cleared here too
  val ended = expire(state, { case Expiry.EndOfTurn(t) => t <= state.turnCount; case _ => false })
  val nextPlayerState = ended.copy(turn = opponent(state.turn), usedOnce = Set.empty)
  enterPhase(Phase.Refresh, nextPlayerState)

// Turn 1 is always the first player's first turn: no draw (6-3-1), and 1 DON!! (6-4-1)
private[optcg] def isFirstTurn(state: GameState): Boolean = state.turnCount == 1

package optcg.engine

import optcg.model.*

// The turn structure (6-1). Refresh -> Draw -> DON!! -> Main runs in one call and stops in Main,
// waiting for the player. Each phase reports what it did as events.
def enterPhase(phase: Phase, state: GameState): Outcome = phase match
  case Phase.Refresh =>
    val started = state.copy(turnCount = state.turnCount + 1)
    // 6-2-3, 6-2-4: given DON!! go back to the cost area and every card in play is set active
    def refresh[C <: Card](c: InPlay[C]): InPlay[C] = c.copy(rested = false, playedThisTurn = false, attachedDon = 0)
    val refreshed = updateActive(started)(p =>
      p.copy(leader = refresh(p.leader), board = p.board.map(refresh), stage = p.stage.map(refresh), activeDon = p.don))
    Outcome(refreshed).emit(GameEvent.TurnStarted(refreshed.turn, refreshed.turnCount))
      .flatMap(enterPhase(Phase.Draw, _))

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
    Outcome(state.copy(phase = Phase.Main)) // wait for player actions

  case Phase.End =>
    // The End Phase starts (6-6). Its [End of Your Turn] / [End of Your Opponent's Turn] effects
    // (6-6-1-1) resolve in runUntilDecision, then proceed calls finishTurn.
    Outcome(state.copy(phase = Phase.End)).emit(GameEvent.EndPhase(state.turn))

// The rest of the End Phase, after its auto effects resolved:
// effects that last "during this turn" end (6-6-1-2, 6-6-1-3), then the turn passes (6-6-1-4)
def finishTurn(state: GameState): Outcome =
  // [Once Per Turn] uses are per turn (10-2-13-1), so they're cleared here too
  val nextPlayerState = expire(state, Duration.ThisTurn).copy(turn = opponent(state.turn), usedOnce = Set.empty)
  enterPhase(Phase.Refresh, nextPlayerState)

def updatePlayer(state: GameState, id: PlayerId)(f: Player => Player): GameState = 
  val updated = f(state.players(id))
  state.copy(players = state.players.updated(id, updated))

def updateActive(state: GameState)(f: Player => Player): GameState = 
  updatePlayer(state, state.turn)(f)

def updateOpponent(state: GameState)(f: Player => Player): GameState =
  updatePlayer(state, opponent(state.turn))(f)

// Turn 1 is always the first player's first turn: no draw (6-3-1), and 1 DON!! (6-4-1)
def isFirstTurn(state: GameState): Boolean = state.turnCount == 1

def opponent(id: PlayerId): PlayerId = id match
  case PlayerId.P1 => PlayerId.P2
  case PlayerId.P2 => PlayerId.P1



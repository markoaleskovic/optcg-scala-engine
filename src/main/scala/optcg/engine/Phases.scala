package optcg.engine

import optcg.model.*

// The turn structure (6-1). Refresh -> Draw -> DON!! -> Main runs in one call and stops in Main,
// waiting for the player. Each phase reports what it did as events.
def enterPhase(phase: Phase, state: GameState): Outcome = phase match
  case Phase.Refresh =>
    val started = state.copy(turnCount = state.turnCount + 1)
    val refreshed = updateActive(started) { p =>
      p.copy(
        board = p.board.map(c => c.copy(rested = false, playedThisTurn = false, attachedDon = 0)),
        activeDon = p.don,
        leaderRested = false,
        leaderDon = 0
      )
    }
    Outcome(refreshed).emit(GameEvent.TurnStarted(refreshed.turn, refreshed.turnCount))
      .flatMap(enterPhase(Phase.Draw, _))

  case Phase.Draw =>
    // the first player doesn't draw on their first turn (6-3-1). An empty deck can't get here:
    // checkDefeat ends the game as soon as a deck hits 0
    val drawn = if isFirstPlayerFirstTurn(state) then Outcome(state) else drawCards(state, state.turn, 1)
    drawn.flatMap(enterPhase(Phase.Don, _))

  case Phase.Don =>
    val amount = if isFirstTurn(state) then 1 else 2
    val before = state.players(state.turn).don
    val withDon = updateActive(state) { p =>
      val newDon = math.min(p.don + amount, p.leader.maxDon)
      p.copy(don = newDon, activeDon = newDon)
    }
    val added = withDon.players(state.turn).don - before
    val o = if added > 0 then Outcome(withDon).emit(GameEvent.DonAdded(state.turn, added)) else Outcome(withDon)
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

def isFirstPlayerFirstTurn(state: GameState): Boolean = state.turnCount == 1
// both expressions are the same but still for clarity becaues of draw and refresh phase
def isFirstTurn(state: GameState): Boolean =  state.turnCount == 1

def opponent(id: PlayerId): PlayerId = id match
  case PlayerId.P1 => PlayerId.P2
  case PlayerId.P2 => PlayerId.P1



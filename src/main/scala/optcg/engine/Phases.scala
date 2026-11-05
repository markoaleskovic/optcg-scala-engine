package optcg.engine

import optcg.model.*

def enterPhase(phase: Phase, state: GameState): GameState = phase match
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

    enterPhase(Phase.Draw, refreshed)
  
  case Phase.Draw =>
    if isFirstPlayerFirstTurn(state) then
      enterPhase(Phase.Don, state)
    else
      // An empty deck can't get here: checkDefeat ends the game as soon as a deck hits 0
      val drawn = updateActive(state) { p =>
        val (cards, rest) = draw(p.deck, 1)
        p.copy(hand = p.hand ++ cards, deck = rest)
      }
      enterPhase(Phase.Don, drawn)
    
  case Phase.Don =>
    val amount = if isFirstTurn(state) then 1 else 2
    val withDon = updateActive(state) { p =>
      val newDon = math.min(p.don + amount, p.leader.maxDon)
      p.copy(don = newDon, activeDon = newDon)
    }

    enterPhase(Phase.Main, withDon)
  
  case Phase.Main =>

    state.copy(phase = Phase.Main) //wait for player actions
  
  case Phase.End =>
    // The End Phase starts (6-6). Its [End of Your Turn] / [End of Your Opponent's Turn] effects
    // (6-6-1-1) resolve in runUntilDecision, then proceed calls finishTurn.
    state.copy(phase = Phase.End)

// The rest of the End Phase, after its auto effects resolved:
// effects that last "during this turn" end (6-6-1-2, 6-6-1-3), then the turn passes (6-6-1-4)
def finishTurn(state: GameState): GameState =
  val nextPlayerState = expire(state, Duration.ThisTurn).copy(turn = opponent(state.turn))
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



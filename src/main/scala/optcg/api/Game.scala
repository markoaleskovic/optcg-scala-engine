package optcg.api

import optcg.model.*
import optcg.engine.*

// The door to the engine for every client: a GUI, a bot, the stdio protocol (Phase 7). A client gets
// views and events and sends actions; it never sees the GameState. Like ValidDeck, the constructor is
// private: Game.start is the only way to get a Game and submit the only way to change one.
// `seq`: how many actions were accepted so far. A client sends the seq it last saw with its action,
// so an action meant for an earlier state (a retry, a double click) is refused, not applied to the
// new one, where an index like Pick(2) could mean another card.
final case class Game private (private[optcg] val state: GameState, seq: Int):

  // What `player` may see now, their legal actions included (C10)
  def view(player: PlayerId): PlayerView = viewFor(state, player)

  def result: Option[GameResult] = state.result

  // The player who must act now (the other one may only concede)
  def acting: PlayerId = actingPlayer(state)

  // `action` by `player`, if it's one of their legal actions now. Anything else is NotLegal with no
  // reason: the engine's reason could depend on the other player's secret cards.
  def submit(player: PlayerId, action: Action, seq: Int): Either[Rejected, Accepted] =
    if seq != this.seq then Left(Rejected.Stale(this.seq))
    else if !legalActionsFor(state, player).contains(action) then Left(Rejected.NotLegal)
    else stepWithEvents(state, action) match
      case Right(o) => Right(Accepted(Game(o.state, seq + 1), o.events))
      case Left(e)  => Left(Rejected.Broken(e))

object Game:
  // A new game, waiting for the flip winner to choose the turn order (5-2-1-4).
  // `cacheValues`: faster for many games in a row (see GameState.cacheValues).
  def start(deck1: ValidDeck, deck2: ValidDeck, seed: Long, cacheValues: Boolean = false): Game =
    Game(Setup.newGame(deck1, deck2, seed, cacheValues), 0)

// An accepted action: the game after it, and what happened, for both players (events hold nothing secret)
case class Accepted(game: Game, events: List[GameEvent])

enum Rejected:
  case Stale(seq: Int)      // the client's seq is out of date; this is the current one
  case NotLegal             // not one of the player's legal actions now
  case Broken(e: GameError) // listed as legal, but step refused it: an engine bug (legalActions and step disagree)

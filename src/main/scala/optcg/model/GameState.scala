package optcg.model

case class GameState (
  players: Map[PlayerId, Player],
  turn: PlayerId,
  phase: Phase,
  turnCount: Int,
  nextInstanceId: Int,
  result: Option[GameResult], // None = ongoing
  seed: Long,     // current PRNG state; only ever read/advanced through engine.withRng
  battle: Option[Battle] = None, // Some = a battle is waiting on the defender
  pregame: Option[Pregame] = None // Some = the game hasn't started yet
  )

// Counter power given to one of the defender's cards for the current battle (7-1-3-1-1)
case class Boost(target: CardRef, amount: Int)

case class Battle(attacker: CardRef, target: CardRef, boosts: List[Boost] = Nil)

// Decisions made before turn 1 (5-2-1-4 to 5-2-1-6)
enum Pregame:
  case ChooseOrder(chooser: PlayerId) // won the flip: picks going first or second
  case Mulligan(decider: PlayerId)    // may redraw once, first player decides first

import scala.util.Random

case class GameState (
  players: Map[PlayerId, Player],
  turn: PlayerId,
  phase: Phase,
  turnCount: Int,
  nextInstanceId: Int,
  result: Option[GameResult], // None = ongoing
  seed: Long     // this makes the engine deterministic
  )

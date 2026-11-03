package optcg.model

case class GameState (
  players: Map[PlayerId, Player],
  turn: PlayerId,
  phase: Phase,
  turnCount: Int,
  nextInstanceId: Int,
  result: Option[GameResult], // None = ongoing
  seed: Long,     // this makes the engine deterministic
  battle: Option[Battle] = None // Some = a battle is waiting on the defender
  )

case class Battle(attacker: CardRef, target: CardRef, counterPower: Int = 0)

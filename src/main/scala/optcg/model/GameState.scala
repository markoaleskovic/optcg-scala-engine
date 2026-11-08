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
  pregame: Option[Pregame] = None, // Some = the game hasn't started yet
  modifiers: List[Modifier] = Nil, // continuous power changes (8-1-4-2), in the order they were made
  queue: List[TriggerGroup] = Nil, // triggered abilities waiting to resolve, in groups, first in first out (8-6).
                                   // Only non-empty between steps while a decision is pending.
  pending: Option[Pending] = None, // Some = an effect is waiting for a player's decision (8-4-4)
  usedOnce: Set[OnceKey] = Set.empty // [Once Per Turn] abilities used this turn (10-2-13); cleared each turn
  )

// How long a continuous effect lasts
enum Duration:
  case ThisBattle // ends at the End of the Battle (7-1-5-3, 7-1-5-4)
  case ThisTurn   // ends in the End Phase (6-6-1-3)

// A continuous power change on one card in play, e.g. a counter (7-1-3-1-1) or "+1000 during this turn".
// `owner` is the player whose card it is, which disambiguates CardRef.Leader.
// Power can go negative (1-3-6-1), so `amount` may be negative and totals aren't floored.
case class Modifier(owner: PlayerId, target: CardRef, amount: Int, until: Duration)

// Where a battle is (7-1). Block and Counter wait for the defender. Attack and EndOfBattle only
// exist while the engine resolves auto effects within a step: they're never seen between steps.
enum BattleStep:
  case Attack      // 7-1-1: auto effects of the attack resolve, then Block or Counter
  case Block       // 7-1-2: may activate one [Blocker]
  case Counter     // 7-1-3: may play counters
  case EndOfBattle // after the Damage Step (7-1-4) and its auto effects (e.g. [On K.O.]), the battle ends (7-1-5)

// `step` defaults to Counter because most attacks skip the Block Step: it only pauses
// when the defender has a usable [Blocker] (see attackWith).
case class Battle(attacker: CardRef, target: CardRef, step: BattleStep = BattleStep.Counter)

// Decisions made before turn 1 (5-2-1-4 to 5-2-1-6)
enum Pregame:
  case ChooseOrder(chooser: PlayerId) // won the flip: picks going first or second
  case Mulligan(decider: PlayerId)    // may redraw once, first player decides first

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
  usedOnce: Set[OnceKey] = Set.empty, // [Once Per Turn] abilities used this turn (10-2-13); cleared each turn
  restrictions: List[PlayerRestriction] = Nil, // "can't" effects on a player rather than a card (4-7-2)
  delayed: List[Delayed] = Nil, // "at the end of this battle / turn" effects waiting for their moment
  loops: List[LoopStep] = Nil,  // this turn's decisions, to find infinite loops (11-1, engine/Loops.scala)
  // Speed, not rules: when true the engine may remember the card values it worked out for the last
  // state it was asked about (engine/Values.scala), instead of working them out again for each
  // question. Off by default, and then the engine keeps nothing anywhere. Chosen at Setup.newGame.
  cacheValues: Boolean = false
  )

// One decision: the position it was made in and the one it led to (positions as engine/Loops.scala
// compares them), and whether it was forced: the player had only one choice
case class LoopStep(from: GameState, to: GameState, forced: Boolean)

// How long a continuous effect lasts, as card text says it: relative to the effect's controller.
// When the effect is applied it becomes an Expiry, a fixed point in the game.
enum Duration:
  case ThisBattle               // ends at the End of the Battle (7-1-5-3, 7-1-5-4)
  case ThisTurn                 // ends in the End Phase (6-6-1-3)
  case UntilYourNextTurn        // "until the start of your next turn": ends in its Refresh Phase (6-2-1)
  case ThroughOpponentsNextTurn // "until the end of your opponent's next turn": ends in its End Phase
  case ThroughYourNextTurn      // "until the end of your next turn" (e.g. "won't become active in your next Refresh Phase")

// When a continuous effect ends, fixed when it's applied, so "next turn" means the same thing
// whoever's turn it is later
enum Expiry:
  case EndOfBattle
  case EndOfTurn(turn: Int)   // in the End Phase of that turn (by turnCount)
  case StartOfTurn(turn: Int) // in the Refresh Phase of that turn (6-2-1)

// A continuous effect on one card in play (8-1-4-2): a power change (a counter, 7-1-3-1-1, or "+1000
// during this turn"), a keyword it gains, or something it can't do. `owner` is the player whose card
// it is, which disambiguates CardRef.Leader. Power can go negative (1-3-6-1), so totals aren't floored.
case class Modifier(owner: PlayerId, target: CardRef, change: Change, until: Expiry)

enum Change:
  case Power(amount: Int)
  case Cost(amount: Int)            // "−1 cost during this turn" (2-7-6); the cost is at least 0 outside the sum (1-3-6-2)
  case SetBasePower(value: Int)     // "base power becomes 7000"; with several, the highest (4-9-2-1)
  case SetBaseCost(value: Int)      // "base cost becomes 5" (4-9-2-2)
  case Gains(keyword: Keyword) // "gains [Blocker]"
  case Cant(r: Restriction)    // "can't attack"; it wins over any effect requiring the action (1-3-3)
  case Negate(which: Negation) // "negate the effects of ... during this turn" (8-2-1-1)

// What a "can't" effect forbids a card in play
enum Restriction:
  case Attack
  case Block          // activating [Blocker] (10-1-4)
  case BeKOdInBattle  // "can't be K.O.'d in battle" (7-1-4-1-2)
  case BeKOdByEffects // "can't be K.O.'d by effects" (10-2-1-2)
  case BecomeActive   // "won't become active in the Refresh Phase" (6-2-4): it stays rested

// A "can't" effect on a player rather than a card in play
case class PlayerRestriction(player: PlayerId, what: PlayerCant, until: Expiry)

enum PlayerCant:
  // "can't play <cards matching all of these>": paying the cost and playing or activating them from
  // the hand (4-7-2); cards put into play by an effect without paying aren't affected
  case PlayCards(where: List[Predicate])
  // "can't activate [Blocker] (on Characters matching all of these)" (10-1-4): which Characters match
  // is read in the Block Step, not when the effect resolved
  case ActivateBlocker(where: List[Predicate])

// Where a battle is (7-1). Block and Counter wait for the defender. Attack, EndOfBlock and EndOfBattle
// only exist while the engine resolves auto effects within a step: they're never seen between steps.
enum BattleStep:
  case Attack      // 7-1-1: auto effects of the attack resolve, then Block or Counter
  case Block       // 7-1-2: may activate one [Blocker]
  case EndOfBlock  // 7-1-2-2: a [Blocker] was activated: its [On Block] effects resolve, then Counter (7-1-2-3)
  case Counter     // 7-1-3: may play counters
  case EndOfBattle // after the Damage Step (7-1-4), or a battle cut short: its auto effects (e.g. [On K.O.]) resolve
  case Ended       // 7-1-5-1: the battle has ended; its end-of-battle effects resolve (7-1-5-2), then "this battle" effects end

// `step` defaults to Counter because most attacks skip the Block Step: it only pauses
// when the defender has a usable [Blocker] (see attackWith).
case class Battle(attacker: CardRef, target: CardRef, step: BattleStep = BattleStep.Counter)

// Decisions made before turn 1 (5-2-1-4 to 5-2-1-6)
enum Pregame:
  case ChooseOrder(chooser: PlayerId) // won the flip: picks going first or second
  // the order is chosen: "At the start of the game" effects resolve, the chooser's first (5-2-1-5-1);
  // `decks` as they were, so a deck those effects changed is shuffled afterwards (5-2-1-5-2)
  case StartOfGame(chooser: PlayerId, decks: Map[PlayerId, List[Card]])
  case Mulligan(decider: PlayerId)    // may redraw once, first player decides first

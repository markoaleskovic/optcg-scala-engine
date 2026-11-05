package optcg.model

// Card abilities as data (chapter 8), interpreted by the engine. Data rather than functions,
// so states stay comparable with ==, printable, and storable in replays.
// Each enum only has the cases the engine already handles; later steps add more.

// When an auto effect activates (8-1-3-1)
enum Timing:
  case OnPlay // 10-2-6-1: when the card is played

// What an effect does. Only effects that need no player decision (no "may", "up to", "choose").
enum Effect:
  case Draw(n: Int)               // draw n cards, as many as possible (8-1-2)
  case All(effects: List[Effect]) // several effects in order, top to bottom

// What must hold for the effect to activate (8-3-2, 8-4-1-1)
enum Condition:
  case Always

case class Ability(timing: Timing, effect: Effect, condition: Condition = Condition.Always)

// An auto effect whose timing was met, waiting to be activated and resolved.
// `source` is the card the ability is on, seen from `controller`'s side.
case class Trigger(controller: PlayerId, source: CardRef, ability: Ability)

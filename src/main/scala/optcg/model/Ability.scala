package optcg.model

// Card abilities as data (chapter 8), interpreted by the engine. Data rather than functions,
// so states stay comparable with ==, printable, and storable in replays.
// Each enum only has the cases the engine already handles; later steps add more.

// When an auto effect activates (8-1-3-1)
enum Timing:
  case OnPlay            // 10-2-6-1: when the card is played
  case WhenAttacking     // 10-2-5-1: when this card attacks, in the Attack Step
  case OnOpponentsAttack // 10-2-16-1: when the opponent attacks, after their [When Attacking] effects
  case OnBlock           // 10-2-15-1: when this card's [Blocker] is activated
  case OnKO              // 10-2-17-1: when this card is K.O.'d; checked on the field, resolved from the trash
  case EndOfYourTurn      // 10-2-7-1: in the End Phase of your turn (6-6-1-1)
  case EndOfOpponentsTurn // 10-2-8-1: in the End Phase of your opponent's turn, after [End of Your Turn] (6-6-1-1-2)
  case ActivateMain       // [Activate: Main] (10-2-2-1): not triggered; the turn player activates it as a Main Phase action
  case Main               // [Main] on an Event (10-2-3-1): resolves when the Event is activated in the Main Phase
  case Counter            // [Counter] on an Event (10-2-4-1): resolves when the Event is activated in the opponent's Counter Step

// What an effect does. Only effects that need no player decision (no "may", "up to", "choose").
enum Effect:
  case Draw(n: Int)               // draw n cards, as many as possible (8-1-2)
  case PowerMod(target: Target, amount: Int, until: Duration) // +/- power for a while (8-1-4-2)
  case All(effects: List[Effect]) // several effects in order, top to bottom
  case May(effect: Effect)        // "you may ..." (8-1-2): the controller decides, yes or no
  case KO(target: Target)           // 10-2-1-2: Characters to their owner's trash; [On K.O.] fires; Leaders can't be K.O.'d
  case Rest(target: Target)         // 4-4-1-2: set rested; a rested card stays rested
  case ReturnToHand(target: Target) // Characters to their owner's hand, as new cards (3-1-6)
  // "if ..., ..." in the middle of an effect (8-3-3): checked when reached; if it doesn't hold,
  // `effect` doesn't happen (4-10-1), but what comes after it in an All still does (4-10-2)
  case If(conditions: List[Condition], effect: Effect)
  // "Look at n cards from the top of your deck; reveal up to `take.count` matching cards and add
  // them to your hand. Then, place the rest at the bottom of your deck in any order."
  case LookAtTop(n: Int, take: Take, rest: Placement)
  case TrashFromTop(n: Int)       // "Trash n cards from the top of your deck"
  case Pay(cost: Cost)            // carry out one activation cost; abilities run their costs as these, before the effect
  // "Add (up to) n DON!! cards from your DON!! deck and rest them / set them as active". As many as the
  // DON!! deck still holds. "Up to" asks once per DON!! (8-4-4-1: 0 is allowed); No stops.
  case AddDon(count: Int, rested: Boolean, upTo: Boolean = true)
  // Internal steps of damage processing, never printed on a card. After a [Trigger] resolves, its
  // card goes to the trash (10-1-5-3), then the remaining damage continues (8-6-2-1).
  case TrashTriggerCard
  case ContinueDamage(lifeCards: Int)
  // [Trigger] effects that use the card itself, while it's in no area (10-1-5-3). Afterwards it isn't
  // trashed ("unless otherwise specified"). Elsewhere they do nothing.
  case PlayThis         // "Play this card": a Character to the field, a Stage to the Stage area, without paying
  case ActivateThisMain // "Activate this card's [Main] effect": an Event's [Main], without paying its cost (10-2-3-1-1)
  // Choose cards in a hand or trash and move them: "Trash 1 card from your hand", "Add up to 1
  // {Navy} type card from your trash to your hand", "Place 1 card from your hand at the bottom of
  // your deck". `whose` hand or trash, seen from the controller.
  case Move(from: Zone, to: Destination, count: Int, upTo: Boolean, where: List[Predicate] = Nil, whose: Side = Side.Yours)

// The effects that apply to cards in play chosen by a Target: one of these four, no others. A union
// type: no new class, the cases stay Effect cases, but code that takes a TargetedEffect (applyTo,
// ChooseTargets) can only get these, and its matches cover exactly four cases.
type TargetedEffect = Effect.PowerMod | Effect.KO | Effect.Rest | Effect.ReturnToHand

// What a targeted effect applies to (each of the four holds its own Target)
def targetOf(e: TargetedEffect): Target = e match
  case Effect.PowerMod(target, _, _) => target
  case Effect.KO(target)             => target
  case Effect.Rest(target)           => target
  case Effect.ReturnToHand(target)   => target

// The "reveal up to N ... and add them to your hand" part of a search. Always "up to": a player
// may choose nothing from a secret area, even if a card matches (8-4-4-2).
case class Take(count: Int, where: List[Predicate] = Nil)

// Zones a Move chooses from. The hand is secret (3-4-2): its owner chooses. The trash is open
// (3-5): the effect's player chooses.
enum Zone:
  case Hand, Trash
  case NoArea // the [Trigger] card being resolved (Player.resolving, 10-1-5-3); "Play this card" moves it from here

// Where a Move puts the chosen cards. DeckBottom: in the order chosen, each under the previous one.
// Field: the chosen Character cards are played (without paying their cost), in the order chosen;
// [On Play] fires, and on a full board the player trashes one first (3-7-6-1).
enum Destination:
  case Hand, Trash, DeckBottom
  case Field(rested: Boolean)

// Where the cards that were looked at and not taken go. Bottom and Top: in the order the owner
// chooses (3-1-7), one card at a time (3-2-3).
enum Placement:
  case Bottom, Top, Trash

// Which cards an effect applies to
enum Target:
  case This              // the card the ability is on (8-4-4-3)
  case YourLeader
  case AllYourCharacters
  // the controller chooses `count` matching cards, or up to `count` (8-4-4-1); never in a permanent effect
  case Choose(filter: CardFilter, count: Int, upTo: Boolean)
  case AllMatching(filter: CardFilter) // every matching card, no choice

// What must hold for an effect (8-3-2, 8-3-3). On an Ability or Permanent: checked when it
// activates / applies (8-4-1-1). Inside Effect.If: checked when the effect reaches it.
enum Condition:
  case DonAtLeast(x: Int) // [DON!! xX] (10-2-9-1): this card has at least x DON!! given to it
  case YourTurn           // [Your Turn] (10-2-11-1)
  case OpponentsTurn      // [Opponent's Turn] (10-2-12-1)
  case LeaderMatches(where: List[Predicate])   // "if your Leader is [X]" / "has the {X} type"
  case CountAtLeast(filter: CardFilter, n: Int) // "if you have 2 or more {Navy} type Characters"

// Activation costs (8-3-1): what must be done before the colon. Paid in order (8-3-1-1); if any
// part can't be paid, none of it can (8-3-1-3). On an auto ability they're optional (8-3-1-4).
enum Cost:
  case RestThis                                            // "rest this Character / Leader"
  case RestDon(n: Int)                                     // ①: rest n active DON!! in your cost area (8-3-1-5)
  case DonMinus(n: Int)                                    // DON!! −n: return n DON!! from the field to the DON!! deck (8-3-1-6)
  case TrashFromHand(n: Int, where: List[Predicate] = Nil) // "trash n cards from your hand"

// Where a DON!! is returned from for DON!! −X: the cost area (active or rested) or a card it was given to
enum DonSource:
  case CostActive, CostRested
  case Given(ref: CardRef)

// `conditions` must all hold (8-3-2-1); none means it always activates. With a `cost`, an auto
// ability asks "you may [cost]:" and only resolves `effect` once the cost is fully paid.
// `oncePerTurn`: [Once Per Turn] (10-2-13), once per card each turn.
case class Ability(timing: Timing, effect: Effect, conditions: List[Condition] = Nil, cost: List[Cost] = Nil,
                   oncePerTurn: Boolean = false)

// Which [Once Per Turn] ability was used: the card it's on (its instance, so a card that leaves and
// comes back is new, 10-2-13-4) and the ability's position on that card
case class OnceKey(owner: PlayerId, source: CardRef, ability: Int)

// Permanent effects (8-1-3-3): no timing, they apply all the time while their conditions hold
// (8-1-3-3-2) and their card is in play. The engine calculates them when needed; nothing is stored.
enum PermanentEffect:
  case Power(target: Target, amount: Int) // e.g. "[DON!! x1] [Your Turn] This Character gains +1000 power"

case class Permanent(effect: PermanentEffect, conditions: List[Condition] = Nil)

// Where a triggered ability comes from
enum TriggerSource:
  case InPlay(ref: CardRef) // must still be in play when it activates (8-1-3-1-3)
  case KOd(card: CardInPlay) // [On K.O.]: activated on the field with this snapshot, resolves from the trash (10-2-17-1)

// An auto effect whose timing was met, waiting to be activated and resolved.
// The source is seen from `controller`'s side; `index` is the ability's position on that card.
case class Trigger(controller: PlayerId, source: TriggerSource, ability: Ability, index: Int = 0)

// One player's triggers whose timing was met at the same time. That player decides the order
// they resolve in (6-6-1-1-3, 6-6-1-1-4, 8-6-1-1); triggers caused meanwhile wait behind the group.
case class TriggerGroup(controller: PlayerId, triggers: List[Trigger])

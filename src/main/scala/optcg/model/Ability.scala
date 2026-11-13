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
  case StartOfYourTurn        // "at the start of your turn" (6-2-2): in your Refresh Phase, before DON!! return and cards are set active
  case StartOfOpponentsTurn   // "at the start of your opponent's turn" (6-2-2), after the turn player's
  case StartOfYourMainPhase   // "at the start of your Main Phase" (6-5-1), before you act
  case StartOfOpponentsMainPhase
  case EndOfThisBattle        // "at the end of a battle in which this card battles" (7-1-5-2): it attacked or was attacked
  case StartOfGame            // "At the start of the game" on a Leader (5-2-1-5-1): after the turn order is chosen

// What an effect does. Only effects that need no player decision (no "may", "up to", "choose").
enum Effect:
  // draw n cards, as many as possible (8-1-2); "up to": before each card the player may stop (4-5-4)
  case Draw(n: Int, upTo: Boolean = false)
  case ShuffleDeck                // "shuffle your deck" (3-2-4): through the seed, like setup
  case WinGame, LoseGame          // "you win / lose the game" (1-2-5): at once, while the effect resolves
  case PowerMod(target: Target, amount: Int, until: Duration) // +/- power for a while (8-1-4-2)
  case Gain(target: Target, keyword: Keyword, until: Duration)  // "gains [Blocker] during this turn"
  case Forbid(target: Target, r: Restriction, until: Duration)  // "can't attack until the start of your next turn" (1-3-3)
  case SetActive(target: Target)                                // "set up to 1 of your Characters as active"
  case CostMod(target: Target, amount: Int, until: Duration)    // "give up to 1 of your opponent's Characters −2 cost" (2-7-6)
  case SetBasePower(target: Target, value: Int, until: Duration) // "base power becomes 7000" (4-9-2-1)
  case SetBaseCost(target: Target, value: Int, until: Duration)  // "base cost becomes 5" (4-9-2-2)
  case SetPowerToZero(target: Target, until: Duration)          // « Set Power to 0 » (4-12): −(its power when applied)
  // "+1000 power for every 2 cards in your hand": `each` per `every` counted, worked out when applied
  case PowerPerCount(target: Target, count: Count, each: Int, every: Int, until: Duration)
  // "give (up to) n rested DON!! cards to your Leader or 1 of your Characters" (from the cost area)
  case GiveDon(target: Target, n: Int, upTo: Boolean = false)
  case GiveDonTo(card: Chosen, n: Int, upTo: Boolean) // internal: GiveDon once its target is chosen
  case SetDonActive(n: Int, upTo: Boolean = false)    // "set (up to) n of your DON!! cards as active"
  case RestDon(whose: Side, n: Int, upTo: Boolean = false) // "rest (up to) n of your opponent's DON!! cards"
  // "<you / your opponent> can't play ..." for a while: a restriction on a player (4-7-2)
  case ForbidPlayer(whose: Side, what: PlayerCant, until: Duration)
  // "...then, at the end of this battle / turn, <effect>": a delayed effect, activated then (7-1-5-2, 6-6-1-1)
  case Later(at: Moment, effect: Effect)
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
  // An ability's activation costs, paid in order (8-3-1-1), then its effect. A cost that can't be
  // paid in full when its turn comes is paid as far as possible, so are the costs after it, and the
  // effect doesn't happen (8-3-1-3-1). Internal: abilities with a cost run as this.
  case WithCost(costs: List[Cost], effect: Effect)
  case Resume(rest: Continuation) // internal: the rest of another controller's or card's effect (Continuation.andThen)
  // "deal n damage to your opponent's Leader" (4-6-1): damage processing as in battle (4-6-2), [Trigger] included
  case DealDamage(whose: Side, n: Int)
  case DamageTo(player: PlayerId, n: Int) // internal: DealDamage to one player
  // "look at n cards from the top of <whose> Life cards and place them at the top or bottom of the Life
  // cards in any order" (3-10-3): the effect's player looks and places, one card at a time
  case LookAtLife(whose: Side, n: Int)
  // "choose one: …", "your opponent chooses one: …", "choose a number": `chooser` (seen from the controller)
  // picks one of `options`, which then resolves as the controller's
  case ChooseOne(chooser: Side, options: List[ChoiceOption])
  // "each player draws 1 card", "your opponent trashes 1 card from their hand": `effect` carried out as
  // that player; for each player, the turn player first (1-3-10, 1-3-4)
  case By(whose: Side, effect: Effect)
  case AsPlayer(player: PlayerId, effect: Effect) // internal: By for one player
  // internal: something that would happen to a card, which replacement effects may replace (8-1-3-4);
  // `used`: the replacements already applied or declined for it (8-1-3-4-1, 8-1-3-4-3)
  case Happen(what: Happening, used: List[ReplacementKey])
  case SendFromField(card: Chosen, to: Destination, kod: Boolean) // internal: what a replacement sends there instead
  case Pay(cost: Cost)            // internal: one activation cost, as much of it as can be paid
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
  case ActivateThisCounter // "Activate this card's [Counter] effect" (10-2-4-1-1); nothing else activates a [Counter] (10-2-4-1-2)
  // "Negate the effects of up to 1 of your opponent's Characters during this turn" (8-2-1-1)
  case Negate(target: Target, which: Negation, until: Duration)
  // Choose cards in a hand or trash and move them: "Trash 1 card from your hand", "Add up to 1
  // {Navy} type card from your trash to your hand", "Place 1 card from your hand at the bottom of
  // your deck". `whose` hand or trash, seen from the controller.
  case Move(from: Zone, to: Destination, count: Int, upTo: Boolean, where: List[Predicate] = Nil, whose: Side = Side.Yours)

// The effects that apply to cards in play chosen by a Target: one of these six, no others. A union
// type: no new class, the cases stay Effect cases, but code that takes a TargetedEffect (applyTo,
// ChooseTargets) can only get these, and its matches cover exactly these cases.
type TargetedEffect = Effect.PowerMod | Effect.KO | Effect.Rest | Effect.ReturnToHand | Effect.Gain | Effect.Forbid |
                      Effect.SetActive | Effect.GiveDon | Effect.CostMod | Effect.SetBasePower | Effect.SetBaseCost |
                      Effect.SetPowerToZero | Effect.PowerPerCount | Effect.Negate

// What a targeted effect applies to (each of the four holds its own Target)
def targetOf(e: TargetedEffect): Target = e match
  case Effect.PowerMod(target, _, _) => target
  case Effect.KO(target)             => target
  case Effect.Rest(target)           => target
  case Effect.ReturnToHand(target)   => target
  case Effect.Gain(target, _, _)     => target
  case Effect.Forbid(target, _, _)   => target
  case Effect.SetActive(target)      => target
  case Effect.GiveDon(target, _, _)  => target
  case Effect.CostMod(target, _, _)  => target
  case Effect.SetBasePower(target, _, _) => target
  case Effect.SetBaseCost(target, _, _)  => target
  case Effect.SetPowerToZero(target, _)  => target
  case Effect.PowerPerCount(target, _, _, _, _) => target
  case Effect.Negate(target, _, _)       => target

// How long a targeted effect lasts, for those that last
def durationOf(e: TargetedEffect): Option[Duration] = e match
  case Effect.PowerMod(_, _, d) => Some(d)
  case Effect.Gain(_, _, d)     => Some(d)
  case Effect.Forbid(_, _, d)   => Some(d)
  case Effect.CostMod(_, _, d)  => Some(d)
  case Effect.SetBasePower(_, _, d) => Some(d)
  case Effect.SetBaseCost(_, _, d)  => Some(d)
  case Effect.SetPowerToZero(_, d)  => Some(d)
  case Effect.PowerPerCount(_, _, _, _, d) => Some(d)
  case Effect.Negate(_, _, d)              => Some(d)
  case Effect.KO(_) | Effect.Rest(_) | Effect.ReturnToHand(_) | Effect.SetActive(_) | Effect.GiveDon(_, _, _) => None

// The "reveal up to N ... and add them to your hand" part of a search. Always "up to": a player
// may choose nothing from a secret area, even if a card matches (8-4-4-2).
case class Take(count: Int, where: List[Predicate] = Nil)

// Zones a Move chooses from. The hand is secret (3-4-2): its owner chooses. The trash is open
// (3-5): the effect's player chooses.
enum Zone:
  case Hand, Trash
  case NoArea // the [Trigger] card being resolved (Player.resolving, 10-1-5-3); "Play this card" moves it from here
  // the top of the Life area or of the deck: no choice, the top cards go (3-10-2, 3-2-3)
  case Life, DeckTop

// Where a Move puts the chosen cards. DeckBottom: in the order chosen, each under the previous one.
// Field: the chosen Character cards are played (without paying their cost), in the order chosen;
// [On Play] fires, and on a full board the player trashes one first (3-7-6-1).
enum Destination:
  case Hand, Trash, DeckBottom
  case Field(rested: Boolean)
  case LifeTop(faceUp: Boolean) // onto the top of the Life area, one at a time; face-up makes it open (3-10-2-1)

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
  case Gains(target: Target, keyword: Keyword) // "[DON!! x1] This Character gains [Rush]"
  case Cant(target: Target, r: Restriction)    // "This Character can't be K.O.'d in battle"
  case Cost(target: Target, amount: Int)       // cards in play: "your opponent's Characters +1 cost" (2-7-6)
  case BasePower(target: Target, value: Int)   // "this Character's base power is 6000" (4-9-2-1)
  case BaseCost(target: Target, value: Int)    // (4-9-2-2)
  case PowerPerCount(target: Target, count: Count, each: Int, every: Int) // "+1000 for every 2 cards in your hand"
  // cards in the controller's hand matching `where` (2-7-6, 2-10-3, 2-10-4); the Life value (2-9-4)
  case HandCost(where: List[Predicate], amount: Int)       // "the Character cards in your hand cost 1 less"
  case CounterBonus(where: List[Predicate], amount: Int)   // "+1000 to the Counter of ... in your hand"
  case ExtraCounter(where: List[Predicate], value: Int)    // "... in your hand have a +2000 Counter": the highest counter applies
  case LifeValue(amount: Int)                              // "your Life value is +1": greater than printed, never less
  case Replace(r: Replacement)                             // a replacement effect (8-1-3-4), available while it's valid
  // Effects on other effects (8-2, 8-3): on the targeted cards' own effects; `timing` picks which abilities.
  // Added costs and conditions become part of those abilities: paid and checked by that card's player.
  case Negate(target: Target, which: Negation)                  // "... have their effects negated" (8-2-1-1)
  // (`optcg.model.Cost`: inside this enum, `Cost` is the cost-change case above)
  case ExtraCost(target: Target, timing: Timing, costs: List[optcg.model.Cost])   // an activation cost added (8-3-1-2)
  case ExtraCondition(target: Target, timing: Timing, conditions: List[Condition]) // a condition added (8-3-2-2)
  case CostInstead(target: Target, timing: Timing, costs: List[optcg.model.Cost]) // "may be paid with ... instead" (8-3-1-7)

case class Permanent(effect: PermanentEffect, conditions: List[Condition] = Nil)

// Which of a card's own effects are invalid (8-2-1-1): all of them (its abilities, permanent effects
// and keywords), or only its abilities with one timing ("[On Play] effects are negated")
enum Negation:
  case All
  case OfTiming(timing: Timing)

// What other effects do to one card's own effects right now (8-2, 8-3): read once (effectChanges), so
// every activation and every permanent effect sees the same. For a K.O.'d card it's kept as it was on
// the field, which is where [On K.O.] activates (10-2-17-1).
case class EffectChanges(negated: List[Negation] = Nil, addedCosts: List[(Timing, List[Cost])] = Nil,
                         addedConditions: List[(Timing, List[Condition])] = Nil,
                         replacedCosts: List[(Timing, List[Cost])] = Nil)

// Where a triggered ability comes from
enum TriggerSource:
  case InPlay(ref: CardRef) // must still be in play when it activates (8-1-3-1-3)
  case KOd(card: CardInPlay, changes: EffectChanges) // [On K.O.]: activated on the field with this snapshot, resolves from the trash (10-2-17-1)
  case Delayed(ref: CardRef) // a delayed effect (Effect.Later) from this card; it happens even if the card left

// A replacement effect (8-1-3-4, "instead"): when `when` would happen, `instead` happens instead.
// `optional`: "you may ... instead": the player may decline (8-1-3-4-1).
case class Replacement(when: Situation, instead: Instead, optional: Boolean = true)

enum Situation:
  case KOd(target: Target, cause: KOCause)  // "if <target> would be K.O.'d [in battle / by an effect / by your opponent's effect]"
  case RemovedByOpponent(target: Target)    // "would be removed from the field by your opponent's effect": K.O.'d or returned by one

enum KOCause:
  case Any, Battle, Effect, OpponentsEffect

enum Instead:
  case Pay(costs: List[Cost])   // "you may trash 1 card from your hand instead": it doesn't happen; only if it can be paid (8-1-3-4-5)
  case SendTo(to: Destination)  // "place it at the bottom of the owner's deck instead": the card goes there

// What would happen to a card in play, as replacement effects see it
enum Happening:
  case KO(card: Chosen, inBattle: Boolean, by: Option[PlayerId]) // `by`: the effect's controller (None in battle)
  case Return(card: Chosen, by: PlayerId)                         // returned to its owner's hand by an effect

// One replacement effect, as available now: whose, from which card
case class ReplacementKey(owner: PlayerId, source: CardRef, r: Replacement)

// One option of a ChooseOne: an effect, labelled with its number when the choice is a number (1-3-5)
case class ChoiceOption(number: Option[Int], effect: Effect)

object Choose:
  // "choose a number from `from` to `to`": a whole number of 0 or more (1-3-5), one option per number
  def number(chooser: Side, from: Int, to: Int)(f: Int => Effect): Effect =
    Effect.ChooseOne(chooser, ((from max 0) to to).toList.map(n => ChoiceOption(Some(n), f(n))))
  // "choose one: …"
  def one(chooser: Side, options: Effect*): Effect = Effect.ChooseOne(chooser, options.toList.map(ChoiceOption(None, _)))
  // "choose a player: that player …": the controller or their opponent carries `effect` out
  def player(chooser: Side, effect: Effect): Effect =
    one(chooser, Effect.By(Side.Yours, effect), Effect.By(Side.Opponents, effect))

// What a "for every" counts, seen from the effect's controller
enum Count:
  case HandCards(whose: Side)
  case LifeCards(whose: Side)
  case TrashCards(whose: Side)
  case DonCards(whose: Side)          // DON!! on the field (cost area and given)
  case InPlay(filter: CardFilter)     // cards in play matching

// When a delayed effect happens
enum Moment:
  case EndOfThisBattle // at the End of the Battle it was made in (7-1-5-2)
  case EndOfThisTurn   // in the End Phase of the turn it was made in (6-6-1-1)

// A delayed effect waiting for its moment: `controller`'s, from the card at `source`
case class Delayed(controller: PlayerId, source: CardRef, effect: Effect, at: Moment)

// An auto effect whose timing was met, waiting to be activated and resolved.
// The source is seen from `controller`'s side; `index` is the ability's position on that card.
case class Trigger(controller: PlayerId, source: TriggerSource, ability: Ability, index: Int = 0)

// One player's triggers whose timing was met at the same time. That player decides the order
// they resolve in (6-6-1-1-3, 6-6-1-1-4, 8-6-1-1); triggers caused meanwhile wait behind the group.
case class TriggerGroup(controller: PlayerId, triggers: List[Trigger])

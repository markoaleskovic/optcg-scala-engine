package optcg.engine

import optcg.model.*

// Power (2-6-2, 2-6-3): printed power, DON!! given, modifiers with a duration, and permanent effects.

// None if `ref` doesn't point at one of `owner`'s cards in play (e.g. it left the field).
// Never a made-up 0: a missing card is a real game situation (7-1-3-1-3), not a weak card.
def powerOf(state: GameState, owner: PlayerId, ref: CardRef): Option[Int] =
  powerBeforePermanents(state, owner, ref).map(_ + permanentPower(state, owner, ref))

// Base power, the DON!! bonus and modifiers, without permanent effects
def powerBeforePermanents(state: GameState, owner: PlayerId, ref: CardRef): Option[Int] =
  for
    c    <- findInPlay(state.players(owner), ref)
    base <- printedPower(c.card) // a Stage has none (2-6-2)
  yield
    val donBonus = if owner == state.turn then c.attachedDon * 1000 else 0 // 6-5-5-2: during your turn
    base + donBonus + modifierTotal(state, owner, ref)

// The permanent effects (8-1-3-3) that apply to `ref` right now: every card either player has in play
// adds its permanent effects whose conditions hold (8-1-3-3-2) and whose target includes `ref`.
// Calculated, never stored, so they follow the turn, DON!! and cards entering or leaving play. Both
// players' cards count: "your opponent's Characters −1000" is a permanent effect too. A permanent
// effect's own target reads power without permanent effects, so nothing depends on itself (a
// simplification of the processing order in 8-1-3-3-5).
def permanentsOn(state: GameState, owner: PlayerId, ref: CardRef): List[PermanentEffect] =
  val target = Chosen(owner, ref)
  val before: PowerLookup = powerBeforePermanents(state, _, _)
  for
    controller <- PlayerId.values.toList
    source     <- cardsInPlay(state, controller)
    perm       <- cardAt(state, Chosen(controller, source)).toList.flatMap(_.permanents)
    if perm.conditions.forall(conditionMet(state, controller, donGivenTo(state, controller, source), _, before))
    if fixedTargets(state, controller, source, permanentTarget(perm.effect), before).contains(target)
  yield perm.effect

def permanentTarget(e: PermanentEffect): Target = e match // a match, so a new kind is flagged here
  case PermanentEffect.Power(t, _) => t
  case PermanentEffect.Gains(t, _) => t
  case PermanentEffect.Cant(t, _)  => t

// Power from permanent effects; adding is order-independent, so 8-1-3-3-5's order doesn't matter
def permanentPower(state: GameState, owner: PlayerId, ref: CardRef): Int =
  permanentsOn(state, owner, ref).collect { case PermanentEffect.Power(_, amount) => amount }.sum

// A card's keywords right now: printed, gained from an effect for a while, or from a permanent effect.
// None if `ref` doesn't point at one of `owner`'s cards in play, like powerOf. Every keyword check
// goes through here.
def keywordsOf(state: GameState, owner: PlayerId, ref: CardRef): Option[Set[Keyword]] =
  cardAt(state, Chosen(owner, ref)).map { card =>
    card.keywords ++ changesOn(state, owner, ref).collect { case Change.Gains(k) => k } ++
      permanentsOn(state, owner, ref).collect { case PermanentEffect.Gains(_, k) => k }
  }

def hasKeyword(state: GameState, owner: PlayerId, ref: CardRef, k: Keyword): Boolean =
  keywordsOf(state, owner, ref).exists(_.contains(k))

// Is the card forbidden `r` right now, by an effect for a while or a permanent effect? The
// prohibition wins over anything requiring the action (1-3-3). Every "can't" check goes through here.
def cant(state: GameState, owner: PlayerId, ref: CardRef, r: Restriction): Boolean =
  changesOn(state, owner, ref).contains(Change.Cant(r)) ||
    permanentsOn(state, owner, ref).exists { case PermanentEffect.Cant(_, `r`) => true; case _ => false }

// --- Modifiers: continuous effects on cards with a duration (8-1-4-2) ---

def addModifier(state: GameState, m: Modifier): GameState =
  state.copy(modifiers = state.modifiers :+ m)

// What the modifiers on this card change, in the order they were made
def changesOn(state: GameState, owner: PlayerId, ref: CardRef): List[Change] =
  state.modifiers.collect { case Modifier(`owner`, `ref`, change, _) => change }

// Sum of every power modifier on this card. Can be negative (1-3-6-1).
def modifierTotal(state: GameState, owner: PlayerId, ref: CardRef): Int =
  changesOn(state, owner, ref).collect { case Change.Power(n) => n }.sum

// When an effect `controller` applies now with duration `d` ends. None: it can't apply now ("during
// this battle" outside a battle means nothing).
def expiryOf(state: GameState, controller: PlayerId, d: Duration): Option[Expiry] = d match
  case Duration.ThisBattle               => Option.when(state.battle.isDefined)(Expiry.EndOfBattle)
  case Duration.ThisTurn                 => Some(Expiry.EndOfTurn(state.turnCount))
  case Duration.UntilYourNextTurn        => Some(Expiry.StartOfTurn(nextTurnOf(state, controller)))
  case Duration.ThroughOpponentsNextTurn => Some(Expiry.EndOfTurn(nextTurnOf(state, opponent(controller))))
  case Duration.ThroughYourNextTurn      => Some(Expiry.EndOfTurn(nextTurnOf(state, controller)))

// The turn number of `p`'s next turn: never the current one (turns alternate)
def nextTurnOf(state: GameState, p: PlayerId): Int =
  if state.turn == p then state.turnCount + 2 else state.turnCount + 1

// Remove the continuous effects whose end has come, on cards and on players. Called at the End of
// the Battle (7-1-5-3), in the End Phase (6-6-1-3) and in the Refresh Phase (6-2-1).
def expire(state: GameState, ended: Expiry => Boolean): GameState =
  state.copy(modifiers = state.modifiers.filterNot(m => ended(m.until)),
             restrictions = state.restrictions.filterNot(r => ended(r.until)))

// A card that leaves the field is a new card if it comes back (3-1-6), so modifiers on a
// character that's no longer on its owner's board are dropped. Instance ids are never reused,
// so this is housekeeping that keeps equal positions equal, not a change in power.
def dropStaleModifiers(state: GameState): GameState =
  val kept = state.modifiers.filter(m => findInPlay(state.players(m.owner), m.target).isDefined)
  if kept.size == state.modifiers.size then state else state.copy(modifiers = kept)

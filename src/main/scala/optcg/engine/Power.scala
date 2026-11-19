package optcg.engine

import optcg.model.*

// Power (2-6-2, 2-6-3): printed power, DON!! given, modifiers with a duration, and permanent effects.

// None if `ref` doesn't point at one of `owner`'s cards in play (e.g. it left the field).
// Never a made-up 0: a missing card is a real game situation (7-1-3-1-3), not a weak card.
// Printed power, DON!! given, modifiers and permanent effects (Values.scala).
private[optcg] def powerOf(state: GameState, owner: PlayerId, ref: CardRef): Option[Int] = current(state).power(owner, ref)

// The permanent effects that apply to `ref` right now (8-1-3-3, worked out per 8-1-3-3-5)
private[optcg] def permanentsOn(state: GameState, owner: PlayerId, ref: CardRef): List[PermanentEffect] =
  current(state).on(owner, ref)

// A card's keywords right now: printed, gained from an effect for a while, or from a permanent effect.
// None if `ref` doesn't point at one of `owner`'s cards in play, like powerOf. Every keyword check
// goes through here. With its effects negated (8-2-1-1) its printed keywords are gone, and so are those
// it gained before the negation; those it gains after stay (8-2-4), and so do those another card's
// permanent effect gives it.
private[optcg] def keywordsOf(state: GameState, owner: PlayerId, ref: CardRef): Option[Set[Keyword]] =
  cardAt(state, Chosen(owner, ref)).map { card =>
    val look    = current(state)
    val changes = changesOn(state, owner, ref)
    val printed = if allNegated(effectChanges(look, owner, ref)) then Set.empty else card.keywords
    val gained  = changes.drop(changes.lastIndexOf(Change.Negate(Negation.All)) + 1).collect { case Change.Gains(k) => k }
    printed ++ gained ++ look.on(owner, ref).collect { case PermanentEffect.Gains(_, k) => k }
  }

private[optcg] def hasKeyword(state: GameState, owner: PlayerId, ref: CardRef, k: Keyword): Boolean =
  keywordsOf(state, owner, ref).exists(_.contains(k))

// Is the card forbidden `r` right now, by an effect for a while or a permanent effect? The
// prohibition wins over anything requiring the action (1-3-3). Every "can't" check goes through here.
private[optcg] def cant(state: GameState, owner: PlayerId, ref: CardRef, r: Restriction): Boolean =
  changesOn(state, owner, ref).contains(Change.Cant(r)) ||
    permanentsOn(state, owner, ref).exists { case PermanentEffect.Cant(_, `r`) => true; case _ => false }

// --- Modifiers: continuous effects on cards with a duration (8-1-4-2) ---

private[optcg] def addModifier(state: GameState, m: Modifier): GameState =
  state.copy(modifiers = state.modifiers :+ m)

// What the modifiers on this card change, in the order they were made
private[optcg] def changesOn(state: GameState, owner: PlayerId, ref: CardRef): List[Change] =
  state.modifiers.collect { case Modifier(`owner`, `ref`, change, _) => change }

// Sum of every power modifier on this card. Can be negative (1-3-6-1).
private[optcg] def modifierTotal(state: GameState, owner: PlayerId, ref: CardRef): Int =
  changesOn(state, owner, ref).collect { case Change.Power(n) => n }.sum

// When an effect `controller` applies now with duration `d` ends. None: it can't apply now ("during
// this battle" outside a battle means nothing).
private[optcg] def expiryOf(state: GameState, controller: PlayerId, d: Duration): Option[Expiry] = d match
  case Duration.ThisBattle               => Option.when(state.battle.isDefined)(Expiry.EndOfBattle)
  case Duration.ThisTurn                 => Some(Expiry.EndOfTurn(state.turnCount))
  case Duration.UntilYourNextTurn        => Some(Expiry.StartOfTurn(nextTurnOf(state, controller)))
  case Duration.ThroughOpponentsNextTurn => Some(Expiry.EndOfTurn(nextTurnOf(state, opponent(controller))))
  case Duration.ThroughYourNextTurn      => Some(Expiry.EndOfTurn(nextTurnOf(state, controller)))

// The turn number of `p`'s next turn: never the current one (turns alternate)
private[optcg] def nextTurnOf(state: GameState, p: PlayerId): Int =
  if state.turn == p then state.turnCount + 2 else state.turnCount + 1

// Remove the continuous effects whose end has come, on cards and on players. Called at the End of
// the Battle (7-1-5-3), in the End Phase (6-6-1-3) and in the Refresh Phase (6-2-1).
private[optcg] def expire(state: GameState, ended: Expiry => Boolean): GameState =
  state.copy(modifiers = state.modifiers.filterNot(m => ended(m.until)),
             restrictions = state.restrictions.filterNot(r => ended(r.until)))

// A card that leaves the field is a new card if it comes back (3-1-6), so modifiers on a
// character that's no longer on its owner's board are dropped. Instance ids are never reused,
// so this is housekeeping that keeps equal positions equal, not a change in power.
private[optcg] def dropStaleModifiers(state: GameState): GameState =
  val kept = state.modifiers.filter(m => findInPlay(state.players(m.owner), m.target).isDefined)
  if kept.size == state.modifiers.size then state else state.copy(modifiers = kept)

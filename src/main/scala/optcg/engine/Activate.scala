package optcg.engine

import optcg.model.*

// [Activate: Main] (6-5-4-1, 10-2-2-1): the turn player activates these as a Main Phase action, not
// during a battle. Activating (8-4-1): the conditions must hold, a [Once Per Turn] use must be free,
// and the cost must be payable (8-3-1-3); then the cost is paid in order (8-3-1-1) and the effect
// resolves. Choosing to activate is choosing to pay, so there's no "you may" question.
// legalActions lists exactly the abilities this accepts (activateActions uses the same check).

// Other effects may make it invalid, or add costs and conditions (abilityOn, 8-2, 8-3): it's checked
// as they leave it. With several ways to pay (8-3-1-7), the player chooses among those they can pay.

// The turn player's [Activate: Main] ability at `index` on `ref`, if it can be activated now
private[optcg] def activatable(state: GameState, ref: CardRef, index: Int): Either[GameError, AbilityNow] =
  val owner = state.turn
  for
    abilities <- abilitiesOf(state, owner, ref).toRight(GameError.NoSuchAbility(ref, index))
    ability   <- abilities.lift(index).filter(_.timing == Timing.ActivateMain).toRight(GameError.NoSuchAbility(ref, index))
    now       <- abilityOn(state, owner, ref, ability).toRight(GameError.AbilityUnusable(ref, index)) // invalid (8-2-1-1)
    _         <- Either.cond(usableNow(state, owner, ref, index, now), (), GameError.AbilityUnusable(ref, index))
  yield now

private[optcg] def usableNow(state: GameState, owner: PlayerId, ref: CardRef, index: Int, now: AbilityNow): Boolean =
  val don = donGivenTo(state, owner, ref)
  now.ability.conditions.forall(conditionMet(state, owner, ref, don, _, current(state))) &&
    !(now.ability.oncePerTurn && state.usedOnce.contains(OnceKey(owner, ref, index))) &&
    now.costs.exists(canPay(state, owner, Some(ref), _))

private[optcg] def activateAbility(state: GameState, ref: CardRef, index: Int): Either[GameError, Outcome] =
  activatable(state, ref, index).map { now =>
    val once = Option.when(now.ability.oncePerTurn)(OnceKey(state.turn, ref, index))
    val payable = now.costs.filter(canPay(state, state.turn, Some(ref), _))
    resolve(markUsed(state, once), state.turn, ref, payWith(payable, now.ability.effect))
  }

// Every [Activate: Main] ability the turn player can activate now, leader first, then board order
private[optcg] def activateActions(state: GameState): List[Action] =
  for
    ref      <- cardsInPlay(state, state.turn)
    (a, i)   <- abilitiesOf(state, state.turn, ref).getOrElse(Nil).zipWithIndex
    if a.timing == Timing.ActivateMain && abilityOn(state, state.turn, ref, a).exists(usableNow(state, state.turn, ref, i, _))
  yield Action.Activate(ref, i)

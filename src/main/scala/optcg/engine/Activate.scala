package optcg.engine

import optcg.model.*

// [Activate: Main] (6-5-4-1, 10-2-2-1): the turn player activates these as a Main Phase action, not
// during a battle. Activating (8-4-1): the conditions must hold, a [Once Per Turn] use must be free,
// and the cost must be payable (8-3-1-3); then the cost is paid in order (8-3-1-1) and the effect
// resolves. Choosing to activate is choosing to pay, so there's no "you may" question.
// legalActions lists exactly the abilities this accepts (activateActions uses the same check).

// The turn player's [Activate: Main] ability at `index` on `ref`, if it can be activated now
def activatable(state: GameState, ref: CardRef, index: Int): Either[GameError, Ability] =
  val owner = state.turn
  for
    abilities <- abilitiesOf(state, owner, ref).toRight(GameError.NoSuchAbility(ref, index))
    ability   <- abilities.lift(index).filter(_.timing == Timing.ActivateMain).toRight(GameError.NoSuchAbility(ref, index))
    _         <- Either.cond(usableNow(state, owner, ref, index, ability), (), GameError.AbilityUnusable(ref, index))
  yield ability

def usableNow(state: GameState, owner: PlayerId, ref: CardRef, index: Int, a: Ability): Boolean =
  val don = donGivenTo(state, owner, ref)
  a.conditions.forall(conditionMet(state, owner, don, _, powerOf(state, _, _))) &&
    !(a.oncePerTurn && state.usedOnce.contains(OnceKey(owner, ref, index))) &&
    (a.cost.isEmpty || canPay(state, owner, Some(ref), a.cost))

def activateAbility(state: GameState, ref: CardRef, index: Int): Either[GameError, Outcome] =
  activatable(state, ref, index).map { a =>
    val once = Option.when(a.oncePerTurn)(OnceKey(state.turn, ref, index))
    resolve(markUsed(state, once), state.turn, ref, Effect.All(a.cost.map(Effect.Pay(_)) :+ a.effect))
  }

// Every [Activate: Main] ability the turn player can activate now, leader first, then board order
def activateActions(state: GameState): List[Action] =
  for
    ref      <- cardsInPlay(state, state.turn)
    (a, i)   <- abilitiesOf(state, state.turn, ref).getOrElse(Nil).zipWithIndex
    if a.timing == Timing.ActivateMain && usableNow(state, state.turn, ref, i, a)
  yield Action.Activate(ref, i)

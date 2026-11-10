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

// Power from permanent effects (8-1-3-3) on `ref`: every card `owner` has in play adds its
// permanent Power effects whose conditions hold right now (8-1-3-3-2) and that target `ref`.
// Calculated, never stored, so it follows the turn, DON!! and cards entering or leaving play.
// Adding is order-independent, so 8-1-3-3-5's processing order doesn't matter for power.
// Both players' cards count: "your opponent's Characters −1000" is a permanent effect too.
// A permanent effect's own filter reads power without permanent effects, so power never
// depends on itself (a simplification of the processing order in 8-1-3-3-5).
def permanentPower(state: GameState, owner: PlayerId, ref: CardRef): Int =
  val target = Chosen(owner, ref)
  val before: PowerLookup = powerBeforePermanents(state, _, _)
  def permanentsOf(controller: PlayerId, source: CardRef): List[Permanent] =
    cardAt(state, Chosen(controller, source)).toList.flatMap(_.permanents)
  val bonuses = for
    controller <- PlayerId.values.toList
    source     <- cardsInPlay(state, controller)
    perm       <- permanentsOf(controller, source)
    if perm.conditions.forall(conditionMet(state, controller, donGivenTo(state, controller, source), _, before))
    amount <- perm.effect match // a match, so a new kind of permanent effect is flagged here
      case PermanentEffect.Power(t, amount) =>
        if fixedTargets(state, controller, source, t, before).contains(target) then List(amount) else Nil
  yield amount
  bonuses.sum

// None if `ref` doesn't point at one of `owner`'s cards in play, like powerOf
def keywordsOf(state: GameState, owner: PlayerId, ref: CardRef): Option[Set[Keyword]] =
  cardAt(state, Chosen(owner, ref)).map(_.keywords)

// --- Modifiers: continuous power changes with a duration ---

def addModifier(state: GameState, m: Modifier): GameState =
  state.copy(modifiers = state.modifiers :+ m)

// Sum of every modifier on this card. Can be negative (1-3-6-1).
def modifierTotal(state: GameState, owner: PlayerId, ref: CardRef): Int =
  state.modifiers.collect { case Modifier(`owner`, `ref`, n, _) => n }.sum

def expire(state: GameState, until: Duration): GameState =
  state.copy(modifiers = state.modifiers.filterNot(_.until == until))

// A card that leaves the field is a new card if it comes back (3-1-6), so modifiers on a
// character that's no longer on its owner's board are dropped. Instance ids are never reused,
// so this is housekeeping that keeps equal positions equal, not a change in power.
def dropStaleModifiers(state: GameState): GameState =
  val kept = state.modifiers.filter(m => findInPlay(state.players(m.owner), m.target).isDefined)
  if kept.size == state.modifiers.size then state else state.copy(modifiers = kept)

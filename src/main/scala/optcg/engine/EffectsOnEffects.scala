package optcg.engine

import optcg.model.*

// Effects on effects (8-2, 8-3-1-2, 8-3-1-7, 8-3-2-2): other effects can make a card's own effects
// invalid, add costs or conditions to its abilities, or let a cost be paid another way. They're read
// in one place, `effectChanges`, and applied in one place, `abilityNow`, which every activation goes
// through: auto effects when they're queued and again when they activate, [Activate: Main] in the
// legal actions and when activated, [On K.O.] from the snapshot taken on the field.
// - an invalid ability doesn't activate, so there's no choice and no cost (8-2-1-1). One that already
//   resolved isn't undone (8-2-3): what it did, its modifiers included, stays.
// - invalid permanent effects don't apply (permanentsApplied) and invalid keywords are gone (keywordsOf);
//   a keyword gained after the negation stays (8-2-4)
// - the card keeps its text: it isn't "no base effect" (8-2-2), and its "under the rules" text (deck
//   rules, names, types and attributes it also has) works anywhere, as always (8-1-3-3-3)
// - "valid only if ..." (8-2-1-2) is an ability's or permanent effect's own conditions

// What other effects do to the effects of `owner`'s card `ref` in play, right now
private[optcg] def effectChanges(look: Lookup, owner: PlayerId, ref: CardRef): EffectChanges =
  val perms = look.on(owner, ref)
  EffectChanges(
    negated = changesOn(look.state, owner, ref).collect { case Change.Negate(n) => n } ++
              perms.collect { case PermanentEffect.Negate(_, n) => n },
    addedCosts      = perms.collect { case PermanentEffect.ExtraCost(_, t, cs) => (t, cs) },
    addedConditions = perms.collect { case PermanentEffect.ExtraCondition(_, t, cs) => (t, cs) },
    replacedCosts   = perms.collect { case PermanentEffect.CostInstead(_, t, cs) => (t, cs) })

private[optcg] def allNegated(changes: EffectChanges): Boolean = changes.negated.contains(Negation.All)

private[optcg] def negates(changes: EffectChanges, timing: Timing): Boolean =
  changes.negated.exists {
    case Negation.All         => true
    case Negation.OfTiming(t) => t == timing
  }

// One ability as other effects leave it. `ability` has the added conditions after its own (8-3-2-2);
// `costs` are the ways to pay it: the printed cost first, then each one replacing it (8-3-1-7), every
// one with the added costs after it, in the order of the effects adding them (8-3-1-2).
private[optcg] case class AbilityNow(ability: Ability, costs: List[List[Cost]])

private[optcg] object AbilityNow:
  def printed(a: Ability): AbilityNow = AbilityNow(a, List(a.cost)) // a card no effect reaches: an Event, a [Trigger]

// None: it's invalid (8-2-1-1)
private[optcg] def abilityNow(changes: EffectChanges, a: Ability): Option[AbilityNow] =
  Option.unless(negates(changes, a.timing)) {
    def forIt[A](xs: List[(Timing, List[A])]): List[List[A]] = xs.filter(_._1 == a.timing).map(_._2)
    val added    = forIt(changes.addedCosts).flatten
    val replaced = if a.cost.isEmpty then Nil else forIt(changes.replacedCosts) // only a cost can be replaced
    val costs    = (a.cost :: replaced).map(_ ++ added)
    AbilityNow(a.copy(conditions = a.conditions ++ forIt(changes.addedConditions).flatten, cost = costs.head), costs)
  }

// The same for an ability on a card in play
private[optcg] def abilityOn(state: GameState, owner: PlayerId, ref: CardRef, a: Ability): Option[AbilityNow] =
  abilityNow(effectChanges(current(state), owner, ref), a)

// Pay one of `choices` (all payable), then `effect`: with one, no question; with several, the
// controller chooses which to pay (8-3-1-7)
private[optcg] def payWith(choices: List[List[Cost]], effect: Effect): Effect = choices match
  case List(costs) => Effect.WithCost(costs, effect)
  case several     => Effect.ChooseOne(Side.Yours, several.map(c => ChoiceOption(None, Effect.WithCost(c, effect))))

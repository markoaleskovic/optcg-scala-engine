package optcg.engine

import optcg.model.*

// How a card's changeable values are read: power, cost and their "base" (4-9). One place, so every
// filter, condition, battle and view reads them the same way.
//
// - A card in play: its printed values, DON!! given to it (power, during your turn), the modifiers on it
//   (8-1-4-2) and the permanent effects on it (8-1-3-3), through a Lookup.
// - A card elsewhere: its printed values (Facts.printed); in the hand, its cost can be changed by
//   permanent effects (handCostOf, 2-7-6).

// The values one predicate reads, for one card where it is. `rested` only exists in play (4-4-1).
// `isSource`: it's the card the effect comes from; a card outside play never is.
private[optcg] case class Facts(power: Option[Int], basePower: Option[Int], cost: Option[Int], baseCost: Option[Int],
                                 keywords: Set[Keyword], rested: Option[Boolean], isSource: Boolean)

private[optcg] object Facts:
  def printed(card: Card): Facts = Facts(printedPower(card), printedPower(card), costOf(card), costOf(card), card.keywords, None, isSource = false)

// The one predicate check, for any card anywhere, given its values there
private[optcg] def holds(card: Card, facts: Facts, pred: Predicate): Boolean = pred match
  case Predicate.CostAtMost(n)      => facts.cost.exists(_ <= n) // a Leader has no cost
  case Predicate.PowerAtMost(n)     => facts.power.exists(_ <= n) // current power (2-6-3)
  case Predicate.BaseCostAtMost(n)  => facts.baseCost.exists(_ <= n) // "base" (4-9-2)
  case Predicate.BasePowerAtMost(n) => facts.basePower.exists(_ <= n)
  case Predicate.HasKeyword(k)      => facts.keywords.contains(k)
  case Predicate.Other              => !facts.isSource
  case Predicate.Rested             => facts.rested.contains(true)
  case Predicate.Active             => facts.rested.contains(false)
  case Predicate.HasType(t)         => hasType(card, t)
  case Predicate.TypeContains(s)    => typeContains(card, s)
  case Predicate.Named(n)           => hasName(card, n)
  case Predicate.NameContains(s)    => nameContains(card, s)
  case Predicate.HasColor(col)      => card.colors.contains(col)
  case Predicate.HasAttribute(a)    => hasAttribute(card, a)
  case Predicate.OfCategory(cat)    => categoryOf(card).contains(cat)
  case Predicate.Multicolor         => card.colors.size > 1
  case Predicate.NoBaseEffect       => hasNoText(card)
  case Predicate.CardNumber(id)     => card.id == id
  case Predicate.Not(p)             => !holds(card, facts, p)

// A card in the deck or trash, or in deck construction: printed values only
private[optcg] def cardHolds(card: Card, pred: Predicate): Boolean = holds(card, Facts.printed(card), pred)

// A card in `owner`'s hand: printed values, but its cost as changed by permanent effects (2-7-6)
private[optcg] def handCardHolds(state: GameState, owner: PlayerId, card: Card, pred: Predicate): Boolean =
  holds(card, Facts.printed(card).copy(cost = handCostOf(state, owner, card)), pred)

// --- Permanent effects, worked out in the order of 8-1-3-3-5 ---

// One permanent effect as it applies now: to `target` (a card in play), or to no card in particular
// (a hand cost, counter or Life value effect)
private[optcg] case class Applied(controller: PlayerId, source: CardRef, effect: PermanentEffect, target: Option[Chosen])

// How the values of cards in play are read, given the permanent effects applied so far
private[optcg] case class Lookup(state: GameState, applied: List[Applied]):
  def on(owner: PlayerId, ref: CardRef): List[PermanentEffect] =
    applied.collect { case Applied(_, _, e, Some(Chosen(`owner`, `ref`))) => e }
  // "base": printed, unless effects set it; with several, the highest (4-9-2-1, 4-9-2-2)
  def basePower(owner: PlayerId, ref: CardRef): Option[Int] =
    for c <- findInPlay(state.players(owner), ref); printed <- printedPower(c.card) yield
      val set = changesOn(state, owner, ref).collect { case Change.SetBasePower(v) => v } ++
                on(owner, ref).collect { case PermanentEffect.BasePower(_, v) => v }
      if set.isEmpty then printed else set.max
  def power(owner: PlayerId, ref: CardRef): Option[Int] =
    for
      c    <- findInPlay(state.players(owner), ref)
      base <- basePower(owner, ref) // a Stage has none (2-6-2)
    yield
      val donBonus = if owner == state.turn then c.attachedDon * 1000 else 0 // 6-5-5-2: during your turn
      val fromPermanents = on(owner, ref).collect { case PermanentEffect.Power(_, n) => n }.sum
      base + donBonus + modifierTotal(state, owner, ref) + fromPermanents
  def baseCost(owner: PlayerId, ref: CardRef): Option[Int] =
    for c <- findInPlay(state.players(owner), ref); printed <- costOf(c.card) yield
      val set = changesOn(state, owner, ref).collect { case Change.SetBaseCost(v) => v } ++
                on(owner, ref).collect { case PermanentEffect.BaseCost(_, v) => v }
      if set.isEmpty then printed else set.max
  // every change is added first, a negative sum included (1-3-6-2-1); only the result is at least 0 (1-3-6-2)
  def cost(owner: PlayerId, ref: CardRef): Option[Int] =
    baseCost(owner, ref).map { base =>
      val changes = changesOn(state, owner, ref).collect { case Change.Cost(n) => n } ++
                    on(owner, ref).collect { case PermanentEffect.Cost(_, n) => n }
      (base + changes.sum) max 0
    }
  // printed, gained from an effect for a while, or from a permanent effect. With its effects negated
  // (8-2-1-1) its printed keywords are gone, and so are those it gained before the negation; those it
  // gains after stay (8-2-4), and so do those another card's permanent effect gives it.
  def keywords(owner: PlayerId, ref: CardRef): Option[Set[Keyword]] =
    cardAt(state, Chosen(owner, ref)).map { card =>
      val changes = changesOn(state, owner, ref)
      val printed = if allNegated(effectChanges(this, owner, ref)) then Set.empty else card.keywords
      val gained  = changes.drop(changes.lastIndexOf(Change.Negate(Negation.All)) + 1).collect { case Change.Gains(k) => k }
      printed ++ gained ++ on(owner, ref).collect { case PermanentEffect.Gains(_, k) => k }
    }
  def facts(c: Chosen, isSource: Boolean): Option[Facts] =
    for card <- cardAt(state, c); ks <- keywords(c.owner, c.ref) yield
      Facts(power(c.owner, c.ref), basePower(c.owner, c.ref), cost(c.owner, c.ref), baseCost(c.owner, c.ref),
            ks, Some(isRested(state, c)), isSource)

// Every permanent effect that applies now (8-1-3-3-5): the turn player's, then the other player's,
// each reading the values the other effects produced; then again, until nothing changes. A permanent
// effect can change what another one applies to ("your opponent's Characters with 3000 power or less
// −1000" after another effect lowered one), so one pass isn't always enough.
// An effect never reads its own result: "your Characters with 3000 power or less get +1000" would
// otherwise stop applying as soon as it applied, and start again, forever. Read that way, step III
// ("repeat until no further changes occur") always ends for a single effect; two effects that keep
// undoing each other are capped at 10 rounds.
private[optcg] def permanentsApplied(state: GameState): List[Applied] =
  val sources: Vector[(PlayerId, CardRef, Permanent)] =
    (for
      p      <- List(state.turn, opponent(state.turn))
      source <- cardsInPlay(state, p)
      perm   <- cardAt(state, Chosen(p, source)).toList.flatMap(_.permanents)
    yield (p, source, perm)).toVector
  // an invalid permanent effect doesn't apply (8-2-1-1)
  def applyOne(look: Lookup, p: PlayerId, source: CardRef, perm: Permanent): List[Applied] =
    if allNegated(effectChanges(look, p, source)) then Nil
    else if !perm.conditions.forall(conditionMet(state, p, source, donGivenTo(state, p, source), _, look)) then Nil
    else
      val effect = counted(look, p, source, perm.effect)
      permanentTarget(effect) match
        case Some(t) => fixedTargets(state, p, source, t, look).map(c => Applied(p, source, effect, Some(c)))
        case None    => List(Applied(p, source, effect, None))
  // one round: each effect sees this round's results for the effects before it, last round's for the
  // ones after it, and never its own
  def round(last: Vector[List[Applied]]): Vector[List[Applied]] =
    sources.indices.foldLeft(Vector.empty[List[Applied]]) { (done, i) =>
      val look = Lookup(state, (done ++ last.drop(i + 1)).flatten.toList)
      val (p, source, perm) = sources(i)
      done :+ applyOne(look, p, source, perm)
    }
  @annotation.tailrec
  def settle(last: Vector[List[Applied]], rounds: Int): Vector[List[Applied]] =
    val next = round(last)
    if next == last || rounds >= 10 then next else settle(next, rounds + 1)
  settle(Vector.fill(sources.size)(Nil), 1).flatten.toList

// The values of cards in play right now. One step asks for them many times (every power, keyword and
// cost in the legal actions and the views), and working them out is most of a step's time.
// With `state.cacheValues` the last answer is kept and given again for the very same state object
// (`eq`, not ==: a state is never changed, so the same object always has the same values). That one
// slot is the only thing in the engine that isn't a plain value; the answers are the same either way,
// which CacheTest checks over whole games. Safe from several threads: a slot is read and written whole.
private[optcg] def current(state: GameState): Lookup =
  if !state.cacheValues then Lookup(state, permanentsApplied(state))
  else
    val kept = lastLookup.get
    if kept != null && (kept.state eq state) then kept
    else
      val fresh = Lookup(state, permanentsApplied(state))
      lastLookup.set(fresh)
      fresh

private val lastLookup = new java.util.concurrent.atomic.AtomicReference[Lookup]()

// "+1000 for every 2 cards in your hand" as the amount it gives now: counted here, once per round, like
// the effect's targets and conditions. Counting while power is read would never end when the filter
// counts a card the effect is on (the count reads that card's values, and its power needs the count).
private[optcg] def counted(look: Lookup, controller: PlayerId, source: CardRef, e: PermanentEffect): PermanentEffect = e match
  case PermanentEffect.PowerPerCount(t, count, each, every) =>
    PermanentEffect.Power(t, perCount(look, controller, source, count, each, every))
  case other => other

// The card in play a permanent effect applies to, or None for one that applies to no card in play
private[optcg] def permanentTarget(e: PermanentEffect): Option[Target] = e match // a match, so a new kind is flagged here
  case PermanentEffect.Power(t, _)               => Some(t)
  case PermanentEffect.Gains(t, _)               => Some(t)
  case PermanentEffect.Cant(t, _)                => Some(t)
  case PermanentEffect.Cost(t, _)                => Some(t)
  case PermanentEffect.BasePower(t, _)           => Some(t)
  case PermanentEffect.BaseCost(t, _)            => Some(t)
  case PermanentEffect.PowerPerCount(t, _, _, _) => Some(t)
  case PermanentEffect.Negate(t, _)              => Some(t)
  case PermanentEffect.ExtraCost(t, _, _)        => Some(t)
  case PermanentEffect.ExtraCondition(t, _, _)   => Some(t)
  case PermanentEffect.CostInstead(t, _, _)      => Some(t)
  case PermanentEffect.HandCost(_, _) | PermanentEffect.CounterBonus(_, _) | PermanentEffect.ExtraCounter(_, _) |
       PermanentEffect.LifeValue(_) | PermanentEffect.Replace(_) => None // a replacement names its cards in its situation

// "for every `every` counted, `each`": e.g. +1000 for every 2 cards in your hand
private[optcg] def perCount(look: Lookup, controller: PlayerId, source: CardRef, count: Count, each: Int, every: Int): Int =
  each * (countOf(look, controller, source, count) / (every max 1))

private[optcg] def countOf(look: Lookup, controller: PlayerId, source: CardRef, count: Count): Int =
  val state = look.state
  def players(whose: Side) = sidesFor(controller, whose).map(state.players)
  count match
    case Count.HandCards(whose)  => players(whose).map(_.hand.size).sum
    case Count.LifeCards(whose)  => players(whose).map(_.life.size).sum
    case Count.TrashCards(whose) => players(whose).map(_.trash.size).sum
    case Count.DonCards(whose)   => players(whose).map(_.don).sum
    case Count.InPlay(filter)    => matchingWith(state, controller, source, filter, look).size

// --- Cards in the hand, and the Life value ---

// The permanent effects of `owner`'s cards in play that apply to no card in play, right now
private[optcg] def ownersEffects(state: GameState, owner: PlayerId): List[PermanentEffect] =
  current(state).applied.collect { case Applied(`owner`, _, e, None) => e }

// A card's cost in its owner's hand (2-7-6): printed, changed by their permanent effects, at least 0
// (1-3-6-2). Which cards an effect covers is read from printed values, so costs never depend on themselves.
private[optcg] def handCostOf(state: GameState, owner: PlayerId, card: Card): Option[Int] =
  costOf(card).map { printed =>
    val changes = ownersEffects(state, owner).collect {
      case PermanentEffect.HandCost(where, n) if where.forall(cardHolds(card, _)) => n
    }
    (printed + changes.sum) max 0
  }

// A Character's counter in its owner's hand (2-10-3): each (Symbol) Counter it has, printed or given,
// plus any bonus; with several, only the highest applies (2-10-4). 0 means it has none.
private[optcg] def counterOf(state: GameState, owner: PlayerId, card: Character): Int =
  val effects = ownersEffects(state, owner)
  val counters = Option.when(card.counter > 0)(card.counter).toList ++
    effects.collect { case PermanentEffect.ExtraCounter(where, v) if where.forall(cardHolds(card, _)) => v }
  val bonus = effects.collect { case PermanentEffect.CounterBonus(where, n) if where.forall(cardHolds(card, _)) => n }.sum
  if counters.isEmpty then 0 else counters.map(_ + bonus).max max 0

// The Life value of `owner`'s Leader (2-9-1): printed, made greater by effects (2-9-4), never less
private[optcg] def lifeValueOf(state: GameState, owner: PlayerId): Int =
  state.players(owner).leader.card.life + ownersEffects(state, owner).collect { case PermanentEffect.LifeValue(n) => n max 0 }.sum

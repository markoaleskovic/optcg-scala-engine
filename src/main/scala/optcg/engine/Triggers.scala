package optcg.engine

import optcg.model.*

// Auto effects (8-1-3-1): events -> triggers -> queue -> activate and resolve.
//
// Order (8-6): the triggers found in one batch of events become one group per player, the turn
// player's first. The queue is first in, first out, and triggers caused while resolving go to
// the back. That gives 8-6-1 (the non-turn player's pending effect resolves before the turn
// player's newly triggered one) and 8-6-1-1 (A, B pending; A triggers C; C comes after B).
// Within a group, its controller chooses which trigger resolves next (Question.OrderTriggers).

// The abilities on a card in play; None if it isn't in play
private[optcg] def abilitiesOf(state: GameState, owner: PlayerId, ref: CardRef): Option[List[Ability]] =
  abilitiesIn(state.players(owner), ref)

// The same for a side as one player sees it (the driver describes actions from a view)
private[optcg] def abilitiesIn(p: CardsInPlay, ref: CardRef): Option[List[Ability]] = findInPlay(p, ref).map(_.card.abilities)

// Every card a player has in play, for abilities and permanent effects: leader first, then
// characters in board order, then the Stage. (`ownCards` is the narrower list of cards with power:
// DON!!, counters and attacks only use those.)
private[optcg] def cardsInPlay(state: GameState, owner: PlayerId): List[CardRef] = allInPlay(state.players(owner)).map(_._1)

// Triggers for `timing` on one card in play; an invalid ability doesn't activate, so it isn't queued (8-2-1-1)
private[optcg] def triggersOn(state: GameState, owner: PlayerId, ref: CardRef, timing: Timing): List[Trigger] =
  abilitiesOf(state, owner, ref).getOrElse(Nil).zipWithIndex
    .filter((a, _) => a.timing == timing && abilityOn(state, owner, ref, a).isDefined)
    .map((a, i) => Trigger(owner, TriggerSource.InPlay(ref), a, i))

// Whose triggers come first in a batch: the turn player's (8-6-1), except at the start of the game,
// where the player who chose the turn order goes first (5-2-1-5-1)
private[optcg] def firstToAct(state: GameState, events: List[GameEvent]): PlayerId =
  events.collectFirst { case GameEvent.GameStarting(chooser) => chooser }.getOrElse(state.turn)

// The moments a batch of events brings, at which delayed effects (Effect.Later) happen
private[optcg] def momentsIn(events: List[GameEvent]): List[Moment] = events.flatMap {
  case GameEvent.BattleEnded(_, _, _) => List(Moment.EndOfThisBattle) // 7-1-5-2
  case GameEvent.EndPhase(_)          => List(Moment.EndOfThisTurn)   // 6-6-1-1
  case _                              => Nil
}

// The delayed effects waiting for `moment`, as triggers of their controllers
private[optcg] def delayedTriggers(state: GameState, moment: Moment): List[Trigger] =
  val timing = moment match
    case Moment.EndOfThisBattle => Timing.EndOfThisBattle
    case Moment.EndOfThisTurn   => Timing.EndOfYourTurn
  state.delayed.filter(_.at == moment).map(d => Trigger(d.controller, TriggerSource.Delayed(d.source), Ability(timing, d.effect)))

// The abilities that a batch of events triggers, the first player's first (firstToAct)
private[optcg] def collectTriggers(state: GameState, events: List[GameEvent]): List[Trigger] =
  val found = events.flatMap {
    case GameEvent.TurnStarted(player, _) =>
      // 6-2-2: the turn player's "at the start of your turn", then the other player's "at the start of
      // your opponent's turn"
      val other = opponent(player)
      cardsInPlay(state, player).flatMap(triggersOn(state, player, _, Timing.StartOfYourTurn)) ++
        cardsInPlay(state, other).flatMap(triggersOn(state, other, _, Timing.StartOfOpponentsTurn))
    case GameEvent.MainPhaseStarted(player) => // 6-5-1
      val other = opponent(player)
      cardsInPlay(state, player).flatMap(triggersOn(state, player, _, Timing.StartOfYourMainPhase)) ++
        cardsInPlay(state, other).flatMap(triggersOn(state, other, _, Timing.StartOfOpponentsMainPhase))
    case GameEvent.BattleEnded(player, attacker, target) =>
      // 7-1-5-2: the cards that battled (if still in play), then the delayed effects for this moment
      triggersOn(state, player, attacker, Timing.EndOfThisBattle) ++
        triggersOn(state, opponent(player), target, Timing.EndOfThisBattle) ++
        delayedTriggers(state, Moment.EndOfThisBattle)
    case GameEvent.GameStarting(chooser) => // 5-2-1-5-1: Leaders only, the chooser's first
      List(chooser, opponent(chooser)).flatMap(id => triggersOn(state, id, CardRef.Leader, Timing.StartOfGame))
    case GameEvent.CharacterPlayed(owner, id) =>
      triggersOn(state, owner, CardRef.Char(id), Timing.OnPlay)
    case GameEvent.StagePlayed(owner, id, _) =>
      triggersOn(state, owner, CardRef.Stage(id), Timing.OnPlay)
    case GameEvent.AttackDeclared(player, attacker, _) =>
      // the attacker's [When Attacking], then every defender card's [On Your Opponent's Attack]
      // (10-2-16-1); the turn-player-first sort below keeps that order
      val defender = opponent(player)
      triggersOn(state, player, attacker, Timing.WhenAttacking) ++
        cardsInPlay(state, defender).flatMap(triggersOn(state, defender, _, Timing.OnOpponentsAttack))
    case GameEvent.Blocked(player, id) =>
      triggersOn(state, player, CardRef.Char(id), Timing.OnBlock)
    case GameEvent.CharacterKOd(owner, card, changes) =>
      // 10-2-17-1: validity and conditions are checked now, against the card as it was on the field;
      // only abilities that pass are activated, and they resolve from the trash
      card.card.abilities.zipWithIndex
        .filter((a, _) => a.timing == Timing.OnKO && abilityNow(changes, a).exists(_.ability.conditions.forall(
                            conditionMet(state, owner, CardRef.Char(card.instanceId), Some(card.attachedDon), _, current(state)))))
        .map((a, i) => Trigger(owner, TriggerSource.KOd(card, changes), a, i))
    case GameEvent.EndPhase(player) =>
      // 6-6-1-1-2: all of the turn player's [End of Your Turn], then the other player's
      // [End of Your Opponent's Turn]; the turn-player-first sort keeps that order
      val other = opponent(player)
      cardsInPlay(state, player).flatMap(triggersOn(state, player, _, Timing.EndOfYourTurn)) ++
        cardsInPlay(state, other).flatMap(triggersOn(state, other, _, Timing.EndOfOpponentsTurn)) ++
        delayedTriggers(state, Moment.EndOfThisTurn)
    // nothing listens for these yet ("when you activate an Event" (8-5-4) would listen to EventActivated)
    case GameEvent.CardsDrawn(_, _) | GameEvent.DonAdded(_, _, _) |
         GameEvent.LeaderDamaged(_, _, _) | GameEvent.CardRested(_, _) | GameEvent.ReturnedToHand(_, _) |
         GameEvent.LookedAtTop(_, _) | GameEvent.RevealedToHand(_, _) | GameEvent.TrashedFromDeck(_, _) |
         GameEvent.PlacedOnDeck(_, _, _) | GameEvent.CardsMoved(_, _, _, _) | GameEvent.DonRested(_, _) |
         GameEvent.DonReturned(_, _) | GameEvent.EventActivated(_, _) | GameEvent.CounterUsed(_, _, _, _) |
         GameEvent.TriggerRevealed(_, _) |
         GameEvent.DeckShuffled(_) | GameEvent.Conceded(_) | GameEvent.CardSetActive(_, _) |
         GameEvent.DonGiven(_, _, _) | GameEvent.DonSetActive(_, _) | GameEvent.LookedAtLife(_, _, _) |
         GameEvent.LifeArranged(_, _, _) | GameEvent.MovedFromField(_, _, _, _) | // 8-4-5: no [On K.O.] outside the trash
         GameEvent.TriggerCardTrashed(_, _) | GameEvent.InfiniteLoop => Nil
  }
  // a [Once Per Turn] ability already used this turn can't activate (10-2-13-3), so it isn't
  // queued at all: otherwise a player could be asked to order effects that can't happen.
  // sortBy is stable, so each player's triggers keep the order they were found in.
  val first = firstToAct(state, events)
  found.filterNot(t => onceKeyOf(t).exists(state.usedOnce.contains))
    .sortBy(t => if t.controller == first then 0 else 1)

// The [Once Per Turn] key of a trigger's ability, if it has one
private[optcg] def onceKeyOf(t: Trigger): Option[OnceKey] =
  t.source match
    case TriggerSource.InPlay(r) => Option.when(t.ability.oncePerTurn)(OnceKey(t.controller, r, t.index))
    case TriggerSource.KOd(card, _) => Option.when(t.ability.oncePerTurn)(OnceKey(t.controller, CardRef.Char(card.instanceId), t.index))
    case TriggerSource.Delayed(_) => None // a delayed effect isn't an ability of the card

// Add a batch's triggers to the back of the queue, as one group per player, the first player's first.
// Delayed effects whose moment came are taken out of the waiting list: they're in the queue now.
private[optcg] def enqueue(state: GameState, events: List[GameEvent]): GameState =
  val triggers = collectTriggers(state, events)
  val first = firstToAct(state, events)
  val groups = List(first, opponent(first)).flatMap { player =>
    triggers.filter(_.controller == player) match
      case Nil  => None
      case mine => Some(TriggerGroup(player, mine))
  }
  val moments = momentsIn(events)
  val waiting = if moments.isEmpty then state else state.copy(delayed = state.delayed.filterNot(d => moments.contains(d.at)))
  if groups.isEmpty then waiting else waiting.copy(queue = waiting.queue ++ groups)

// The order only needs a decision if the group holds different triggers. Identical copies
// (same ability from the same source) can't be told apart, so they resolve without asking; their
// position on the card (`index`) doesn't make them different.
private[optcg] def triggerOrderMatters(triggers: List[Trigger]): Boolean = triggers.map(_.copy(index = 0)).distinct.size > 1

// Activate `t`, which was taken out of the front group: the rest of that group stays at the
// front, so it still comes before triggers caused in the meantime (8-6-1-1)
private[optcg] def activateFromGroup(state: GameState, group: TriggerGroup, t: Trigger, rest: List[TriggerGroup]): Outcome =
  val remaining = group.triggers.diff(List(t))
  val queue = if remaining.isEmpty then rest else group.copy(triggers = remaining) :: rest
  activate(state.copy(queue = queue), t)

// Queue the triggers caused by `o`'s events, then activate and resolve until the queue is
// empty or an effect waits for a decision (8-4-4). Every event (the original ones and those
// from resolving) is returned in order. A pending decision leaves the rest of the queue in the
// state; the next step continues it.
// Auto effects that keep causing each other with no decision would never stop: once a step has
// resolved `loopWatch` of them, each position is kept, and coming back to one is a loop no player can
// stop, a draw (11-1-1-1). Below that nothing is kept: no ordinary step resolves that many.
private[optcg] val loopWatch = 50

private[optcg] def resolveTriggers(o: Outcome): Outcome =
  @annotation.tailrec
  def drain(state: GameState, events: List[GameEvent], resolved: Int = 0, seen: Set[GameState] = Set.empty): Outcome =
    lazy val here = positionOf(state)
    if resolved > loopWatch && seen.contains(here) then Outcome(endlessLoop(state), events :+ GameEvent.InfiniteLoop)
    else if isOver(state) then Outcome(state.copy(queue = Nil, pending = None), events) // nothing resolves after the game ends
    else if state.pending.isDefined then Outcome(state, events)                   // wait for the decision
    else state.queue match
      case Nil => Outcome(state, events)
      case group :: rest if triggerOrderMatters(group.triggers) =>
        // the group's controller chooses which resolves next
        Outcome(asking(state, group.controller, Question.OrderTriggers(group.triggers),
                       Continuation(group.controller, CardRef.Leader, Nil)), events)
      case group :: rest =>
        val o = group.triggers match
          case t :: _ => activateFromGroup(state, group, t, rest)
          case Nil    => Outcome(state.copy(queue = rest))
        drain(enqueue(o.state, o.events), events ++ o.events, resolved + 1, if resolved > loopWatch then seen + here else seen)
  drain(enqueue(o.state, o.events), o.events)

// 8-4-1: an auto effect activates only if its source is still in play (8-1-3-1-3), it's still valid
// (8-2-1-1), all its conditions are met, added ones included (8-3-2-1, 8-3-2-2, 8-4-1-1) and its cost
// can be paid (8-3-1-3); then it resolves. [On K.O.] was already activated on the field (10-2-17-1),
// so it just resolves, with the changes it had there.
private[optcg] def activate(state: GameState, t: Trigger): Outcome = t.source match
  case TriggerSource.InPlay(ref) =>
    val don = donGivenTo(state, t.controller, ref)
    val now = if abilitiesOf(state, t.controller, ref).isDefined then abilityOn(state, t.controller, ref, t.ability) else None
    now match
      case Some(a) if a.ability.conditions.forall(conditionMet(state, t.controller, ref, don, _, current(state))) =>
        withCost(state, t.controller, ref, Some(ref), a, OnceKey(t.controller, ref, t.index))
      case _ => Outcome(state)
  case TriggerSource.KOd(card, changes) =>
    // the card is in the trash, so a cost like "rest this Character" can't be paid
    val ref = CardRef.Char(card.instanceId)
    abilityNow(changes, t.ability).fold(Outcome(state))(withCost(state, t.controller, ref, None, _, OnceKey(t.controller, ref, t.index)))
  case TriggerSource.Delayed(ref) => // an effect made earlier: it happens now, whether or not its card is still there
    resolve(state, t.controller, ref, t.ability.effect)

// Activate an ability whose timing and conditions are met:
// - [Once Per Turn] that was already used this turn: it can't activate again (10-2-13-3)
// - a cost that can't be paid: it doesn't activate (8-3-1-3). If only the cards in the hand stop it
//   (a trash cost with a condition), it's still asked, with "Yes" not offered (`canSayYes`): the
//   other player can't tell whether the hand could pay (C10).
// - "You may [cost]:" (8-3-1-4) or a "you may" effect: ask; a [Once Per Turn] ability only counts as
//   used on Yes, since No means it wasn't activated (8-1-2). Yes counts even if the payment then
//   fails partway (10-2-13-5).
// - otherwise it resolves now, and a [Once Per Turn] ability counts as used now
// With a cost that may be paid another way (8-3-1-7), "Yes" is followed by which way, among those
// that can be paid.
private[optcg] def withCost(state: GameState, controller: PlayerId, ref: CardRef, inPlay: Option[CardRef], now: AbilityNow,
             key: OnceKey): Outcome =
  val a = now.ability
  val once = Option.when(a.oncePerTurn)(key)
  val hasCost = now.costs.exists(_.nonEmpty)
  val payable = now.costs.filter(canPayByCounts(state, controller, inPlay, _))
  val asked: Option[Effect] =
    if hasCost then Some(payWith(payable, a.effect))
    else a.effect match
      case Effect.May(inner) => Some(inner)
      case _                 => None
  if once.exists(state.usedOnce.contains) then Outcome(state)
  else if hasCost && payable.isEmpty then Outcome(state)
  else asked match
    case Some(effect) => ask(state, controller, Question.YesNo(effect, once), Continuation(controller, ref, Nil))
    case None => resolve(markUsed(state, once), controller, ref, a.effect)

// May the decider answer Yes to "you may" `effect`? Only if the hand can pay the costs it starts
// with (withCost builds them as Pay steps in front of the effect).
// With several ways to pay, one of them is enough (and only those are offered: Action.ChooseOption).
private[optcg] def canSayYes(state: GameState, decider: PlayerId, effect: Effect): Boolean = effect match
  case Effect.WithCost(costs, _)  => enoughInHand(state, decider, costs)
  case Effect.ChooseOne(_, options) => options.exists(o => canSayYes(state, decider, o.effect))
  case Effect.Resume(rest)        => rest.remaining.headOption.forall(canSayYes(state, rest.controller, _)) // a replacement's cost
  case _                          => true

private[optcg] def markUsed(state: GameState, once: Option[OnceKey]): GameState =
  once.fold(state)(k => state.copy(usedOnce = state.usedOnce + k))

// `source` is the card the effect comes from, `givenDon` the DON!! given to it (None if it can't be
// found: an [On K.O.] source keeps what it had on the field). `look` is how filters read values.
private[optcg] def conditionMet(state: GameState, controller: PlayerId, source: CardRef, givenDon: Option[Int],
                                condition: Condition, look: Lookup): Boolean =
  condition match
    case Condition.DonAtLeast(x) => givenDon.exists(_ >= x)
    case Condition.YourTurn      => state.turn == controller
    case Condition.OpponentsTurn => state.turn != controller
    case Condition.LeaderMatches(where) =>
      matchingWith(state, controller, source, CardFilter(Side.Yours, Set(Kind.Leader), where), look).nonEmpty
    case Condition.CountAtLeast(filter, n) =>
      matchingWith(state, controller, source, filter, look).size >= n

// DON!! given to a card in play (6-5-5); None if it isn't in play
private[optcg] def donGivenTo(state: GameState, owner: PlayerId, ref: CardRef): Option[Int] =
  findInPlay(state.players(owner), ref).map(_.attachedDon)

// Stop and ask `decider` a question; `rest` runs after the answer
private[optcg] def asking(state: GameState, decider: PlayerId, question: Question, rest: Continuation): GameState =
  state.copy(pending = Some(Pending(decider, question, rest)))
private[optcg] def ask(state: GameState, decider: PlayerId, question: Question, rest: Continuation): Outcome =
  Outcome(asking(state, decider, question, rest))

// Run effects in order (8-3-1-1). Rule processing is immediate (9-1-2): once the game is over
// nothing more happens, so callers can always hand the rest of an effect here. If an effect waits
// for a decision, the effects after it are added to that decision's continuation, so they run once
// it's answered.
private[optcg] def resolveList(state: GameState, c: Continuation): Outcome = c.remaining match
  case _ if isOver(state) => Outcome(state)
  case Nil => Outcome(state)
  case e :: rest =>
    val o = resolve(state, c.controller, c.source, e)
    o.state.pending match
      case Some(p) => o.map(_.copy(pending = Some(p.andThen(c.copy(remaining = rest)))))
      case None    => o.flatMap(resolveList(_, c.copy(remaining = rest)))

// Carry out one effect for `controller`, from the card `source`
private[optcg] def resolve(state: GameState, controller: PlayerId, source: CardRef, effect: Effect): Outcome = effect match
  case Effect.Draw(n, false) => drawCards(state, controller, n).map(checkDefeat)
  // "draw up to n" (4-5-4): before each card the player may stop; nothing to ask once the deck is empty
  case Effect.Draw(n, true) =>
    upToOneAtATime(state, controller, source, n, state.players(controller).deck.size, Effect.Draw(1), Effect.Draw(_, upTo = true))
  case Effect.ShuffleDeck =>
    val p = state.players(controller)
    val (shuffled, seeded) = withRng(state)(Rng.shuffle(p.deck, _))
    Outcome(updatePlayer(seeded, controller)(_.copy(deck = shuffled))).emit(GameEvent.DeckShuffled(controller))
  case Effect.WinGame  => Outcome(state.copy(result = Some(GameResult.Winner(controller))))
  case Effect.LoseGame => Outcome(state.copy(result = Some(GameResult.Winner(opponent(controller)))))
  // "during this battle" means nothing outside a battle, so it doesn't apply then (and nothing is chosen)
  case e: TargetedEffect if durationOf(e).exists(expiryOf(state, controller, _).isEmpty) => Outcome(state)
  case e: TargetedEffect => withTargets(state, controller, source, e)
  // "at the end of this battle" means nothing outside a battle
  case Effect.Later(Moment.EndOfThisBattle, _) if state.battle.isEmpty => Outcome(state)
  case Effect.Later(at, effect) => Outcome(state.copy(delayed = state.delayed :+ Delayed(controller, source, effect, at)))
  case Effect.ForbidPlayer(whose, what, until) =>
    Outcome(expiryOf(state, controller, until).fold(state)(expiry =>
      state.copy(restrictions = state.restrictions ++ sidesFor(controller, whose).map(PlayerRestriction(_, what, expiry)))))
  case Effect.All(effects) => resolveList(state, Continuation(controller, source, effects))
  case Effect.TrashFromTop(n) => trashFromTop(state, controller, n).map(checkDefeat)
  case m: Effect.Move         => startMove(state, controller, m, Continuation(controller, source, Nil))
  case Effect.Pay(cost)       => payCost(state, controller, source, cost)
  case Effect.Resume(rest)    => resolveList(state, rest)
  case Effect.LookAtLife(whose, n) =>
    val owner = if whose == Side.Opponents then opponent(controller) else controller
    val looked = state.players(owner).life.take(n max 0)
    if looked.isEmpty then Outcome(state)
    else ask(state, controller, Question.ArrangeLife(owner, looked, Nil, Nil), Continuation(controller, source, Nil))
      .emit(GameEvent.LookedAtLife(controller, owner, looked.size))
  case Effect.ChooseOne(chooser, options) =>
    if options.isEmpty then Outcome(state)
    else
      val decider = if chooser == Side.Opponents then opponent(controller) else controller
      ask(state, decider, Question.ChooseOption(options), Continuation(controller, source, Nil))
  case Effect.By(whose, effect) => // for each player the turn player first (1-3-10)
    val players = List(state.turn, opponent(state.turn)).filter(sidesFor(controller, whose).contains)
    resolveList(state, Continuation(controller, source, players.map(Effect.AsPlayer(_, effect))))
  case Effect.AsPlayer(player, effect) => resolve(state, player, source, effect)
  case Effect.Happen(what, used)       => happen(state, what, used)
  case Effect.SendFromField(card, to, kod) => sendFromField(state, card, to, kod)
  case Effect.DealDamage(whose, n) =>
    resolveList(state, Continuation(controller, source, sidesFor(controller, whose).map(Effect.DamageTo(_, n))))
  // 9-2-1-1: damage to a Leader at 0 Life is a defeat condition (decided once, when the damage is
  // dealt, as in battle, 7-1-4-1-1-1); otherwise the Life cards go one at a time, [Trigger] included (4-6-2, 4-6-3)
  case Effect.DamageTo(player, n) =>
    if n <= 0 then Outcome(state)
    else if state.players(player).life.isEmpty then
      Outcome(state.copy(result = Some(GameResult.Winner(opponent(player))))).emit(GameEvent.LeaderDamaged(player, 0, banished = false))
    else takeLife(state, player, n, banish = false, Continuation(player, CardRef.Leader, Nil))
  case Effect.WithCost(Nil, effect)          => resolve(state, controller, source, effect)
  case Effect.WithCost(cost :: more, effect) =>
    // checked now, with the costs before it paid: if it falls short, the effect is off (8-3-1-3-1)
    val inFull = canPay(state, controller, Some(source), List(cost))
    val next = Effect.WithCost(more, if inFull then effect else Effect.All(Nil))
    resolveList(state, Continuation(controller, source, List(Effect.Pay(cost), next)))
  case Effect.TrashTriggerCard     => trashTriggerCard(state, controller)
  case Effect.PlayThis             => playTriggerCard(state, controller, source)
  case Effect.ActivateThisMain     => activateTriggerEvent(state, controller, source, Timing.Main)
  case Effect.ActivateThisCounter  => activateTriggerEvent(state, controller, source, Timing.Counter)
  case Effect.ContinueDamage(n)    => takeLife(state, controller, n, banish = false, Continuation(controller, source, Nil))
  case Effect.AddDon(n, rested, upTo) =>
    if upTo then upToOneAtATime(state, controller, source, n, donDeck(state.players(controller)),
                                Effect.AddDon(1, rested, upTo = false), Effect.AddDon(_, rested, upTo = true))
    else addDonFromDeck(state, controller, n, rested)
  case Effect.GiveDonTo(card, n, upTo) =>
    val available = restedInCost(state.players(controller))
    if upTo then upToOneAtATime(state, controller, source, n, available, Effect.GiveDonTo(card, 1, upTo = false), Effect.GiveDonTo(card, _, upTo = true))
    else giveDon(state, controller, card, n min available)
  case Effect.SetDonActive(n, upTo) =>
    val available = restedInCost(state.players(controller))
    if upTo then upToOneAtATime(state, controller, source, n, available, Effect.SetDonActive(1), Effect.SetDonActive(_, upTo = true))
    else
      val k = n min available
      if k <= 0 then Outcome(state)
      else Outcome(updatePlayer(state, controller)(p => p.copy(activeDon = p.activeDon + k))).emit(GameEvent.DonSetActive(controller, k))
  case Effect.RestDon(Side.Either, n, upTo) => // both players' DON!!, the controller's first
    resolveList(state, Continuation(controller, source, List(Effect.RestDon(Side.Yours, n, upTo), Effect.RestDon(Side.Opponents, n, upTo))))
  case Effect.RestDon(whose, n, upTo) =>
    val owner = if whose == Side.Opponents then opponent(controller) else controller
    val available = state.players(owner).activeDon
    if upTo then upToOneAtATime(state, controller, source, n, available, Effect.RestDon(whose, 1), Effect.RestDon(whose, _, upTo = true))
    else
      val k = n min available
      if k <= 0 then Outcome(state)
      else Outcome(updatePlayer(state, owner)(p => p.copy(activeDon = p.activeDon - k))).emit(GameEvent.DonRested(owner, k))
  case Effect.LookAtTop(n, take, restTo) =>
    startSearch(state, controller, n, take, restTo, Continuation(controller, source, Nil)).map(checkDefeat)
  case Effect.If(conditions, inner) =>
    // checked now, when the effect reaches it (8-3-3); a source in the trash has no DON!!
    val don = donGivenTo(state, controller, source)
    if conditions.forall(conditionMet(state, controller, source, don, _, current(state))) then resolve(state, controller, source, inner)
    else Outcome(state) // 4-10-1: the clause after a failed "if" doesn't happen
  case Effect.May(inner) =>
    // 8-1-2: the controller decides; nothing else resolves until they answer
    ask(state, controller, Question.YesNo(inner), Continuation(controller, source, Nil))

// --- Targets ---

// Find the targets of `effect`, then apply it. A Target.Choose asks the controller (8-4-4),
// unless the choice is forced or there is nothing to choose.
private[optcg] def withTargets(state: GameState, controller: PlayerId, source: CardRef, effect: TargetedEffect): Outcome =
  targetOf(effect) match
    case Target.Choose(filter, count, upTo) =>
      val candidates = matching(state, controller, source, filter)
      val max = count min candidates.size
      val min = if upTo then 0 else max // 8-4-4-1: as many as possible, unless "up to"
      if max == 0 then Outcome(state)   // nothing to choose
      else if canAutoPick(candidates, min) then applyTo(state, controller, source, effect, candidates)
      else ask(state, controller, Question.ChooseTargets(Selection(candidates, min, max), effect),
               Continuation(controller, source, Nil))
    case fixed => applyTo(state, controller, source, effect, fixedTargets(state, controller, source, fixed, current(state)))

// A choice is forced when the chooser must take every candidate. Then it's made automatically:
// no timing reacts to a card being chosen (8-1-3-1-1), restrictions are already applied in the
// candidate list, and reactions to the result (e.g. [On K.O.]) still happen when it applies.
// If a card ever reacts to being chosen, this is the one place to change.
private[optcg] def canAutoPick(candidates: List[Chosen], min: Int): Boolean = min == candidates.size

// The cards a Target means when no decision is needed, with their owners. Effects only apply
// to cards in play, so "This" on a card in the trash ([On K.O.]) means nothing.
// Target.Choose needs a decision and is handled by withTargets; a permanent effect can't
// choose (choices happen while an effect resolves, 8-4-4), so here it means nothing.
private[optcg] def fixedTargets(state: GameState, controller: PlayerId, source: CardRef, target: Target, look: Lookup): List[Chosen] =
  val targets = target match
    case Target.This              => List(Chosen(controller, source))
    case Target.YourLeader        => List(Chosen(controller, CardRef.Leader))
    case Target.AllYourCharacters => state.players(controller).board.map(c => Chosen(controller, CardRef.Char(c.instanceId)))
    case Target.AllMatching(f)    => matchingWith(state, controller, source, f, look)
    case Target.Choose(_, _, _)   => Nil
  targets.filter(cardAt(state, _).isDefined)

// Apply a targeted effect of `controller`'s to its targets, in the order chosen. A modifier belongs
// to the target's owner; its end is fixed now (expiryOf). Cards that have left the field in the
// meantime are skipped.
private[optcg] def applyTo(state: GameState, controller: PlayerId, source: CardRef, effect: TargetedEffect, targets: List[Chosen]): Outcome =
  def each(f: (GameState, Chosen) => Outcome): Outcome =
    targets.foldLeft(Outcome(state))((o, c) => o.flatMap(s => if cardAt(s, c).isDefined then f(s, c) else Outcome(s)))
  // a continuous effect; a Stage has a cost but no power or keywords (2-6-2), so only a cost change applies to it.
  // `change` may depend on the card, as it is when the effect applies (« Set Power to 0 », 4-12-1).
  def modify(until: Duration, costOnly: Boolean = false)(change: (GameState, Chosen) => Option[Change]): Outcome =
    expiryOf(state, controller, until) match
      case None         => Outcome(state)
      case Some(expiry) =>
        each((s, c) =>
          if c.ref.isInstanceOf[CardRef.Stage] && !costOnly then Outcome(s)
          else change(s, c).fold(Outcome(s))(ch => Outcome(addModifier(s, Modifier(c.owner, c.ref, ch, expiry)))))
  effect match
    case Effect.PowerMod(_, amount, until) => modify(until)((_, _) => Some(Change.Power(amount)))
    case Effect.Gain(_, keyword, until)    => modify(until)((_, _) => Some(Change.Gains(keyword)))
    case Effect.Forbid(_, r, until)        => modify(until)((_, _) => Some(Change.Cant(r)))
    case Effect.Negate(_, which, until)    => modify(until)((_, _) => Some(Change.Negate(which)))
    case Effect.CostMod(_, amount, until)  => modify(until, costOnly = true)((_, _) => Some(Change.Cost(amount)))
    case Effect.SetBasePower(_, v, until)  => modify(until)((_, _) => Some(Change.SetBasePower(v)))
    case Effect.SetBaseCost(_, v, until)   => modify(until, costOnly = true)((_, _) => Some(Change.SetBaseCost(v)))
    // 4-12-1: lower it by its power when the effect applies; at 0 or below, nothing happens (4-12-2)
    case Effect.SetPowerToZero(_, until)   =>
      modify(until)((s, c) => powerOf(s, c.owner, c.ref).filter(_ > 0).map(p => Change.Power(-p)))
    // the count is taken when the effect applies, and the amount stays for its duration
    case Effect.PowerPerCount(_, count, each, every, until) =>
      val amount = perCount(current(state), controller, source, count, each, every)
      modify(until)((_, _) => Some(Change.Power(amount)))
    // one card at a time, since a replacement effect may ask (8-1-3-4); only Characters are K.O.'d (10-2-1-2)
    case Effect.KO(_) =>
      val characters = targets.filter(_.ref.isInstanceOf[CardRef.Char])
      resolveList(state, Continuation(controller, source, characters.map(c => Effect.Happen(Happening.KO(c, inBattle = false, Some(controller)), Nil))))
    case Effect.Rest(_) =>
      each((s, c) =>
        if isRested(s, c) then Outcome(s) // already rested: nothing happens (1-3-2-1)
        else Outcome(updatePlayer(s, c.owner)(rest(_, c.ref))).emit(GameEvent.CardRested(c.owner, c.ref)))
    case Effect.SetActive(_) =>
      each((s, c) =>
        if !isRested(s, c) then Outcome(s)
        else Outcome(updatePlayer(s, c.owner)(updateInPlay(_, c.ref)(_.copy(rested = false)))).emit(GameEvent.CardSetActive(c.owner, c.ref)))
    case Effect.GiveDon(_, n, upTo) => // one target at a time, since "up to" asks; DON!! only go to a Leader or Character
      val givable = targets.filterNot(_.ref.isInstanceOf[CardRef.Stage])
      resolveList(state, Continuation(controller, source, givable.map(Effect.GiveDonTo(_, n, upTo))))
    case Effect.ReturnToHand(_) => // a Leader never leaves its area (3-6-3)
      val movable = targets.filterNot(_.ref == CardRef.Leader)
      resolveList(state, Continuation(controller, source, movable.map(c => Effect.Happen(Happening.Return(c, controller), Nil))))

// "Up to n" of something that happens one at a time (4-8-1): a "you may" before each one, so the player
// can stop at any count, and nothing is asked once nothing is left (`available`). `one` does it once,
// `more(k)` is the same "up to" for k more. Used by every "up to n" DON!! effect and "draw up to n".
private[optcg] def upToOneAtATime(state: GameState, controller: PlayerId, source: CardRef, n: Int, available: Int,
                   one: Effect, more: Int => Effect): Outcome =
  if n <= 0 || available <= 0 then Outcome(state)
  else ask(state, controller, Question.YesNo(if n == 1 then one else Effect.All(List(one, more(n - 1)))),
           Continuation(controller, source, Nil))

// Give `n` rested DON!! from the controller's cost area to `card`, if it's still in play (6-5-5).
// Rested DON!! leave the cost area, so `don` and `activeDon` don't change, only the card's attachedDon.
private[optcg] def giveDon(state: GameState, controller: PlayerId, card: Chosen, n: Int): Outcome =
  if n <= 0 || cardAt(state, card).isEmpty then Outcome(state)
  else Outcome(updatePlayer(state, card.owner)(updateInPlay(_, card.ref)(c => c.copy(attachedDon = c.attachedDon + n))))
         .emit(GameEvent.DonGiven(card.owner, card.ref, n))

// Move `owner`'s character to their hand (3-1-6: it's a new card from then on). Its DON!! go
// back to the cost area rested (6-5-5-4): `don` is unchanged and `activeDon` doesn't go up.
// Modifiers on it are dropped at the end of the step (dropStaleModifiers).
private[optcg] def returnToHand(state: GameState, owner: PlayerId, ref: CardRef): Outcome =
  findInPlay(state.players(owner), ref) match
    case None => Outcome(state)
    case Some(card) =>
      val returned = updatePlayer(state, owner) { p =>
        val left = ref match
          case CardRef.Char(id)  => p.copy(board = p.board.filterNot(_.instanceId == id))
          case CardRef.Stage(_)  => p.copy(stage = None)
          case CardRef.Leader    => p
        left.copy(hand = left.hand :+ card.card)
      }
      Outcome(returned).emit(GameEvent.ReturnedToHand(owner, card))

// The answer to a ChooseTargets: apply the effect to the chosen cards, then run the rest
private[optcg] def finishChoice(state: GameState, effect: TargetedEffect, chosen: List[Chosen], rest: Continuation): Outcome =
  applyTo(state, rest.controller, rest.source, effect, chosen).flatMap(resolveList(_, rest))

// Draw up to n cards: as many as the deck has (8-1-2, "to the extent possible")
private[optcg] def drawCards(state: GameState, player: PlayerId, n: Int): Outcome =
  val (drawn, rest) = draw(state.players(player).deck, n)
  if drawn.isEmpty then Outcome(state)
  else Outcome(updatePlayer(state, player)(p => p.copy(hand = p.hand ++ drawn, deck = rest)))
         .emit(GameEvent.CardsDrawn(player, drawn.size))

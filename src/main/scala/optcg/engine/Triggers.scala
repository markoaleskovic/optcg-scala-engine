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
def abilitiesOf(state: GameState, owner: PlayerId, ref: CardRef): Option[List[Ability]] =
  cardAt(state, Chosen(owner, ref)).map(_.abilities)

// Every card a player has in play, for abilities and permanent effects: leader first, then
// characters in board order, then the Stage. (`ownCards` is the narrower list of cards with power:
// DON!!, counters and attacks only use those.)
def cardsInPlay(state: GameState, owner: PlayerId): List[CardRef] =
  val p = state.players(owner)
  ownCards(p) ++ p.stage.map(s => CardRef.Stage(s.instanceId))

// Triggers for `timing` on one card in play
def triggersOn(state: GameState, owner: PlayerId, ref: CardRef, timing: Timing): List[Trigger] =
  abilitiesOf(state, owner, ref).getOrElse(Nil).zipWithIndex.filter(_._1.timing == timing)
    .map((a, i) => Trigger(owner, TriggerSource.InPlay(ref), a, i))

// The abilities that a batch of events triggers, turn player's first (8-6-1)
def collectTriggers(state: GameState, events: List[GameEvent]): List[Trigger] =
  val found = events.flatMap {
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
    case GameEvent.CharacterKOd(owner, card) =>
      // 10-2-17-1: conditions are checked now, against the card as it was on the field;
      // only abilities that pass are activated, and they resolve from the trash
      card.card.abilities.zipWithIndex
        .filter((a, _) => a.timing == Timing.OnKO &&
                          a.conditions.forall(conditionMet(state, owner, Some(card.attachedDon), _, powerOf(state, _, _))))
        .map((a, i) => Trigger(owner, TriggerSource.KOd(card), a, i))
    case GameEvent.EndPhase(player) =>
      // 6-6-1-1-2: all of the turn player's [End of Your Turn], then the other player's
      // [End of Your Opponent's Turn]; the turn-player-first sort keeps that order
      val other = opponent(player)
      cardsInPlay(state, player).flatMap(triggersOn(state, player, _, Timing.EndOfYourTurn)) ++
        cardsInPlay(state, other).flatMap(triggersOn(state, other, _, Timing.EndOfOpponentsTurn))
    // nothing listens for these yet ("at the start of your turn" (6-2-2) would use TurnStarted)
    // "when you activate an Event" (8-5-4) would listen to EventActivated
    case GameEvent.CardsDrawn(_, _) | GameEvent.TurnStarted(_, _) | GameEvent.DonAdded(_, _, _) |
         GameEvent.LeaderDamaged(_, _, _) | GameEvent.CardRested(_, _) | GameEvent.ReturnedToHand(_, _) |
         GameEvent.LookedAtTop(_, _) | GameEvent.RevealedToHand(_, _) | GameEvent.TrashedFromDeck(_, _) |
         GameEvent.PlacedOnDeck(_, _, _) | GameEvent.CardsMoved(_, _, _, _) | GameEvent.DonRested(_, _) |
         GameEvent.DonReturned(_, _) | GameEvent.EventActivated(_, _) | GameEvent.TriggerRevealed(_, _) |
         GameEvent.TriggerCardTrashed(_, _) => Nil
  }
  // a [Once Per Turn] ability already used this turn can't activate (10-2-13-3), so it isn't
  // queued at all: otherwise a player could be asked to order effects that can't happen.
  // sortBy is stable, so each player's triggers keep the order they were found in.
  found.filterNot(t => onceKeyOf(t).exists(state.usedOnce.contains))
    .sortBy(t => if t.controller == state.turn then 0 else 1)

// The [Once Per Turn] key of a trigger's ability, if it has one
def onceKeyOf(t: Trigger): Option[OnceKey] =
  val ref = t.source match
    case TriggerSource.InPlay(r) => r
    case TriggerSource.KOd(card) => CardRef.Char(card.instanceId)
  Option.when(t.ability.oncePerTurn)(OnceKey(t.controller, ref, t.index))

// Add a batch's triggers to the back of the queue, as one group per player, turn player's first
def enqueue(state: GameState, events: List[GameEvent]): GameState =
  val triggers = collectTriggers(state, events)
  val groups = List(state.turn, opponent(state.turn)).flatMap { player =>
    triggers.filter(_.controller == player) match
      case Nil  => None
      case mine => Some(TriggerGroup(player, mine))
  }
  if groups.isEmpty then state else state.copy(queue = state.queue ++ groups)

// The order only needs a decision if the group holds different triggers. Identical copies
// (same ability from the same source) can't be told apart, so they resolve without asking; their
// position on the card (`index`) doesn't make them different.
def triggerOrderMatters(triggers: List[Trigger]): Boolean = triggers.map(_.copy(index = 0)).distinct.size > 1

// Activate `t`, which was taken out of the front group: the rest of that group stays at the
// front, so it still comes before triggers caused in the meantime (8-6-1-1)
def activateFromGroup(state: GameState, group: TriggerGroup, t: Trigger, rest: List[TriggerGroup]): Outcome =
  val remaining = group.triggers.diff(List(t))
  val queue = if remaining.isEmpty then rest else group.copy(triggers = remaining) :: rest
  activate(state.copy(queue = queue), t)

// Queue the triggers caused by `o`'s events, then activate and resolve until the queue is
// empty or an effect waits for a decision (8-4-4). Every event (the original ones and those
// from resolving) is returned in order. A pending decision leaves the rest of the queue in the
// state; the next step continues it.
def resolveTriggers(o: Outcome): Outcome =
  @annotation.tailrec
  def drain(state: GameState, events: List[GameEvent]): Outcome =
    if isOver(state) then Outcome(state.copy(queue = Nil, pending = None), events) // nothing resolves after the game ends
    else if state.pending.isDefined then Outcome(state, events)                   // wait for the decision
    else state.queue match
      case Nil => Outcome(state, events)
      case group :: rest if triggerOrderMatters(group.triggers) =>
        // the group's controller chooses which resolves next
        Outcome(asking(state, group.controller, Question.OrderTriggers(group.triggers),
                       Continuation(group.controller, CardRef.Leader, Nil)), events)
      case group :: rest =>
        val resolved = group.triggers match
          case t :: _ => activateFromGroup(state, group, t, rest)
          case Nil    => Outcome(state.copy(queue = rest))
        drain(enqueue(resolved.state, resolved.events), events ++ resolved.events)
  drain(enqueue(o.state, o.events), o.events)

// 8-4-1: an auto effect activates only if its source is still in play (8-1-3-1-3), all its
// conditions are met (8-3-2-1, 8-4-1-1) and its cost can be paid (8-3-1-3); then it resolves.
// [On K.O.] was already activated on the field (10-2-17-1), so it just resolves.
def activate(state: GameState, t: Trigger): Outcome = t.source match
  case TriggerSource.InPlay(ref) =>
    val inPlay = abilitiesOf(state, t.controller, ref).isDefined
    val don = donGivenTo(state, t.controller, ref)
    if inPlay && t.ability.conditions.forall(conditionMet(state, t.controller, don, _, powerOf(state, _, _)))
    then withCost(state, t.controller, ref, Some(ref), t.ability, OnceKey(t.controller, ref, t.index))
    else Outcome(state)
  case TriggerSource.KOd(card) =>
    // the card is in the trash, so a cost like "rest this Character" can't be paid
    val ref = CardRef.Char(card.instanceId)
    withCost(state, t.controller, ref, None, t.ability, OnceKey(t.controller, ref, t.index))

// Activate an ability whose timing and conditions are met:
// - [Once Per Turn] that was already used this turn: it can't activate again (10-2-13-3)
// - a cost that can't be paid: it doesn't activate (8-3-1-3)
// - "You may [cost]:" (8-3-1-4) or a "you may" effect: ask; a [Once Per Turn] ability only counts as
//   used on Yes, since No means it wasn't activated (8-1-2). Yes counts even if the payment then
//   fails partway (10-2-13-5).
// - otherwise it resolves now, and a [Once Per Turn] ability counts as used now
def withCost(state: GameState, controller: PlayerId, ref: CardRef, inPlay: Option[CardRef], a: Ability,
             key: OnceKey): Outcome =
  val once = Option.when(a.oncePerTurn)(key)
  val asked: Option[Effect] =
    if a.cost.nonEmpty then Some(Effect.All(a.cost.map(Effect.Pay(_)) :+ a.effect))
    else a.effect match
      case Effect.May(inner) => Some(inner)
      case _                 => None
  if once.exists(state.usedOnce.contains) then Outcome(state)
  else if a.cost.nonEmpty && !canPay(state, controller, inPlay, a.cost) then Outcome(state)
  else asked match
    case Some(effect) => ask(state, controller, Question.YesNo(effect, once), Continuation(controller, ref, Nil))
    case None => resolve(markUsed(state, once), controller, ref, a.effect)

def markUsed(state: GameState, once: Option[OnceKey]): GameState =
  once.fold(state)(k => state.copy(usedOnce = state.usedOnce + k))

// `givenDon` is the DON!! given to the source card, None if it can't be found. `power` is how
// filters read power: powerOf, or (inside permanent effects) power before permanent effects.
def conditionMet(state: GameState, controller: PlayerId, givenDon: Option[Int], condition: Condition,
                 power: PowerLookup): Boolean =
  condition match
    case Condition.DonAtLeast(x) => givenDon.exists(_ >= x)
    case Condition.YourTurn      => state.turn == controller
    case Condition.OpponentsTurn => state.turn != controller
    case Condition.LeaderMatches(where) =>
      matchingWith(state, controller, CardFilter(Side.Yours, Set(Kind.Leader), where), power).nonEmpty
    case Condition.CountAtLeast(filter, n) =>
      matchingWith(state, controller, filter, power).size >= n

// DON!! given to a card in play (6-5-5); None if it isn't in play
def donGivenTo(state: GameState, owner: PlayerId, ref: CardRef): Option[Int] =
  val p = state.players(owner)
  ref match
    case CardRef.Leader   => Some(p.leaderDon)
    case CardRef.Char(id) => p.board.find(_.instanceId == id).map(_.attachedDon)
    case CardRef.Stage(id) => p.stage.filter(_.instanceId == id).map(_ => 0) // a Stage is never given DON!!

// Stop and ask `decider` a question; `rest` runs after the answer
def asking(state: GameState, decider: PlayerId, question: Question, rest: Continuation): GameState =
  state.copy(pending = Some(Pending(decider, question, rest)))
def ask(state: GameState, decider: PlayerId, question: Question, rest: Continuation): Outcome =
  Outcome(asking(state, decider, question, rest))

// Run effects in order (8-3-1-1). Rule processing is immediate (9-1-2): once the game is over
// nothing more happens, so callers can always hand the rest of an effect here. If an effect waits
// for a decision, the effects after it are added to that decision's continuation, so they run once
// it's answered.
def resolveList(state: GameState, c: Continuation): Outcome = c.remaining match
  case _ if isOver(state) => Outcome(state)
  case Nil => Outcome(state)
  case e :: rest =>
    val o = resolve(state, c.controller, c.source, e)
    o.state.pending match
      case Some(p) => o.map(_.copy(pending = Some(p.andThen(rest))))
      case None    => o.flatMap(resolveList(_, c.copy(remaining = rest)))

// Carry out one effect for `controller`, from the card `source`
def resolve(state: GameState, controller: PlayerId, source: CardRef, effect: Effect): Outcome = effect match
  case Effect.Draw(n) => drawCards(state, controller, n).map(checkDefeat)
  case e @ Effect.PowerMod(target, _, until) =>
    // "during this battle" means nothing outside a battle, so it doesn't apply then
    if until == Duration.ThisBattle && state.battle.isEmpty then Outcome(state)
    else withTargets(state, controller, source, e, target)
  case e @ Effect.KO(target)           => withTargets(state, controller, source, e, target)
  case e @ Effect.Rest(target)         => withTargets(state, controller, source, e, target)
  case e @ Effect.ReturnToHand(target) => withTargets(state, controller, source, e, target)
  case Effect.All(effects) => resolveList(state, Continuation(controller, source, effects))
  case Effect.TrashFromTop(n) => trashFromTop(state, controller, n).map(checkDefeat)
  case m: Effect.Move         => startMove(state, controller, m, Continuation(controller, source, Nil))
  case Effect.Pay(cost)       => payCost(state, controller, source, cost)
  case Effect.TrashTriggerCard     => trashTriggerCard(state, controller)
  case Effect.PlayThis             => playTriggerCard(state, controller, source)
  case Effect.ActivateThisMain     => activateTriggerMain(state, controller, source)
  case Effect.ContinueDamage(n)    => takeLife(state, controller, n, banish = false, Continuation(controller, source, Nil))
  case Effect.AddDon(n, rested, upTo) =>
    val available = donDeck(state.players(controller))
    if n <= 0 || available <= 0 then Outcome(state) // nothing left to add: no question
    else if upTo then
      // one DON!! per question, so "up to 2" can stop at 0, 1 or 2
      val one = Effect.AddDon(1, rested, upTo = false)
      val asked = if n == 1 then one else Effect.All(List(one, Effect.AddDon(n - 1, rested, upTo = true)))
      ask(state, controller, Question.YesNo(asked), Continuation(controller, source, Nil))
    else addDonFromDeck(state, controller, n, rested)
  case Effect.LookAtTop(n, take, restTo) =>
    startSearch(state, controller, n, take, restTo, Continuation(controller, source, Nil)).map(checkDefeat)
  case Effect.If(conditions, inner) =>
    // checked now, when the effect reaches it (8-3-3); a source in the trash has no DON!!
    val don = donGivenTo(state, controller, source)
    if conditions.forall(conditionMet(state, controller, don, _, powerOf(state, _, _))) then resolve(state, controller, source, inner)
    else Outcome(state) // 4-10-1: the clause after a failed "if" doesn't happen
  case Effect.May(inner) =>
    // 8-1-2: the controller decides; nothing else resolves until they answer
    ask(state, controller, Question.YesNo(inner), Continuation(controller, source, Nil))

// --- Targets ---

// Find the targets of `effect`, then apply it. A Target.Choose asks the controller (8-4-4),
// unless the choice is forced or there is nothing to choose.
def withTargets(state: GameState, controller: PlayerId, source: CardRef, effect: Effect, target: Target): Outcome =
  target match
    case Target.Choose(filter, count, upTo) =>
      val candidates = matching(state, controller, filter)
      val max = count min candidates.size
      val min = if upTo then 0 else max // 8-4-4-1: as many as possible, unless "up to"
      if max == 0 then Outcome(state)   // nothing to choose
      else if canAutoPick(candidates, min) then applyTo(state, effect, candidates)
      else ask(state, controller, Question.ChooseTargets(Selection(candidates, min, max), effect),
               Continuation(controller, source, Nil))
    case fixed => applyTo(state, effect, fixedTargets(state, controller, source, fixed, powerOf(state, _, _)))

// A choice is forced when the chooser must take every candidate. Then it's made automatically:
// no timing reacts to a card being chosen (8-1-3-1-1), restrictions are already applied in the
// candidate list, and reactions to the result (e.g. [On K.O.]) still happen when it applies.
// If a card ever reacts to being chosen, this is the one place to change.
def canAutoPick(candidates: List[Chosen], min: Int): Boolean = min == candidates.size

// The cards a Target means when no decision is needed, with their owners. Effects only apply
// to cards in play, so "This" on a card in the trash ([On K.O.]) means nothing.
// Target.Choose needs a decision and is handled by withTargets; a permanent effect can't
// choose (choices happen while an effect resolves, 8-4-4), so here it means nothing.
def fixedTargets(state: GameState, controller: PlayerId, source: CardRef, target: Target, power: PowerLookup): List[Chosen] =
  val targets = target match
    case Target.This              => List(Chosen(controller, source))
    case Target.YourLeader        => List(Chosen(controller, CardRef.Leader))
    case Target.AllYourCharacters => state.players(controller).board.map(c => Chosen(controller, CardRef.Char(c.instanceId)))
    case Target.AllMatching(f)    => matchingWith(state, controller, f, power)
    case Target.Choose(_, _, _)   => Nil
  targets.filter(cardAt(state, _).isDefined)

// Apply a targeted effect to its targets, in the order chosen. A modifier belongs to the
// target's owner. Cards that have left the field in the meantime are skipped.
def applyTo(state: GameState, effect: Effect, targets: List[Chosen]): Outcome =
  def each(f: (GameState, Chosen) => Outcome): Outcome =
    targets.foldLeft(Outcome(state))((o, c) => o.flatMap(s => if cardAt(s, c).isDefined then f(s, c) else Outcome(s)))
  effect match
    case Effect.PowerMod(_, amount, until) =>
      each((s, c) => Outcome(addModifier(s, Modifier(c.owner, c.ref, amount, until))))
    case Effect.KO(_) =>
      each((s, c) => c.ref match
        case CardRef.Char(id) => koCharacter(s, c.owner, id) // [On K.O.] fires for the card's owner
        case CardRef.Leader | CardRef.Stage(_) => Outcome(s)) // only Characters are K.O.'d (10-2-1-2)
    case Effect.Rest(_) =>
      each((s, c) =>
        if isRested(s, c) then Outcome(s)
        else Outcome(updatePlayer(s, c.owner)(rest(_, c.ref))).emit(GameEvent.CardRested(c.owner, c.ref)))
    case Effect.ReturnToHand(_) =>
      each((s, c) => c.ref match
        case CardRef.Char(id) => returnToHand(s, c.owner, id)
        case CardRef.Leader | CardRef.Stage(_) => Outcome(s)) // a Leader stays; Stages aren't returned yet
    case Effect.Draw(_) | Effect.All(_) | Effect.May(_) | Effect.If(_, _) | Effect.LookAtTop(_, _, _) |
         Effect.TrashFromTop(_) | Effect.Move(_, _, _, _, _, _) | Effect.Pay(_) | Effect.AddDon(_, _, _) |
         Effect.TrashTriggerCard | Effect.ContinueDamage(_) | Effect.PlayThis | Effect.ActivateThisMain => Outcome(state) // these have no targets in play

// Move `owner`'s character to their hand (3-1-6: it's a new card from then on). Its DON!! go
// back to the cost area rested (6-5-5-4): `don` is unchanged and `activeDon` doesn't go up.
// Modifiers on it are dropped at the end of the step (dropStaleModifiers).
def returnToHand(state: GameState, owner: PlayerId, instanceId: String): Outcome =
  state.players(owner).board.find(_.instanceId == instanceId) match
    case None => Outcome(state)
    case Some(card) =>
      val returned = updatePlayer(state, owner)(p =>
        p.copy(board = p.board.filterNot(_.instanceId == instanceId), hand = p.hand :+ card.card))
      Outcome(returned).emit(GameEvent.ReturnedToHand(owner, card))

// The answer to a ChooseTargets: apply the effect to the chosen cards, then run the rest
def finishChoice(state: GameState, effect: Effect, chosen: List[Chosen], rest: Continuation): Outcome =
  applyTo(state, effect, chosen).flatMap(resolveList(_, rest))

// Draw up to n cards: as many as the deck has (8-1-2, "to the extent possible")
def drawCards(state: GameState, player: PlayerId, n: Int): Outcome =
  val (drawn, rest) = draw(state.players(player).deck, n)
  if drawn.isEmpty then Outcome(state)
  else Outcome(updatePlayer(state, player)(p => p.copy(hand = p.hand ++ drawn, deck = rest)))
         .emit(GameEvent.CardsDrawn(player, drawn.size))

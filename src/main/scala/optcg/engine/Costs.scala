package optcg.engine

import optcg.model.*

// Activation costs (8-3-1). An auto ability with a cost activates as "you may: pay, then the
// effect" (8-3-1-4): a "you may" question for Effect.WithCost(costs, effect). Costs are paid in order
// (8-3-1-1). An ability whose cost can't be paid doesn't activate at all (8-3-1-3). Once the
// player has chosen to pay, they pay in full: declining is the "No" to the question.

// Can every cost be paid now? Costs that use the same thing are counted together.
// `source` is the card the ability is on, None if it's not in play (e.g. [On K.O.]).
private[optcg] def canPay(state: GameState, controller: PlayerId, source: Option[CardRef], costs: List[Cost]): Boolean =
  canPayByCounts(state, controller, source, costs) && enoughInHand(state, controller, costs)

// The part of canPay both players can check: the card to rest, DON!!, how many cards are in the hand
private[optcg] def canPayByCounts(state: GameState, controller: PlayerId, source: Option[CardRef], costs: List[Cost]): Boolean =
  val p = state.players(controller)
  val restDon = costs.collect { case Cost.RestDon(n) => n }.sum
  val minus   = costs.collect { case Cost.DonMinus(n) => n }.sum
  val trashed = costs.collect { case t: Cost.TrashFromHand => t.n }.sum
  val restThisOk = !costs.contains(Cost.RestThis) ||
    source.exists(ref => cardAt(state, Chosen(controller, ref)).isDefined && !isRested(state, Chosen(controller, ref)))
  restThisOk && p.activeDon >= restDon && p.don >= restDon + minus && trashed <= p.hand.size

// The part only the hand's owner can check (3-4-3): enough cards in it match each trash cost
private[optcg] def enoughInHand(state: GameState, controller: PlayerId, costs: List[Cost]): Boolean =
  val hand = state.players(controller).hand
  costs.forall {
    case t: Cost.TrashFromHand => hand.count(c => t.where.forall(handCardHolds(state, controller, c, _))) >= t.n
    case _                     => true
  }

// The rested DON!! in a player's cost area: the ones that are neither active nor given to a card
private[optcg] def restedInCost(p: Player): Int = p.don - p.activeDon - allInPlay(p).map(_._2.attachedDon).sum

// Pay one cost, as much of it as can be paid (8-3-1-3-1: Effect.WithCost decides whether the effect
// still happens). RestThis and ① need no choice; trashing from hand and DON!! −X may ask.
private[optcg] def payCost(state: GameState, controller: PlayerId, source: CardRef, cost: Cost): Outcome = cost match
  case Cost.RestThis =>
    val c = Chosen(controller, source)
    if cardAt(state, c).isEmpty || isRested(state, c) then Outcome(state)
    else Outcome(updatePlayer(state, controller)(rest(_, source))).emit(GameEvent.CardRested(controller, source))
  case Cost.RestDon(n) =>
    val rested = n min state.players(controller).activeDon
    if rested <= 0 then Outcome(state)
    else Outcome(updatePlayer(state, controller)(p => p.copy(activeDon = p.activeDon - rested))).emit(GameEvent.DonRested(controller, rested))
  case Cost.DonMinus(n) =>
    returnDon(state, controller, n, Continuation(controller, source, Nil))
  case Cost.TrashFromHand(n, where) =>
    // exactly n, or every match if there are fewer (8-3-1-3-1): the player already chose to pay, so
    // 8-4-4-2's "choose none" doesn't apply here
    val hand = state.players(controller).hand
    val candidates = hand.indices.toList.filter(i => where.forall(handCardHolds(state, controller, hand(i), _)))
    val k = n min candidates.size
    // always asked while the hand has cards, even with only one way to choose: the hand is secret (C10)
    if hand.isEmpty then Outcome(state)
    else ask(state, controller, Question.ChooseCards(controller, Zone.Hand, hand, Selection(candidates, k, k), Destination.Trash),
             Continuation(controller, source, Nil))

// Where a player has DON!! on the field right now, in a fixed order
private[optcg] def donSources(p: Player): List[DonSource] =
  Option.when(restedInCost(p) > 0)(DonSource.CostRested).toList ++
    Option.when(p.activeDon > 0)(DonSource.CostActive) ++
    allInPlay(p).collect { case (ref, c) if c.attachedDon > 0 => DonSource.Given(ref) }

// DON!! −X (8-3-1-6): return `n` DON!! one at a time. The player chooses where from, unless there's
// no real choice: only one place has DON!!, or all of them have to go.
private[optcg] def returnDon(state: GameState, player: PlayerId, n: Int, rest: Continuation): Outcome =
  val p = state.players(player)
  val sources = donSources(p)
  if n <= 0 || sources.isEmpty then resolveList(state, rest)
  else if sources.size == 1 || p.don <= n then
    returnOneDon(state, player, sources.head).flatMap(returnDon(_, player, n - 1, rest))
  else ask(state, player, Question.ReturnDon(n, sources), rest)

// One DON!! back to the DON!! deck: `don` goes down, and so does the count it came from
private[optcg] def returnOneDon(state: GameState, player: PlayerId, from: DonSource): Outcome =
  val updated = updatePlayer(state, player) { p =>
    val fewer = p.copy(don = p.don - 1)
    from match
      case DonSource.CostActive => fewer.copy(activeDon = p.activeDon - 1)
      case DonSource.CostRested => fewer
      case DonSource.Given(ref) => updateInPlay(fewer, ref)(c => c.copy(attachedDon = c.attachedDon - 1))
  }
  Outcome(updated).emit(GameEvent.DonReturned(player, from))

// DON!! cards still in the DON!! deck (5-1-2: 10 in all, `maxDon` on the Leader)
private[optcg] def donDeck(p: Player): Int = p.leader.card.maxDon - p.don

// Add up to `n` DON!! from the DON!! deck to the cost area, as many as it still holds (6-4-1 to 6-4-3
// in the DON!! Phase, or an effect). Active ones can be used at once; rested ones from the next refresh.
private[optcg] def addDonFromDeck(state: GameState, player: PlayerId, n: Int, rested: Boolean): Outcome =
  val added = math.min(n, donDeck(state.players(player))) max 0
  if added == 0 then Outcome(state)
  else
    val withDon = updatePlayer(state, player)(p =>
      p.copy(don = p.don + added, activeDon = if rested then p.activeDon else p.activeDon + added))
    Outcome(withDon).emit(GameEvent.DonAdded(player, added, rested))

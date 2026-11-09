package optcg.engine

import optcg.model.*

// Activation costs (8-3-1). An auto ability with a cost activates as "you may: pay, then the
// effect" (8-3-1-4): Effect.May(Effect.All(costs.map(Pay) :+ effect)). Costs are paid in order
// (8-3-1-1). An ability whose cost can't be paid doesn't activate at all (8-3-1-3). Once the
// player has chosen to pay, they pay in full: declining is the "No" to the question.

// Can every cost be paid now? Costs that use the same thing are counted together.
// `source` is the card the ability is on, None if it's not in play (e.g. [On K.O.]).
def canPay(state: GameState, controller: PlayerId, source: Option[CardRef], costs: List[Cost]): Boolean =
  val p = state.players(controller)
  val restDon = costs.collect { case Cost.RestDon(n) => n }.sum
  val minus   = costs.collect { case Cost.DonMinus(n) => n }.sum
  val trash   = costs.collect { case t: Cost.TrashFromHand => t }
  val restThisOk = !costs.contains(Cost.RestThis) ||
    source.exists(ref => cardAt(state, Chosen(controller, ref)).isDefined && !isRested(state, Chosen(controller, ref)))
  val trashOk = trash.map(_.n).sum <= p.hand.size &&
    trash.forall(t => p.hand.count(c => t.where.forall(cardHolds(c, _))) >= t.n)
  restThisOk && p.activeDon >= restDon && p.don >= restDon + minus && trashOk

// The rested DON!! in a player's cost area: the ones that are neither active nor given to a card
def restedInCost(p: Player): Int = p.don - p.activeDon - p.leaderDon - p.board.map(_.attachedDon).sum

// Pay one cost. RestThis and ① need no choice; trashing from hand and DON!! −X may ask.
def payCost(state: GameState, controller: PlayerId, source: CardRef, cost: Cost): Outcome = cost match
  case Cost.RestThis =>
    val c = Chosen(controller, source)
    if cardAt(state, c).isEmpty || isRested(state, c) then Outcome(state)
    else Outcome(updatePlayer(state, controller)(rest(_, source))).emit(GameEvent.CardRested(controller, source))
  case Cost.RestDon(n) =>
    Outcome(updatePlayer(state, controller)(p => p.copy(activeDon = p.activeDon - n))).emit(GameEvent.DonRested(controller, n))
  case Cost.DonMinus(n) =>
    returnDon(state, controller, n, Continuation(controller, source, Nil))
  case Cost.TrashFromHand(n, where) =>
    // exactly n: the player already chose to pay, so 8-4-4-2's "choose none" doesn't apply here
    val hand = state.players(controller).hand
    val candidates = hand.indices.toList.filter(i => where.forall(cardHolds(hand(i), _)))
    val rest = Continuation(controller, source, Nil)
    if forcedPick(hand, candidates, n, n) then finishMove(state, controller, Zone.Hand, Destination.Trash, hand, candidates.take(n), rest)
    else Outcome(state.copy(pending = Some(
      Pending.ChooseCards(controller, controller, Zone.Hand, hand, candidates, n, n, Nil, Destination.Trash, rest))))

// Where a player has DON!! on the field right now, in a fixed order
def donSources(p: Player): List[DonSource] =
  List(
    Option.when(restedInCost(p) > 0)(DonSource.CostRested),
    Option.when(p.activeDon > 0)(DonSource.CostActive),
    Option.when(p.leaderDon > 0)(DonSource.Given(CardRef.Leader))
  ).flatten ++ p.board.filter(_.attachedDon > 0).map(c => DonSource.Given(CardRef.Char(c.instanceId)))

// DON!! −X (8-3-1-6): return `n` DON!! one at a time. The player chooses where from, unless there's
// no real choice: only one place has DON!!, or all of them have to go.
def returnDon(state: GameState, player: PlayerId, n: Int, rest: Continuation): Outcome =
  val p = state.players(player)
  val sources = donSources(p)
  if n <= 0 || sources.isEmpty then continueAfter(state, rest)
  else if sources.size == 1 || p.don <= n then
    returnOneDon(state, player, sources.head).flatMap(returnDon(_, player, n - 1, rest))
  else Outcome(state.copy(pending = Some(Pending.ReturnDon(player, n, sources, rest))))

// One DON!! back to the DON!! deck: `don` goes down, and so does the count it came from
def returnOneDon(state: GameState, player: PlayerId, from: DonSource): Outcome =
  val updated = updatePlayer(state, player) { p =>
    val fewer = p.copy(don = p.don - 1)
    from match
      case DonSource.CostActive               => fewer.copy(activeDon = p.activeDon - 1)
      case DonSource.CostRested               => fewer
      case DonSource.Given(CardRef.Leader)    => fewer.copy(leaderDon = p.leaderDon - 1)
      case DonSource.Given(CardRef.Char(id))  => updateChar(fewer, id)(c => c.copy(attachedDon = c.attachedDon - 1))
      case DonSource.Given(CardRef.Stage(_))  => p // never offered: a Stage can't be given DON!! (6-5-5-1)
  }
  Outcome(updated).emit(GameEvent.DonReturned(player, from))

// DON!! cards still in the DON!! deck (5-1-2: 10 in all, `maxDon` on the Leader)
def donDeck(p: Player): Int = p.leader.maxDon - p.don

// Add up to `n` DON!! from the DON!! deck to the cost area, as many as it still holds (6-4-1 to 6-4-3
// in the DON!! Phase, or an effect). Active ones can be used at once; rested ones from the next refresh.
def addDonFromDeck(state: GameState, player: PlayerId, n: Int, rested: Boolean): Outcome =
  val added = math.min(n, donDeck(state.players(player))) max 0
  if added == 0 then Outcome(state)
  else
    val withDon = updatePlayer(state, player)(p =>
      p.copy(don = p.don + added, activeDon = if rested then p.activeDon else p.activeDon + added))
    Outcome(withDon).emit(GameEvent.DonAdded(player, added, rested))

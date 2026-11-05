package optcg.engine

import optcg.model.*

// Auto effects (8-1-3-1): events -> triggers -> queue -> activate and resolve.
//
// Order (8-6): triggers found in one batch of events are queued with the turn player's first.
// The queue is first in, first out, and triggers caused while resolving go to the back. That
// gives both 8-6-1 (the non-turn player's pending effect resolves before the turn player's
// newly triggered one) and 8-6-1-1 (A, B pending; A triggers C; C comes after B).
// Known deviation until 4d: a player's simultaneous triggers come in a fixed order (leader
// first, then board order) instead of the order that player chooses.

// The abilities on a card in play; None if it isn't in play
def abilitiesOf(state: GameState, owner: PlayerId, ref: CardRef): Option[List[Ability]] =
  val p = state.players(owner)
  ref match
    case CardRef.Leader   => Some(p.leader.abilities)
    case CardRef.Char(id) => p.board.find(_.instanceId == id).map(_.card.abilities)

// Every card a player has in play: leader first, then characters in board order
def cardsInPlay(state: GameState, owner: PlayerId): List[CardRef] = ownCards(state.players(owner))

// Triggers for `timing` on one card
def triggersOn(state: GameState, owner: PlayerId, ref: CardRef, timing: Timing): List[Trigger] =
  abilitiesOf(state, owner, ref).getOrElse(Nil).filter(_.timing == timing).map(Trigger(owner, ref, _))

// The abilities that a batch of events triggers, turn player's first (8-6-1)
def collectTriggers(state: GameState, events: List[GameEvent]): List[Trigger] =
  val found = events.flatMap {
    case GameEvent.CharacterPlayed(owner, id) =>
      triggersOn(state, owner, CardRef.Char(id), Timing.OnPlay)
    case GameEvent.AttackDeclared(player, attacker, _) =>
      // the attacker's [When Attacking], then every defender card's [On Your Opponent's Attack]
      // (10-2-16-1); the turn-player-first sort below keeps that order
      val defender = opponent(player)
      triggersOn(state, player, attacker, Timing.WhenAttacking) ++
        cardsInPlay(state, defender).flatMap(triggersOn(state, defender, _, Timing.OnOpponentsAttack))
    case GameEvent.Blocked(player, id) =>
      triggersOn(state, player, CardRef.Char(id), Timing.OnBlock)
    case GameEvent.CardsDrawn(_, _) => Nil
  }
  // sortBy is stable, so each player's triggers keep the order they were found in
  found.sortBy(t => if t.controller == state.turn then 0 else 1)

def enqueue(state: GameState, events: List[GameEvent]): GameState =
  collectTriggers(state, events) match
    case Nil      => state
    case triggers => state.copy(queue = state.queue ++ triggers)

// Queue the triggers caused by `o`'s events, then activate and resolve until the queue is
// empty. Every event (the original ones and those from resolving) is returned in order.
def resolveTriggers(o: Outcome): Outcome =
  @annotation.tailrec
  def drain(state: GameState, events: List[GameEvent]): Outcome =
    if isOver(state) then Outcome(state.copy(queue = Nil), events) // nothing resolves after the game ends
    else state.queue match
      case Nil => Outcome(state, events)
      case t :: rest =>
        val resolved = activate(state.copy(queue = rest), t)
        drain(enqueue(resolved.state, resolved.events), events ++ resolved.events)
  drain(enqueue(o.state, o.events), o.events)

// 8-4-1: an auto effect activates only if its source is still in play (8-1-3-1-3)
// and all its conditions are met (8-3-2-1, 8-4-1-1); then it resolves.
def activate(state: GameState, t: Trigger): Outcome =
  val sourceInPlay = abilitiesOf(state, t.controller, t.source).isDefined
  if sourceInPlay && t.ability.conditions.forall(conditionMet(state, t.controller, t.source, _))
  then resolve(state, t.controller, t.source, t.ability.effect)
  else Outcome(state)

def conditionMet(state: GameState, controller: PlayerId, source: CardRef, condition: Condition): Boolean =
  condition match
    case Condition.DonAtLeast(x) => donGivenTo(state, controller, source).exists(_ >= x)
    case Condition.YourTurn      => state.turn == controller
    case Condition.OpponentsTurn => state.turn != controller

// DON!! given to a card in play (6-5-5); None if it isn't in play
def donGivenTo(state: GameState, owner: PlayerId, ref: CardRef): Option[Int] =
  val p = state.players(owner)
  ref match
    case CardRef.Leader   => Some(p.leaderDon)
    case CardRef.Char(id) => p.board.find(_.instanceId == id).map(_.attachedDon)

// Carry out an effect for `controller`, from the card `source`. Rule processing is immediate
// (9-1-2): defeat is checked after every part, and the rest doesn't happen once the game is over.
def resolve(state: GameState, controller: PlayerId, source: CardRef, effect: Effect): Outcome = effect match
  case Effect.Draw(n) => drawCards(state, controller, n).map(checkDefeat)
  case Effect.PowerMod(target, amount, until) =>
    // "during this battle" means nothing outside a battle, so it doesn't apply then
    if until == Duration.ThisBattle && state.battle.isEmpty then Outcome(state)
    else
      val refs = target match
        case Target.This              => List(source)
        case Target.YourLeader        => List(CardRef.Leader)
        case Target.AllYourCharacters => state.players(controller).board.map(c => CardRef.Char(c.instanceId))
      Outcome(refs.foldLeft(state)((s, ref) => addModifier(s, Modifier(controller, ref, amount, until))))
  case Effect.All(effects) =>
    effects.foldLeft(Outcome(state)) { (o, e) =>
      if isOver(o.state) then o else o.flatMap(resolve(_, controller, source, e))
    }

// Draw up to n cards: as many as the deck has (8-1-2, "to the extent possible")
def drawCards(state: GameState, player: PlayerId, n: Int): Outcome =
  val (drawn, rest) = draw(state.players(player).deck, n)
  if drawn.isEmpty then Outcome(state)
  else Outcome(updatePlayer(state, player)(p => p.copy(hand = p.hand ++ drawn, deck = rest)))
         .emit(GameEvent.CardsDrawn(player, drawn.size))

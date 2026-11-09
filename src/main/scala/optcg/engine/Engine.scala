package optcg.engine

import optcg.model.*
import Outcome.noEvents

// The engine's entry point: the new state plus everything that happened, in order.
// For a GUI, network server or AI. Events are never kept in the state.
def stepWithEvents(state: GameState, action: Action): Either[GameError, Outcome] =
  if isOver(state) then Left(GameError.GameOver)
  else applyAction(state, action).map { o =>
    // rule processing first, so a player who has already lost triggers nothing (9-1-2)
    runUntilDecision(o.map(checkDefeat)).map(dropStaleModifiers).map(checkDefeat)
  }

// After an action: resolve the auto effects it caused, then, if the game is at a point that
// moves on by itself (see `proceed`), take that rules step and resolve what it caused, and so
// on until a player has to act. Each round only scans the events that are new in that round,
// so no trigger fires twice.
def runUntilDecision(fresh: Outcome): Outcome =
  @annotation.tailrec
  def loop(fresh: Outcome, earlier: List[GameEvent]): Outcome =
    val resolved = resolveTriggers(fresh)
    val events = earlier ++ resolved.events
    // the game ends at once (9-1-2): nothing proceeds, and an open battle just closes
    if isOver(resolved.state) then Outcome(endBattle(resolved.state), events)
    // a decision is pending: stop here; the Attack step, End of the Battle or End Phase waits (C1)
    else if resolved.state.pending.isDefined then Outcome(resolved.state, events)
    else proceed(resolved.state) match
      case Some(next) => loop(next, events)
      case None       => Outcome(resolved.state, events)
  loop(fresh, Nil)

// The next rules step when no player input is needed, or None when a player must act
def proceed(state: GameState): Option[Outcome] = state.battle match
  case Some(b) if b.step == BattleStep.Attack      => Some(Outcome(endAttackStep(state, b)))
  case Some(b) if b.step == BattleStep.EndOfBattle => Some(Outcome(endBattle(state)))
  case None if state.phase == Phase.End            => Some(finishTurn(state))
  case _                                           => None

// End of the Attack Step, after its auto effects resolved (7-1-1-3):
// - if the attacker or target moved areas, go to the End of the Battle (7-1-1-4)
// - otherwise the Block Step, which only pauses for a usable [Blocker]. The board is public, so
//   skipping it reveals nothing. (The Counter Step always pauses: skipping it would reveal that
//   the defender has no counters in hand.)
def endAttackStep(state: GameState, battle: Battle): GameState =
  val stillThere = powerOf(state, state.turn, battle.attacker).isDefined &&
                   powerOf(state, opponent(state.turn), battle.target).isDefined
  if !stillThere then endBattle(state)
  else
    val next = if blockers(state, battle).isEmpty then BattleStep.Counter else BattleStep.Block
    state.copy(battle = Some(battle.copy(step = next)))

// The same, for callers that only need the state (tests, the text driver)
def step(state: GameState, action: Action): Either[GameError, GameState] =
  stepWithEvents(state, action).map(_.state)

def applyAction(state: GameState, action: Action): Either[GameError, Outcome] =
  state.pregame match
    case Some(pg) => pregameStep(state, pg, action)
    case None => state.pending match
      case Some(p) => pendingStep(state, p, action) // answers come first, in any phase or battle step
      case None =>
        if state.phase != Phase.Main then Left(GameError.WrongPhase(Phase.Main, state.phase))
        else state.battle match
          case Some(battle) => battleStep(state, battle, action)
          case None => mainStep(state, action)

def mainStep(state: GameState, action: Action): Either[GameError, Outcome] = action match
  case Action.EndTurn                          => Right(enterPhase(Phase.End, state))
  case Action.PlayCharacter(cardId, replacing) => playCharacter(state, cardId, replacing)
  case Action.PlayStage(cardId)                => playStage(state, cardId)
  case Action.Attack(a, t)                     => attackWith(state, a, t)
  case Action.AttachDon(target)                => attachDon(state, target).noEvents
  case Action.Activate(ref, index)             => activateAbility(state, ref, index)
  case Action.ActivateEvent(cardId)            => activateEvent(state, state.turn, cardId, Timing.Main)
  case Action.Block(_) | Action.NoBlock | Action.Counter(_, _) | Action.NoCounter => Left(GameError.NoBattle)
  case Action.GoFirst | Action.GoSecond | Action.Mulligan | Action.KeepHand => Left(GameError.NotInSetup)
  case Action.Yes | Action.No | Action.Select(_, _) | Action.DoneSelecting | Action.ResolveFirst(_) |
       Action.Pick(_) | Action.PlaceNext(_) | Action.ReturnDon(_) => Left(GameError.NoDecision)

// An answer to the pending decision (8-4-4). The decision is cleared, then the rest of the
// effect runs; runUntilDecision then continues with the queue and the turn.
def pendingStep(state: GameState, p: Pending, action: Action): Either[GameError, Outcome] =
  val cleared = state.copy(pending = None)
  (p, action) match
    case (Pending.YesNo(_, effect, rest, once), Action.Yes) =>
      Right(resolveList(markUsed(cleared, once), rest.copy(remaining = effect :: rest.remaining)))
    case (Pending.YesNo(_, _, rest, _), Action.No)       => Right(resolveList(cleared, rest))
    case (p: Pending.ChooseTargets, Action.Select(owner, ref)) =>
      val pick = Chosen(owner, ref)
      if !p.candidates.contains(pick) || p.chosen.contains(pick) then Left(GameError.IllegalSelection(owner, ref))
      else
        val chosen = p.chosen :+ pick
        // at the maximum there is nothing left to decide, so the effect applies at once
        if chosen.size == p.max then Right(finishChoice(cleared, p, chosen))
        else Right(Outcome(state.copy(pending = Some(p.copy(chosen = chosen)))))
    case (p: Pending.ChooseTargets, Action.DoneSelecting) =>
      if p.chosen.size < p.min then Left(GameError.SelectionIncomplete(p.min))
      else Right(finishChoice(cleared, p, p.chosen))
    case (p: Pending.Search, Action.Pick(i)) =>
      if !p.candidates.contains(i) || p.chosen.contains(i) then Left(GameError.NoSuchOption(i))
      else
        val chosen = p.chosen :+ i
        if chosen.size == p.max then Right(finishSearch(cleared, p, chosen))
        else Right(Outcome(state.copy(pending = Some(p.copy(chosen = chosen)))))
    case (p: Pending.Search, Action.DoneSelecting) => Right(finishSearch(cleared, p, p.chosen)) // choosing none is allowed (8-4-4-2)
    case (p: Pending.ChooseCards, Action.Pick(i)) =>
      if !p.candidates.contains(i) || p.chosen.contains(i) then Left(GameError.NoSuchOption(i))
      else
        val chosen = p.chosen :+ i
        if chosen.size == p.max then Right(finishMove(cleared, p.owner, p.from, p.to, p.cards, chosen, p.rest))
        else Right(Outcome(state.copy(pending = Some(p.copy(chosen = chosen)))))
    case (p: Pending.ChooseCards, Action.DoneSelecting) =>
      if p.chosen.size < p.min then Left(GameError.SelectionIncomplete(p.min))
      else Right(finishMove(cleared, p.owner, p.from, p.to, p.cards, p.chosen, p.rest))
    case (p: Pending.ChooseTrashToPlay, Action.Select(owner, CardRef.Char(id)))
        if owner == p.chooser && p.candidates.contains(id) =>
      Right(playOne(cleared, p.chooser, p.from, p.card, p.rested, Some(id))
        .flatMap(playCards(_, p.chooser, p.from, p.toPlay, p.rested, p.rest)))
    case (p: Pending.ChooseTrashToPlay, Action.Select(owner, ref)) => Left(GameError.IllegalSelection(owner, ref))
    case (p: Pending.ReturnDon, Action.ReturnDon(from)) =>
      if !p.options.contains(from) then Left(GameError.NoDonThere(from))
      else Right(returnOneDon(cleared, p.chooser, from).flatMap(returnDon(_, p.chooser, p.remaining - 1, p.rest)))
    case (p: Pending.LifeTrigger, Action.Yes) => Right(activateLifeTrigger(cleared, p))
    case (p: Pending.LifeTrigger, Action.No)  => Right(declineLifeTrigger(cleared, p))
    case (p: Pending.PlaceCards, Action.PlaceNext(i)) =>
      if p.remaining.indices.contains(i) then Right(placeNext(cleared, p, i)) else Left(GameError.NoSuchOption(i))
    case (Pending.OrderTriggers(_, options), Action.ResolveFirst(i)) =>
      (options.lift(i), state.queue) match
        case (Some(t), group :: rest) => Right(activateFromGroup(cleared, group, t, rest))
        case _                        => Left(GameError.NoSuchOption(i))
    case (_, Action.Yes | Action.No | Action.Select(_, _) | Action.DoneSelecting | Action.ResolveFirst(_) |
             Action.Pick(_) | Action.PlaceNext(_) | Action.ReturnDon(_)) =>
      Left(GameError.NoDecision)
    case _                                            => Left(GameError.DecisionPending)

def pendingActions(p: Pending): List[Action] = p match
  case Pending.YesNo(_, _, _, _) | Pending.LifeTrigger(_, _, _, _, _) => List(Action.Yes, Action.No)
  case p: Pending.ChooseTargets =>
    val more = if p.chosen.size < p.max then p.candidates.filterNot(p.chosen.contains).map(c => Action.Select(c.owner, c.ref)) else Nil
    val done = if p.chosen.size >= p.min then List(Action.DoneSelecting) else Nil
    more ++ done
  case Pending.OrderTriggers(_, options) => options.indices.toList.map(Action.ResolveFirst(_))
  case p: Pending.Search =>
    val more = if p.chosen.size < p.max then p.candidates.filterNot(p.chosen.contains).map(Action.Pick(_)) else Nil
    more :+ Action.DoneSelecting
  case p: Pending.PlaceCards => p.remaining.indices.toList.map(Action.PlaceNext(_))
  case p: Pending.ChooseTrashToPlay => p.candidates.map(id => Action.Select(p.chooser, CardRef.Char(id)))
  case p: Pending.ReturnDon => p.options.map(Action.ReturnDon(_))
  case p: Pending.ChooseCards =>
    val more = if p.chosen.size < p.max then p.candidates.filterNot(p.chosen.contains).map(Action.Pick(_)) else Nil
    val done = if p.chosen.size >= p.min then List(Action.DoneSelecting) else Nil
    more ++ done

// The defender's choices, by battle step (7-1-2 Block, 7-1-3 Counter)
def battleStep(state: GameState, battle: Battle, action: Action): Either[GameError, Outcome] =
  (battle.step, action) match
    case (BattleStep.Block, Action.Block(id))             => block(state, battle, id)
    case (BattleStep.Block, Action.NoBlock)               => Right(Outcome(state.copy(battle = Some(battle.copy(step = BattleStep.Counter)))))
    case (BattleStep.Counter, Action.Counter(id, target)) => playCounter(state, battle, id, target).noEvents
    case (BattleStep.Counter, Action.NoCounter)           => Right(resolveBattle(state, battle))
    case (BattleStep.Counter, Action.ActivateEvent(id))   => activateEvent(state, opponent(state.turn), id, Timing.Counter)
    case (step, Action.Block(_) | Action.NoBlock | Action.Counter(_, _) | Action.NoCounter | Action.ActivateEvent(_)) =>
      Left(GameError.WrongBattleStep(step))
    case (_, Action.GoFirst | Action.GoSecond | Action.Mulligan | Action.KeepHand) => Left(GameError.NotInSetup)
    case (_, Action.Yes | Action.No | Action.Select(_, _) | Action.DoneSelecting | Action.ResolveFirst(_) |
             Action.Pick(_) | Action.PlaceNext(_) | Action.ReturnDon(_)) => Left(GameError.NoDecision)
    case _ => Left(GameError.BattlePending)

// Rule processing (9-2-1): every player who meets a defeat condition loses at once
def checkDefeat(state: GameState): GameState =
  if isOver(state) then state
  else PlayerId.values.toList.filter(id => state.players(id).deck.isEmpty) match
    case Nil      => state
    case List(id) => state.copy(result = Some(GameResult.Winner(opponent(id))))
    case _        => state.copy(result = Some(GameResult.Draw))

// Action handler: validates the player's request (hand, DON!!, 3-7-6-1), pays, then delegates
def playCharacter(state: GameState, cardId: String, replacing: Option[String]): Either[GameError, Outcome] =
  val active = state.players(state.turn)
  val full = active.board.size >= 5
  for
    card <- active.hand.collectFirst { case c: Character if c.id == cardId => c }
              .toRight(GameError.CardNotInHand(cardId))
    _    <- Either.cond(card.cost <= active.activeDon, (),
              GameError.NotEnoughDon(card.cost, active.activeDon))
    _    <- replacing match
              case None     => Either.cond(!full, (), GameError.BoardFull)
              case Some(id) =>
                if !full then Left(GameError.BoardNotFull)
                else Either.cond(active.board.exists(_.instanceId == id), (),
                       GameError.IllegalTarget(CardRef.Char(id)))
  yield
    val paid = updateActive(state)(p => p.copy(hand = removeFirst(p.hand, card), activeDon = p.activeDon - card.cost))
    placeCharacter(paid, state.turn, card, replacing)

// Primitive: puts a character on the owner's board, trashing `replacing` first.
// No validation and no cost; player actions and (later) effects both use it.
// The trash is rule processing (3-7-6-1-1), not a K.O.: never route it through koCharacter.
// Emits CharacterPlayed, which is what [On Play] (10-2-6-1) listens for.
def placeCharacter(state: GameState, owner: PlayerId, card: Character, replacing: Option[String],
                   rested: Boolean = false): Outcome =
  val (instanceId, withId) = mintInstanceId(state)
  val inPlay = CardInPlay(instanceId, card, rested = rested, playedThisTurn = true)
  val placed = updatePlayer(withId, owner) { p =>
    val (trashed, kept) = p.board.partition(c => replacing.contains(c.instanceId))
    p.copy(board = kept :+ inPlay, trash = p.trash ++ trashed.map(_.card))
  }
  Outcome(placed).emit(GameEvent.CharacterPlayed(owner, instanceId))

//mint a new instance id
def mintInstanceId(state: GameState): (String, GameState) =
  val id = "c" + state.nextInstanceId
  (id, state.copy(nextInstanceId = state.nextInstanceId + 1))

def removeFirst[A](xs: List[A], x: A): List[A] =
  xs.indexOf(x) match
    case -1 => xs
    case i => xs.patch(i,Nil,1)

def legalActions(state: GameState): List[Action] =
  if isOver(state) then Nil
  else (state.pregame, state.pending) match
    case (Some(pg), _)                          => pregameActions(pg)
    case (None, Some(p))                        => pendingActions(p)
    case (None, None) if state.phase != Phase.Main => Nil
    case (None, None) => state.battle match
      case Some(b) => b.step match
        case BattleStep.Attack | BattleStep.EndOfBattle => Nil // never seen between steps: the engine moves on by itself
        case BattleStep.Block   => blockActions(state, b)
        case BattleStep.Counter => counterActions(state.players(opponent(state.turn)), b)
      case None =>
        val active = state.players(state.turn)
        playActions(active) ++ stageActions(active) ++ eventActions(active, Timing.Main) ++ donActions(active) ++ activateActions(state) ++
          attackActions(state, active) ++ List(Action.EndTurn)

def playActions(active: Player): List[Action] =
  val playable = active.hand.collect { case c: Character if c.cost <= active.activeDon => c.id }.distinct
  if active.board.size < 5 then playable.map(id => Action.PlayCharacter(id))
  else for
    id  <- playable
    old <- active.board
  yield Action.PlayCharacter(id, Some(old.instanceId))

// The defender's [Blocker]s that can block this battle (10-1-4-1, 10-1-7-1): active, with
// [Blocker], not CantBlock, not the attacked card itself, and the attacker isn't [Unblockable].
// A missing attacker isn't treated as Unblockable; the battle then ends without damage anyway.
def blockers(state: GameState, battle: Battle): List[String] =
  val unblockable = keywordsOf(state, state.turn, battle.attacker).exists(_.contains(Keyword.Unblockable))
  if unblockable then Nil
  else state.players(opponent(state.turn)).board.collect {
    case c if c.card.keywords.contains(Keyword.Blocker) && !c.rested
           && !c.statuses.contains(Status.CantBlock) && CardRef.Char(c.instanceId) != battle.target =>
      c.instanceId
  }

def blockActions(state: GameState, battle: Battle): List[Action] =
  blockers(state, battle).map(Action.Block(_)) :+ Action.NoBlock

// Rest the blocker; it takes the place of the attacked card. Only once per battle (7-1-2-1):
// the battle moves on to the Counter Step, where Block is no longer accepted.
// Emits Blocked, which is what [On Block] (10-2-15-1) listens for.
def block(state: GameState, battle: Battle, instanceId: String): Either[GameError, Outcome] =
  val ref = CardRef.Char(instanceId)
  for _ <- Either.cond(blockers(state, battle).contains(instanceId), (), GameError.IllegalBlocker(ref))
  yield
    val blocked = updateOpponent(state)(p => rest(p, ref))
      .copy(battle = Some(battle.copy(target = ref, step = BattleStep.Counter)))
    Outcome(blocked).emit(GameEvent.Blocked(opponent(state.turn), instanceId))

// Counter cards (7-1-3-1-1), the attacked card listed first since it's the usual target, then
// affordable [Counter] Events (7-1-3-1-2), then stopping
def counterActions(defender: Player, battle: Battle): List[Action] =
  val cards   = defender.hand.collect { case c: Character if c.counter > 0 => c.id }.distinct
  val targets = battle.target :: ownCards(defender).filterNot(_ == battle.target)
  (for id <- cards; t <- targets yield Action.Counter(id, t)) ++ eventActions(defender, Timing.Counter) :+ Action.NoCounter

def actingPlayer(state: GameState): PlayerId = state.pregame match
  case Some(Pregame.ChooseOrder(chooser)) => chooser
  case Some(Pregame.Mulligan(decider))    => decider
  case None => state.pending match
    case Some(p) => p.decider // may be the non-turn player, e.g. their [On K.O.]
    case None    => if state.battle.isDefined then opponent(state.turn) else state.turn

def canAttackThisTurn(state: GameState): Boolean = state.turnCount > 2

def attackers(p: Player): List[CardRef] =
  val leader = if p.leaderRested then Nil else List(CardRef.Leader)
  // Rush (10-1-1-1) lifts the "played this turn" restriction. The first-turn rule
  // (6-5-6-1) still applies, through canAttackThisTurn.
  def summoningSick(c: CardInPlay) = c.playedThisTurn && !c.card.keywords.contains(Keyword.Rush)
  val chars = p.board
    .filter(c => !c.rested && !summoningSick(c) && !c.statuses.contains(Status.CantAttack))
    .map(c => CardRef.Char(c.instanceId))
  leader ++ chars

def targets(foe: Player): List[CardRef] =
  CardRef.Leader :: foe.board.filter(_.rested).map(c => CardRef.Char(c.instanceId))

def attackActions(state: GameState, active: Player): List[Action] =
  if !canAttackThisTurn(state) then Nil
  else
    val foe = state.players(opponent(state.turn))
    for
      a <- attackers(active)
      t <- targets(foe)
    yield Action.Attack(a,t)

def playCounter(state: GameState, battle: Battle, cardId: String, target: CardRef): Either[GameError, GameState] =
  val defender = state.players(opponent(state.turn))
  for
    card <- defender.hand.collectFirst{ case c: Character if c.id == cardId => c }
              .toRight(GameError.CardNotInHand(cardId))
    _ <- Either.cond(card.counter > 0, (), GameError.NoCounterValue(cardId))
    _ <- Either.cond(ownCards(defender).contains(target), (), GameError.IllegalTarget(target))
  yield
    val paid = updateOpponent(state)(p => p.copy(hand = removeFirst(p.hand, card), trash = p.trash :+ card))
    addModifier(paid, Modifier(opponent(state.turn), target, card.counter, Duration.ThisBattle))

// A player's leader and characters
def ownCards(p: Player): List[CardRef] =
  CardRef.Leader :: p.board.map(c => CardRef.Char(c.instanceId))

def donTargets(p: Player): List[CardRef] = ownCards(p)

def donActions(active: Player): List[Action] =
  if active.activeDon <= 0 then Nil
  else donTargets(active).map(Action.AttachDon(_))

def attachDon(state: GameState, target: CardRef): Either[GameError, GameState] =
  val active = state.players(state.turn)
  for
    _ <- Either.cond(active.activeDon > 0, (), GameError.NotEnoughDon(1, active.activeDon))
    _ <- Either.cond(donTargets(active).contains(target), (), GameError.IllegalTarget(target))
  yield updateActive(state) { p =>
    val attached = target match
      case CardRef.Leader => p.copy(leaderDon = p.leaderDon + 1)
      case CardRef.Char(id) => updateChar(p, id)(c => c.copy(attachedDon = c.attachedDon + 1))
      case CardRef.Stage(_) => p // never reached: donTargets has no Stage (6-5-5-1)
    attached.copy(activeDon = p.activeDon - 1)
  }

def rest(p: Player, ref: CardRef): Player = ref match
  case CardRef.Leader => p.copy(leaderRested = true)
  case CardRef.Char(id) => updateChar(p, id)(_.copy(rested = true))
  case CardRef.Stage(id) => p.copy(stage = p.stage.map(s => if s.instanceId == id then s.copy(rested = true) else s))

// None if `ref` doesn't point at one of `owner`'s cards in play (e.g. it left the field).
// Never a made-up 0: a missing card is a real game situation (7-1-3-1-3), not a weak card.
def powerOf(state: GameState, owner: PlayerId, ref: CardRef): Option[Int] =
  powerBeforePermanents(state, owner, ref).map(_ + permanentPower(state, owner, ref))

// Base power, the DON!! bonus and modifiers, without permanent effects
def powerBeforePermanents(state: GameState, owner: PlayerId, ref: CardRef): Option[Int] =
  val p = state.players(owner)
  val found: Option[(Int, Int)] = ref match
    case CardRef.Leader   => Some((p.leader.power, p.leaderDon))
    case CardRef.Char(id) => p.board.find(_.instanceId == id).map(c => (c.card.power, c.attachedDon))
    case CardRef.Stage(_) => None // only Leaders and Characters have power (2-6-2)
  found.map { (base, don) =>
    val donBonus = if owner == state.turn then don * 1000 else 0
    base + donBonus + modifierTotal(state, owner, ref)
  }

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
    val p = state.players(controller)
    source match
      case CardRef.Leader   => p.leader.permanents
      case CardRef.Char(id) => p.board.find(_.instanceId == id).toList.flatMap(_.card.permanents)
      case CardRef.Stage(id) => p.stage.filter(_.instanceId == id).toList.flatMap(_.card.permanents)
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
  val p = state.players(owner)
  ref match
    case CardRef.Leader   => Some(p.leader.keywords)
    case CardRef.Char(id) => p.board.find(_.instanceId == id).map(_.card.keywords)
    case CardRef.Stage(_) => None // a Stage never battles

// --- Modifiers: continuous power changes with a duration ---

def addModifier(state: GameState, m: Modifier): GameState =
  state.copy(modifiers = state.modifiers :+ m)

// Sum of every modifier on this card. Can be negative (1-3-6-1).
def modifierTotal(state: GameState, owner: PlayerId, ref: CardRef): Int =
  state.modifiers.collect { case Modifier(`owner`, `ref`, n, _) => n }.sum

def expire(state: GameState, until: Duration): GameState =
  state.copy(modifiers = state.modifiers.filterNot(_.until == until))

// End of the Battle (7-1-5): the battle closes and "during this battle" effects end
def endBattle(state: GameState): GameState =
  expire(state.copy(battle = None), Duration.ThisBattle)

// A card that leaves the field is a new card if it comes back (3-1-6), so modifiers on a
// character that's no longer on its owner's board are dropped. Instance ids are never reused,
// so this is housekeeping that keeps equal positions equal, not a change in power.
def dropStaleModifiers(state: GameState): GameState =
  val kept = state.modifiers.filter { m =>
    m.target match
      case CardRef.Leader   => true
      case CardRef.Char(id) => state.players(m.owner).board.exists(_.instanceId == id)
      case CardRef.Stage(id) => state.players(m.owner).stage.exists(_.instanceId == id)
  }
  if kept.size == state.modifiers.size then state else state.copy(modifiers = kept)

// The Damage Step (7-1-4). The battle then moves to EndOfBattle: its auto effects (e.g. [On K.O.])
// resolve while "this battle" effects still apply, then proceed ends the battle (7-1-5).
def resolveBattle(state: GameState, battle: Battle): Outcome =
  val result = for
    atk      <- powerOf(state, state.turn, battle.attacker)
    dfn      <- powerOf(state, opponent(state.turn), battle.target)
    keywords <- keywordsOf(state, state.turn, battle.attacker)
  yield (atk >= dfn, keywords)
  val damageDone = state.copy(battle = Some(battle.copy(step = BattleStep.EndOfBattle)))
  result match
    case Some((true, keywords)) => battle.target match
      case CardRef.Leader =>
        val damage = if keywords.contains(Keyword.DoubleAttack) then 2 else 1
        damageLeader(damageDone, damage, banish = keywords.contains(Keyword.Banish))
      case CardRef.Char(id) => koCharacter(damageDone, opponent(state.turn), id)
      case CardRef.Stage(_) => Outcome(damageDone) // never reached: a Stage can't be attacked
    case Some((false, _)) => Outcome(damageDone) // the defender wins: nothing happens
    case None             => Outcome(damageDone) // 7-1-3-1-3: the attacker or target left the field, so no Damage Step

// Damage Step against a Leader (7-1-4-1-1):
// - the win check happens once, when damage is determined: 0 Life then means the attacker wins (7-1-4-1-1-1)
// - otherwise each point of damage moves the top Life card (7-1-4-1-1-2), repeated per point (7-1-4-1-1-3).
//   A point with no Life card left moves nothing, so Double Attack against 1 Life takes that card
//   but doesn't win the game.
// - Banish (10-1-3-1) sends the cards to the trash instead of the hand, so no [Trigger]
// - a life card with a [Trigger] pauses the damage with a question (takeLife, LifeTriggers.scala)
def damageLeader(state: GameState, damage: Int = 1, banish: Boolean = false): Outcome =
  val defenderId = opponent(state.turn)
  val defender = state.players(defenderId)
  if defender.life.isEmpty then
    Outcome(state.copy(result = Some(GameResult.Winner(state.turn))))
      .emit(GameEvent.LeaderDamaged(defenderId, 0, banish))
  else takeLife(state, defenderId, damage, banish, Continuation(defenderId, CardRef.Leader, Nil))

// K.O. (10-2-1-2): move `owner`'s character to their trash. Emits CharacterKOd with the card as
// it was on the field, which [On K.O.] needs (10-2-17-1). Only for battles and effects: a rule
// trash (3-7-6-1-1) isn't a K.O. (10-2-1-3) and must not come through here.
def koCharacter(state: GameState, owner: PlayerId, instanceId: String): Outcome =
  state.players(owner).board.find(_.instanceId == instanceId) match
    case None => Outcome(state)
    case Some(card) =>
      val koed = updatePlayer(state, owner)(p =>
        p.copy(board = p.board.filterNot(_.instanceId == instanceId), trash = p.trash :+ card.card))
      Outcome(koed).emit(GameEvent.CharacterKOd(owner, card))

def attackWith(state: GameState, attacker: CardRef, target: CardRef): Either[GameError, Outcome] =
  val active = state.players(state.turn)
  val foe = state.players(opponent(state.turn))
  for
    _ <- Either.cond(canAttackThisTurn(state), (), GameError.CantAttackYet)
    _ <- Either.cond(attackers(active).contains(attacker), (), GameError.IllegalAttacker(attacker))
    _ <- Either.cond(targets(foe).contains(target), (), GameError.IllegalTarget(target))
  yield
    // Attack Step (7-1-1): rest the attacker and declare the attack. Its auto effects resolve
    // in runUntilDecision, then endAttackStep moves on to the Block or Counter Step.
    val attacked = updateActive(state)(p => rest(p, attacker))
      .copy(battle = Some(Battle(attacker, target, step = BattleStep.Attack)))
    Outcome(attacked).emit(GameEvent.AttackDeclared(state.turn, attacker, target))

def isOver(state: GameState): Boolean = state.result.isDefined

def updateChar(p: Player, instanceId: String)(f: CardInPlay => CardInPlay): Player =
  p.copy(board = p.board.map(c => if c.instanceId == instanceId then f(c) else c))

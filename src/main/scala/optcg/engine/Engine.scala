package optcg.engine

import optcg.model.*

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
  case Action.AttachDon(target)                => attachDon(state, target)
  case Action.Activate(ref, index)             => activateAbility(state, ref, index)
  case Action.ActivateEvent(cardId)            => activateEvent(state, state.turn, cardId, Timing.Main)
  case other                                   => Left(wrongMoment(state, other))

// What an action is for. The compiler flags a new Action here: mainStep, battleStep and pendingStep
// only list what they accept and leave the rest to wrongMoment.
enum ActionKind:
  case Setup, Answer, Battle, Main

def actionKind(a: Action): ActionKind = a match
  case Action.GoFirst | Action.GoSecond | Action.Mulligan | Action.KeepHand => ActionKind.Setup
  case Action.Yes | Action.No | Action.Select(_, _) | Action.DoneSelecting | Action.ResolveFirst(_) |
       Action.Pick(_) | Action.PlaceNext(_) | Action.ReturnDon(_) => ActionKind.Answer
  case Action.Block(_) | Action.NoBlock | Action.Counter(_, _) | Action.NoCounter => ActionKind.Battle
  case Action.EndTurn | Action.PlayCharacter(_, _) | Action.PlayStage(_) | Action.Attack(_, _) |
       Action.AttachDon(_) | Action.Activate(_, _) | Action.ActivateEvent(_) => ActionKind.Main

// The error for an action that doesn't fit the moment (setup has its own: SetupPending)
def wrongMoment(state: GameState, action: Action): GameError =
  (actionKind(action), state.pending, state.battle) match
    case (ActionKind.Answer, _, _)          => GameError.NoDecision // nothing asked, or not this kind of answer
    case (_, Some(_), _)                    => GameError.DecisionPending
    case (ActionKind.Setup, _, _)           => GameError.NotInSetup
    case (ActionKind.Battle, _, None)       => GameError.NoBattle
    case (ActionKind.Battle, _, Some(b))    => GameError.WrongBattleStep(b.step)
    case (ActionKind.Main, _, Some(b))      => action match
      case Action.ActivateEvent(_) => GameError.WrongBattleStep(b.step) // in a battle it's a [Counter], Counter Step only
      case _                       => GameError.BattlePending
    case (ActionKind.Main, _, None)         => GameError.WrongPhase(Phase.Main, state.phase)

// An answer to the pending decision (8-4-4). The decision is cleared, then the rest of the
// effect runs; runUntilDecision then continues with the queue and the turn.
def pendingStep(state: GameState, p: Pending, action: Action): Either[GameError, Outcome] =
  val cleared = state.copy(pending = None)
  val who = p.decider
  // One more pick in a "choose between min and max" question: at the maximum the answer is
  // complete, otherwise the same question stays open with the pick added
  def pick[A](sel: Selection[A], a: A, notAnOption: GameError)(reask: Selection[A] => Question)
             (finish: List[A] => Outcome): Either[GameError, Outcome] =
    sel.pick(a) match
      case None                    => Left(notAnOption)
      case Some(next) if next.full => Right(finish(next.chosen))
      case Some(next)              => Right(ask(state, who, reask(next), p.rest))
  def done[A](sel: Selection[A])(finish: List[A] => Outcome): Either[GameError, Outcome] =
    if sel.canStop then Right(finish(sel.chosen)) else Left(GameError.SelectionIncomplete(sel.min))
  (p.question, action) match
    case (Question.YesNo(effect, once), Action.Yes) =>
      Right(resolveList(markUsed(cleared, once), p.rest.copy(remaining = effect :: p.rest.remaining)))
    case (Question.YesNo(_, _), Action.No) => Right(resolveList(cleared, p.rest))
    case (q: Question.ChooseTargets, Action.Select(owner, ref)) =>
      pick(q.sel, Chosen(owner, ref), GameError.IllegalSelection(owner, ref))(s => q.copy(sel = s))(
        finishChoice(cleared, q.effect, _, p.rest))
    case (q: Question.ChooseTargets, Action.DoneSelecting) => done(q.sel)(finishChoice(cleared, q.effect, _, p.rest))
    case (q: Question.Search, Action.Pick(i)) =>
      pick(q.sel, i, GameError.NoSuchOption(i))(s => q.copy(sel = s))(finishSearch(cleared, who, q, _, p.rest))
    case (q: Question.Search, Action.DoneSelecting) => done(q.sel)(finishSearch(cleared, who, q, _, p.rest))
    case (q: Question.ChooseCards, Action.Pick(i)) =>
      pick(q.sel, i, GameError.NoSuchOption(i))(s => q.copy(sel = s))(finishMove(cleared, q.owner, q.from, q.to, q.cards, _, p.rest))
    case (q: Question.ChooseCards, Action.DoneSelecting) =>
      done(q.sel)(finishMove(cleared, q.owner, q.from, q.to, q.cards, _, p.rest))
    case (q: Question.ChooseTrashToPlay, Action.Select(owner, CardRef.Char(id))) if owner == who && q.candidates.contains(id) =>
      Right(playOne(cleared, who, q.from, q.card, q.rested, Some(id)).flatMap(playCards(_, who, q.from, q.toPlay, q.rested, p.rest)))
    case (_: Question.ChooseTrashToPlay, Action.Select(owner, ref)) => Left(GameError.IllegalSelection(owner, ref))
    case (q: Question.ReturnDon, Action.ReturnDon(from)) =>
      if !q.options.contains(from) then Left(GameError.NoDonThere(from))
      else Right(returnOneDon(cleared, who, from).flatMap(returnDon(_, who, q.remaining - 1, p.rest)))
    case (q: Question.LifeTrigger, Action.Yes) => Right(activateLifeTrigger(cleared, who, q, p.rest))
    case (q: Question.LifeTrigger, Action.No)  => Right(declineLifeTrigger(cleared, who, q, p.rest))
    case (q: Question.PlaceCards, Action.PlaceNext(i)) =>
      if q.remaining.indices.contains(i) then Right(placeNext(cleared, who, q, i, p.rest)) else Left(GameError.NoSuchOption(i))
    case (Question.OrderTriggers(options), Action.ResolveFirst(i)) =>
      (options.lift(i), state.queue) match
        case (Some(t), group :: rest) => Right(activateFromGroup(cleared, group, t, rest))
        case _                        => Left(GameError.NoSuchOption(i))
    case (_, other) => Left(wrongMoment(state, other))

def pendingActions(p: Pending): List[Action] =
  def doneIf(sel: Selection[?]) = if sel.canStop then List(Action.DoneSelecting) else Nil
  p.question match
    case Question.YesNo(_, _) | Question.LifeTrigger(_, _, _) => List(Action.Yes, Action.No)
    case Question.ChooseTargets(sel, _)   => sel.options.map(c => Action.Select(c.owner, c.ref)) ++ doneIf(sel)
    case Question.Search(_, sel, _)       => sel.options.map(Action.Pick(_)) ++ doneIf(sel)
    case q: Question.ChooseCards          => q.sel.options.map(Action.Pick(_)) ++ doneIf(q.sel)
    case Question.OrderTriggers(options)  => options.indices.toList.map(Action.ResolveFirst(_))
    case q: Question.PlaceCards           => q.remaining.indices.toList.map(Action.PlaceNext(_))
    case q: Question.ChooseTrashToPlay    => q.candidates.map(id => Action.Select(p.decider, CardRef.Char(id)))
    case q: Question.ReturnDon            => q.options.map(Action.ReturnDon(_))

// The defender's choices, by battle step (7-1-2 Block, 7-1-3 Counter)
def battleStep(state: GameState, battle: Battle, action: Action): Either[GameError, Outcome] =
  (battle.step, action) match
    case (BattleStep.Block, Action.Block(id))             => block(state, battle, id)
    case (BattleStep.Block, Action.NoBlock)               => Right(Outcome(state.copy(battle = Some(battle.copy(step = BattleStep.Counter)))))
    case (BattleStep.Counter, Action.Counter(id, target)) => playCounter(state, battle, id, target)
    case (BattleStep.Counter, Action.NoCounter)           => Right(resolveBattle(state, battle))
    case (BattleStep.Counter, Action.ActivateEvent(id))   => activateEvent(state, opponent(state.turn), id, Timing.Counter)
    case (_, other)                                       => Left(wrongMoment(state, other))

// Rule processing (9-2-1): every player who meets a defeat condition loses at once
def checkDefeat(state: GameState): GameState =
  if isOver(state) then state
  else PlayerId.values.toList.filter(id => state.players(id).deck.isEmpty) match
    case Nil      => state
    case List(id) => state.copy(result = Some(GameResult.Winner(opponent(id))))
    case _        => state.copy(result = Some(GameResult.Draw))

// Take a card of one `kind` from the hand and pay its cost with active DON!! (2-7-2 to 2-7-4), or say
// why not. Characters, Stages and Events all start here, and so do their action lists.
def payFromHand[C <: Card](state: GameState, player: PlayerId, cardId: String, wrongKind: GameError)
                          (kind: PartialFunction[Card, C]): Either[GameError, (C, GameState)] =
  val p = state.players(player)
  for
    card <- p.hand.find(_.id == cardId).toRight(GameError.CardNotInHand(cardId))
    c    <- kind.lift(card).toRight(wrongKind)
    cost  = costOf(c).getOrElse(0)
    _    <- Either.cond(cost <= p.activeDon, (), GameError.NotEnoughDon(cost, p.activeDon))
  yield (c, updatePlayer(state, player)(q => q.copy(hand = removeFirst(q.hand, c), activeDon = q.activeDon - cost)))

// Play a Character from the hand: pay, make room on a full board (3-7-6-1), then place it
def playCharacter(state: GameState, cardId: String, replacing: Option[String]): Either[GameError, Outcome] =
  val board = state.players(state.turn).board
  val full = board.size >= 5
  for
    (card, paid) <- payFromHand(state, state.turn, cardId, GameError.CardNotInHand(cardId)) { case c: Character => c }
    _            <- replacing match
                      case None     => Either.cond(!full, (), GameError.BoardFull)
                      case Some(id) =>
                        if !full then Left(GameError.BoardNotFull)
                        else Either.cond(board.exists(_.instanceId == id), (), GameError.IllegalTarget(CardRef.Char(id)))
  yield placeCharacter(paid, state.turn, card, replacing)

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
        case BattleStep.Counter => counterActions(state, b)
      case None =>
        val active = state.players(state.turn)
        playActions(state) ++ stageActions(state) ++ eventActions(state, state.turn, Timing.Main) ++ donActions(active) ++ activateActions(state) ++
          attackActions(state, active) ++ List(Action.EndTurn)

// Every play `playCharacter` accepts, with or without making room on the board
def playActions(state: GameState): List[Action] =
  val p = state.players(state.turn)
  for
    id <- p.hand.map(_.id).distinct
    r  <- None :: p.board.map(c => Some(c.instanceId))
    if playCharacter(state, id, r).isRight
  yield Action.PlayCharacter(id, r)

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
def counterActions(state: GameState, battle: Battle): List[Action] =
  val defenderId = opponent(state.turn)
  val defender = state.players(defenderId)
  val cards   = defender.hand.collect { case c: Character if c.counter > 0 => c.id }.distinct
  val targets = battle.target :: ownCards(defender).filterNot(_ == battle.target)
  (for id <- cards; t <- targets yield Action.Counter(id, t)) ++ eventActions(state, defenderId, Timing.Counter) :+ Action.NoCounter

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

def playCounter(state: GameState, battle: Battle, cardId: String, target: CardRef): Either[GameError, Outcome] =
  val defender = state.players(opponent(state.turn))
  for
    card <- defender.hand.collectFirst{ case c: Character if c.id == cardId => c }
              .toRight(GameError.CardNotInHand(cardId))
    _ <- Either.cond(card.counter > 0, (), GameError.NoCounterValue(cardId))
    _ <- Either.cond(ownCards(defender).contains(target), (), GameError.IllegalTarget(target))
  yield
    val paid = updateOpponent(state)(p => p.copy(hand = removeFirst(p.hand, card), trash = p.trash :+ card))
    Outcome(addModifier(paid, Modifier(opponent(state.turn), target, card.counter, Duration.ThisBattle)))

// A player's leader and characters
def ownCards(p: Player): List[CardRef] =
  CardRef.Leader :: p.board.map(c => CardRef.Char(c.instanceId))

def donTargets(p: Player): List[CardRef] = ownCards(p)

def donActions(active: Player): List[Action] =
  if active.activeDon <= 0 then Nil
  else donTargets(active).map(Action.AttachDon(_))

def attachDon(state: GameState, target: CardRef): Either[GameError, Outcome] =
  val active = state.players(state.turn)
  for
    _ <- Either.cond(active.activeDon > 0, (), GameError.NotEnoughDon(1, active.activeDon))
    _ <- Either.cond(donTargets(active).contains(target), (), GameError.IllegalTarget(target))
  yield Outcome(updateActive(state) { p =>
    val attached = target match
      case CardRef.Leader => p.copy(leaderDon = p.leaderDon + 1)
      case CardRef.Char(id) => updateChar(p, id)(c => c.copy(attachedDon = c.attachedDon + 1))
      case CardRef.Stage(_) => p // never reached: donTargets has no Stage (6-5-5-1)
    attached.copy(activeDon = p.activeDon - 1)
  })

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

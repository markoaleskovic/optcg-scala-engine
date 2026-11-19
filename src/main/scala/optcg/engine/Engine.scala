package optcg.engine

import optcg.model.*

// The engine's entry point: the new state plus everything that happened, in order.
// For a GUI, network server or AI. Events are never kept in the state.
// Only what legalActions lists is done: an action the rules code would take but the list doesn't
// have is refused (NotLegal), so the two can't drift apart unnoticed. Conceding is always allowed (1-2-3).
// A choice that would restart an infinite loop isn't accepted, and every decision is kept to find
// loops no player can stop (11-1, Loops.scala).
private[optcg] def stepWithEvents(state: GameState, action: Action): Either[GameError, Outcome] =
  if isOver(state) then Left(GameError.GameOver)
  else for
    o <- playStep(state, action)
    all = allActions(state)
    choices = loopChoices(state, all)
    _ <- Either.cond(isConcede(action) || all.contains(action), (), GameError.NotLegal)
    _ <- Either.cond(isConcede(action) || choices.allowed.contains(action), (), GameError.RestartsLoop) // 11-1-1-2
  yield recordDecision(state, choices.forced, o)

// One action and everything it causes, up to the next decision
private[optcg] def playStep(state: GameState, action: Action): Either[GameError, Outcome] =
  applyAction(state, action).map { o =>
    // rule processing first, so a player who has already lost triggers nothing (9-1-2)
    runUntilDecision(o.map(checkDefeat)).map(dropStaleModifiers).map(checkDefeat)
  }


// After an action: resolve the auto effects it caused, then, if the game is at a point that
// moves on by itself (see `proceed`), take that rules step and resolve what it caused, and so
// on until a player has to act. Each round only scans the events that are new in that round,
// so no trigger fires twice.
private[optcg] def runUntilDecision(fresh: Outcome): Outcome =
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

// The next rules step when no player input is needed, or None when a player must act. Each of these
// points pauses first so the auto effects it caused can resolve (runUntilDecision), then moves on.
private[optcg] def proceed(state: GameState): Option[Outcome] = (state.pregame, state.battle) match
  case (Some(Pregame.StartOfGame(chooser, decks)), _) => Some(finishStartOfGame(state, decks)) // 5-2-1-5-2, then 5-2-1-6
  case (Some(_), _)  => None // the turn order or a mulligan: a player decides
  case (None, Some(b)) => b.step match
    case BattleStep.Attack      => Some(Outcome(endAttackStep(state, b)))
    case BattleStep.EndOfBlock  => Some(Outcome(endBlockStep(state, b)))
    case BattleStep.EndOfBattle => Some(closeBattle(state, b)) // 7-1-5-1, then its effects (7-1-5-2)
    case BattleStep.Ended       => Some(Outcome(endBattle(state))) // 7-1-5-3, 7-1-5-4
    case BattleStep.Block | BattleStep.Counter => None // the defender decides
  case (None, None) => state.phase match
    case Phase.Refresh => Some(finishRefresh(state)) // after "at the start of your turn" (6-2-2): 6-2-3, 6-2-4, then on
    case Phase.End     => Some(finishTurn(state))
    case Phase.Draw | Phase.Don | Phase.Main => None

// The same, for callers that only need the state (tests, the text driver)
private[optcg] def step(state: GameState, action: Action): Either[GameError, GameState] =
  stepWithEvents(state, action).map(_.state)

private[optcg] def applyAction(state: GameState, action: Action): Either[GameError, Outcome] = action match
  case Action.Concede(player) => Right(concede(state, player))
  case _ => state.pending match
    case Some(p) => pendingStep(state, p, action) // answers come first: in setup, any phase or battle step
    case None => state.pregame match
      case Some(pg) => pregameStep(state, pg, action)
      case None =>
        if state.phase != Phase.Main then Left(GameError.WrongPhase(Phase.Main, state.phase))
        else state.battle match
          case Some(battle) => battleStep(state, battle, action)
          case None => mainStep(state, action)

// 1-2-3: the player loses at once. Like any end of the game, what was waiting (a question, the
// trigger queue) is then dropped by resolveTriggers and an open battle closed by runUntilDecision.
private[optcg] def concede(state: GameState, player: PlayerId): Outcome =
  Outcome(state.copy(result = Some(GameResult.Winner(opponent(player))))).emit(GameEvent.Conceded(player))

private[optcg] def mainStep(state: GameState, action: Action): Either[GameError, Outcome] = action match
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
private[optcg] enum ActionKind:
  case Setup, Answer, Battle, Main
  case Any // conceding: accepted at any moment while the game is on

private[optcg] def actionKind(a: Action): ActionKind = a match
  case Action.Concede(_) => ActionKind.Any
  case Action.GoFirst | Action.GoSecond | Action.Mulligan | Action.KeepHand => ActionKind.Setup
  case Action.Yes | Action.No | Action.Select(_, _) | Action.DoneSelecting | Action.ResolveFirst(_) |
       Action.Pick(_) | Action.PlaceNext(_) | Action.PlaceLife(_, _) | Action.ChooseOption(_) | Action.ReturnDon(_) => ActionKind.Answer
  case Action.Block(_) | Action.NoBlock | Action.Counter(_, _) | Action.NoCounter => ActionKind.Battle
  case Action.EndTurn | Action.PlayCharacter(_, _) | Action.PlayStage(_) | Action.Attack(_, _) |
       Action.AttachDon(_) | Action.Activate(_, _) | Action.ActivateEvent(_) => ActionKind.Main

// The error for an action that doesn't fit the moment (setup has its own: SetupPending)
private[optcg] def wrongMoment(state: GameState, action: Action): GameError =
  (actionKind(action), state.pending, state.battle) match
    case (ActionKind.Any, _, _)             => GameError.GameOver   // only refused once the game is over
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
private[optcg] def pendingStep(state: GameState, p: Pending, action: Action): Either[GameError, Outcome] =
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
    case (Question.YesNo(effect, _), Action.Yes) if !canSayYes(state, who, effect) => Left(GameError.CantPayCost)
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
    case (q: Question.ChooseTrashToPlay, Action.Select(owner, ref @ CardRef.Char(id))) if owner == who && q.candidates.contains(ref) =>
      Right(playOne(cleared, who, q.from, q.card, q.rested, Some(id)).flatMap(playCards(_, who, q.from, q.toPlay, q.rested, p.rest)))
    case (_: Question.ChooseTrashToPlay, Action.Select(owner, ref)) => Left(GameError.IllegalSelection(owner, ref))
    case (q: Question.ReturnDon, Action.ReturnDon(from)) =>
      if !q.options.contains(from) then Left(GameError.NoDonThere(from))
      else Right(returnOneDon(cleared, who, from).flatMap(returnDon(_, who, q.remaining - 1, p.rest)))
    case (q: Question.LifeCard, Action.Yes) =>
      q.card.trigger.toRight(GameError.NoTrigger).map(activateLifeTrigger(cleared, who, q, _, p.rest))
    case (q: Question.LifeCard, Action.No)  => Right(declineLifeTrigger(cleared, who, q, p.rest))
    case (Question.ChooseOption(options), Action.ChooseOption(i)) if options.lift(i).exists(o => !canSayYes(state, who, o.effect)) =>
      Left(GameError.CantPayCost) // a way to pay the hand can't (8-3-1-7)
    case (Question.ChooseOption(options), Action.ChooseOption(i)) =>
      options.lift(i).toRight(GameError.NoSuchOption(i)).map(o => resolveList(cleared, p.rest.copy(remaining = o.effect :: p.rest.remaining)))
    case (q: Question.ArrangeLife, Action.PlaceLife(i, onTop)) =>
      if !q.remaining.indices.contains(i) then Left(GameError.NoSuchOption(i))
      else Right(arrangeLife(cleared, who, q, i, onTop, p.rest))
    case (q: Question.PlaceCards, Action.PlaceNext(i)) =>
      if q.remaining.indices.contains(i) then Right(placeNext(cleared, who, q, i, p.rest)) else Left(GameError.NoSuchOption(i))
    case (Question.OrderTriggers(options), Action.ResolveFirst(i)) =>
      (options.lift(i), state.queue) match
        case (Some(t), group :: rest) => Right(activateFromGroup(cleared, group, t, rest))
        case _                        => Left(GameError.NoSuchOption(i))
    case (_, other) => Left(wrongMoment(state, other))

private[optcg] def pendingActions(state: GameState, p: Pending): List[Action] =
  def doneIf(sel: Selection[?]) = if sel.canStop then List(Action.DoneSelecting) else Nil
  p.question match
    case Question.YesNo(effect, _)        => Option.when(canSayYes(state, p.decider, effect))(Action.Yes).toList :+ Action.No
    case q: Question.LifeCard             => q.card.trigger.map(_ => Action.Yes).toList :+ Action.No
    case Question.ChooseTargets(sel, _)   => sel.options.map(c => Action.Select(c.owner, c.ref)) ++ doneIf(sel)
    case Question.Search(_, sel, _)       => sel.options.map(Action.Pick(_)) ++ doneIf(sel)
    case q: Question.ChooseCards          => q.sel.options.map(Action.Pick(_)) ++ doneIf(q.sel)
    case Question.OrderTriggers(options)  => options.indices.toList.map(Action.ResolveFirst(_))
    case q: Question.PlaceCards           => q.remaining.indices.toList.map(Action.PlaceNext(_))
    case Question.ChooseOption(options)   =>
      options.indices.toList.filter(i => canSayYes(state, p.decider, options(i).effect)).map(Action.ChooseOption(_))
    case q: Question.ArrangeLife          => q.remaining.indices.toList.flatMap(i => List(Action.PlaceLife(i, true), Action.PlaceLife(i, false)))
    case q: Question.ChooseTrashToPlay    => q.candidates.map(Action.Select(p.decider, _))
    case q: Question.ReturnDon            => q.options.map(Action.ReturnDon(_))

// The defender's choices, by battle step (7-1-2 Block, 7-1-3 Counter)
private[optcg] def battleStep(state: GameState, battle: Battle, action: Action): Either[GameError, Outcome] =
  (battle.step, action) match
    case (BattleStep.Block, Action.Block(id))             => block(state, battle, id)
    case (BattleStep.Block, Action.NoBlock)               => Right(Outcome(state.copy(battle = Some(battle.copy(step = BattleStep.Counter)))))
    case (BattleStep.Counter, Action.Counter(id, target)) => playCounter(state, battle, id, target)
    case (BattleStep.Counter, Action.NoCounter)           => Right(resolveBattle(state, battle))
    case (BattleStep.Counter, Action.ActivateEvent(id))   => activateEvent(state, opponent(state.turn), id, Timing.Counter)
    case (_, other)                                       => Left(wrongMoment(state, other))

// Rule processing (9-2-1): every player who meets a defeat condition loses at once
private[optcg] def checkDefeat(state: GameState): GameState =
  if isOver(state) then state
  else PlayerId.values.toList.filter(id => state.players(id).deck.isEmpty) match
    case Nil      => state
    case List(id) => state.copy(result = Some(GameResult.Winner(opponent(id))))
    case _        => state.copy(result = Some(GameResult.Draw))

private[optcg] def legalActions(state: GameState): List[Action] =
  if isOver(state) then Nil else loopAllowed(state, allActions(state)) // 11-1-1-2

// Before the loop rule: the acting player's game actions, and conceding
private[optcg] def allActions(state: GameState): List[Action] = gameActions(state) :+ Action.Concede(actingPlayer(state))

// What the acting player may do besides conceding
private[optcg] def gameActions(state: GameState): List[Action] =
  (state.pending, state.pregame) match
    case (Some(p), _)                           => pendingActions(state, p) // answers first, setup included
    case (None, Some(pg))                       => pregameActions(pg)
    case (None, None) if state.phase != Phase.Main => Nil
    case (None, None) => state.battle match
      case Some(b) => b.step match
        case BattleStep.Attack | BattleStep.EndOfBlock | BattleStep.EndOfBattle | BattleStep.Ended =>
          Nil // never seen between steps: the engine moves on by itself
        case BattleStep.Block   => blockActions(state, b)
        case BattleStep.Counter => counterActions(state, b)
      case None =>
        val active = state.players(state.turn)
        playActions(state) ++ stageActions(state) ++ eventActions(state, state.turn, Timing.Main) ++ donActions(active) ++ activateActions(state) ++
          attackActions(state) ++ List(Action.EndTurn)

// Everything `player` may do now: the acting player's legalActions, and for the other player only
// conceding (1-2-3). Each view's `legal` is this.
private[optcg] def legalActionsFor(state: GameState, player: PlayerId): List[Action] =
  if player == actingPlayer(state) then legalActions(state)
  else if isOver(state) then Nil
  else List(Action.Concede(player))

private[optcg] def actingPlayer(state: GameState): PlayerId = state.pending match
  case Some(p) => p.decider // may be the non-turn player, e.g. their [On K.O.]
  case None => state.pregame match
    case Some(Pregame.ChooseOrder(chooser))    => chooser
    case Some(Pregame.StartOfGame(chooser, _)) => chooser // never seen without a question: the engine moves on
    case Some(Pregame.Mulligan(decider))       => decider
    case None => if state.battle.isDefined then opponent(state.turn) else state.turn

private[optcg] def isOver(state: GameState): Boolean = state.result.isDefined

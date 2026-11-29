package optcg.engine

import optcg.model.*

// Battles (7-1): declaring an attack, the Block and Counter Steps, the Damage Step, K.O., the End of the Battle.

// End of the Attack Step, after its auto effects resolved (7-1-1-3):
// - if the attacker or target moved areas, go to the End of the Battle (7-1-1-4)
// - otherwise the Block Step, which only pauses for a usable [Blocker]. The board is public, so
//   skipping it reveals nothing. (The Counter Step always pauses: skipping it would reveal that
//   the defender has no counters in hand.)
private[optcg] def endAttackStep(state: GameState, battle: Battle): GameState =
  if !bothStillThere(state, battle) then state.copy(battle = Some(battle.copy(step = BattleStep.EndOfBattle)))
  else
    val next = if blockers(state, battle).isEmpty then BattleStep.Counter else BattleStep.Block
    state.copy(battle = Some(battle.copy(step = next)))

// The end of the Block Step, once the [On Block] effects have resolved: if the attacker or the
// target left the field, straight to the End of the Battle, with no Counter Step (7-1-2-3)
private[optcg] def endBlockStep(state: GameState, battle: Battle): GameState =
  if !bothStillThere(state, battle) then state.copy(battle = Some(battle.copy(step = BattleStep.EndOfBattle)))
  else state.copy(battle = Some(battle.copy(step = BattleStep.Counter)))

// Are the attacking and the attacked card still on the field? Checked when the Attack Step and the
// Block Step end (7-1-1-4, 7-1-2-3); the Damage Step finds out by itself (7-1-3-1-3).
private[optcg] def bothStillThere(state: GameState, battle: Battle): Boolean =
  powerOf(state, state.turn, battle.attacker).isDefined && powerOf(state, opponent(state.turn), battle.target).isDefined

// The defender's [Blocker]s that can block this battle (10-1-4-1, 10-1-7-1): active, with
// [Blocker] now (printed or gained), not forbidden to block (1-3-3), not the attacked card itself,
// and the attacker isn't [Unblockable]. A missing attacker isn't treated as Unblockable; the battle
// then ends without damage anyway.
private[optcg] def blockers(state: GameState, battle: Battle): List[InstanceId] =
  val defender = opponent(state.turn)
  if hasKeyword(state, state.turn, battle.attacker, Keyword.Unblockable) then Nil
  else state.players(defender).board.collect {
    case c if !c.rested && CardRef.Char(c.instanceId) != battle.target &&
              hasKeyword(state, defender, CardRef.Char(c.instanceId), Keyword.Blocker) &&
              !cantActivateBlocker(state, defender, c) =>
      c.instanceId
  }

// Is [Blocker] forbidden on this card right now (1-3-3), by a "can't" on the card or on its player?
private[optcg] def cantActivateBlocker(state: GameState, owner: PlayerId, c: CardInPlay): Boolean =
  val ref = CardRef.Char(c.instanceId)
  cant(state, owner, ref, Restriction.Block) ||
    state.restrictions.exists(r => r.player == owner && (r.what match
      case PlayerCant.ActivateBlocker(where) => allHold(current(state), Chosen(owner, ref), c.card, where, isSource = false)
      case PlayerCant.PlayCards(_)           => false))

private[optcg] def blockActions(state: GameState, battle: Battle): List[Action] =
  blockers(state, battle).map(Action.Block(_)) :+ Action.NoBlock

// Rest the blocker; it takes the place of the attacked card. Only once per battle (7-1-2-1): the
// battle moves on to EndOfBlock, where its [On Block] effects (10-2-15-1, which listen for Blocked)
// resolve, then endBlockStep moves on; Block is no longer accepted.
private[optcg] def block(state: GameState, battle: Battle, instanceId: InstanceId): Either[GameError, Outcome] =
  val ref = CardRef.Char(instanceId)
  for _ <- Either.cond(blockers(state, battle).contains(instanceId), (), GameError.IllegalBlocker(ref))
  yield
    val blocked = updateOpponent(state)(p => rest(p, ref))
      .copy(battle = Some(battle.copy(target = ref, step = BattleStep.EndOfBlock)))
    Outcome(blocked).emit(GameEvent.Blocked(opponent(state.turn), instanceId))

// Counter cards (7-1-3-1-1), the attacked card listed first since it's the usual target, then
// affordable [Counter] Events (7-1-3-1-2), then stopping
private[optcg] def counterActions(state: GameState, battle: Battle): List[Action] =
  val defenderId = opponent(state.turn)
  val defender = state.players(defenderId)
  val cards   = defender.hand.collect { case c: Character if counterOf(state, defenderId, c) > 0 => c.id }.distinct
  // the attacked card first if it's still there (a [Counter] Event may have removed it)
  val (attacked, others) = ownCards(defender).partition(_ == battle.target)
  val targets = attacked ++ others
  (for id <- cards; t <- targets yield Action.Counter(id, t)) ++ eventActions(state, defenderId, Timing.Counter) :+ Action.NoCounter

private[optcg] def canAttackThisTurn(state: GameState): Boolean = state.turnCount > 2

// The turn player's cards that can attack now: active, not forbidden to attack (1-3-3), and a
// Character played this turn only with [Rush] (10-1-1-1) or [Rush: Character] (10-1-6-1) (3-7-4).
// Keywords count whether printed or gained. The first-turn rule (6-5-6-1) still applies, through
// canAttackThisTurn.
private[optcg] def attackers(state: GameState): List[CardRef] =
  val owner = state.turn
  val p = state.players(owner)
  def may(ref: CardRef) = !cant(state, owner, ref, Restriction.Attack)
  def mayAttackYet(c: CardInPlay) =
    val ref = CardRef.Char(c.instanceId)
    !c.playedThisTurn || hasKeyword(state, owner, ref, Keyword.Rush) || hasKeyword(state, owner, ref, Keyword.RushCharacter)
  val leader = if !p.leader.rested && may(CardRef.Leader) then List(CardRef.Leader) else Nil
  leader ++ p.board.filter(c => !c.rested && mayAttackYet(c)).map(c => CardRef.Char(c.instanceId)).filter(may)

// What `attacker` may attack: the opponent's Leader or one of their rested Characters (7-1-1-2). A
// Character attacking the turn it's played only thanks to [Rush: Character] may attack only
// Characters (10-1-6-1); with [Rush] it may attack anything.
private[optcg] def targetsFor(state: GameState, attacker: CardRef): List[CardRef] =
  val foe = state.players(opponent(state.turn))
  val chars = foe.board.filter(_.rested).map(c => CardRef.Char(c.instanceId))
  val onlyCharacters = attacker match
    case CardRef.Char(id) =>
      state.players(state.turn).board.find(_.instanceId == id)
        .exists(c => c.playedThisTurn && !hasKeyword(state, state.turn, attacker, Keyword.Rush))
    case CardRef.Leader | CardRef.Stage(_) => false
  if onlyCharacters then chars else CardRef.Leader :: chars

private[optcg] def attackActions(state: GameState): List[Action] =
  if !canAttackThisTurn(state) then Nil
  else for
    a <- attackers(state)
    t <- targetsFor(state, a)
  yield Action.Attack(a, t)

private[optcg] def playCounter(state: GameState, battle: Battle, cardId: String, target: CardRef): Either[GameError, Outcome] =
  val defender = state.players(opponent(state.turn))
  for
    card <- defender.hand.collectFirst{ case c: Character if c.id == cardId => c }
              .toRight(GameError.CardNotInHand(cardId))
    counter = counterOf(state, opponent(state.turn), card) // its highest counter, as changed by effects (2-10-3, 2-10-4)
    _ <- Either.cond(counter > 0, (), GameError.NoCounterValue(cardId))
    _ <- Either.cond(ownCards(defender).contains(target), (), GameError.IllegalTarget(target))
  yield
    val paid = updateOpponent(state)(p => p.copy(hand = removeFirst(p.hand, card), trash = p.trash :+ card))
    Outcome(addModifier(paid, Modifier(opponent(state.turn), target, Change.Power(counter), Expiry.EndOfBattle)),
            List(GameEvent.CounterUsed(opponent(state.turn), card, target, counter)))

// 7-1-5-1: the battle ends. BattleEnded makes its "at the end of the battle" effects activate
// (7-1-5-2) while "during this battle" effects still apply; then endBattle.
private[optcg] def closeBattle(state: GameState, battle: Battle): Outcome =
  Outcome(state.copy(battle = Some(battle.copy(step = BattleStep.Ended))))
    .emit(GameEvent.BattleEnded(state.turn, battle.attacker, battle.target))

// The battle is over (7-1-5-3, 7-1-5-4): "during this battle" effects end, and so do delayed
// effects for its end that never came (the game ended first)
private[optcg] def endBattle(state: GameState): GameState =
  expire(state.copy(battle = None, delayed = state.delayed.filterNot(_.at == Moment.EndOfThisBattle)), _ == Expiry.EndOfBattle)

// The Damage Step (7-1-4). The battle then moves to EndOfBattle: its auto effects (e.g. [On K.O.])
// resolve while "this battle" effects still apply, then proceed ends the battle (7-1-5).
private[optcg] def resolveBattle(state: GameState, battle: Battle): Outcome =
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
      case CardRef.Char(id) => // K.O.'d, unless it can't be (1-3-3) or a replacement effect replaces it (8-1-3-4)
        val defender = opponent(state.turn)
        resolveList(damageDone, Continuation(defender, CardRef.Leader,
          List(Effect.Happen(Happening.KO(Chosen(defender, CardRef.Char(id)), inBattle = true, None), Nil))))
      case CardRef.Stage(_) => Outcome(damageDone) // never reached: a Stage can't be attacked
    case Some((false, _)) => Outcome(damageDone) // the defender wins: nothing happens
    case None             => Outcome(damageDone) // 7-1-3-1-3: the attacker or target left the field, so no Damage Step

// Damage Step against a Leader (7-1-4-1-1):
// - the win check happens once, when damage is determined: 0 Life then means the attacker wins (7-1-4-1-1-1)
// - otherwise each point of damage moves the top Life card (7-1-4-1-1-2), repeated per point (7-1-4-1-1-3).
//   A point with no Life card left moves nothing, so Double Attack against 1 Life takes that card
//   but doesn't win the game.
// - Banish (10-1-3-1) sends the cards to the trash instead of the hand, so no [Trigger]
// - each life card pauses the damage with a question for its owner (takeLife, LifeTriggers.scala)
private[optcg] def damageLeader(state: GameState, damage: Int = 1, banish: Boolean = false): Outcome =
  val defenderId = opponent(state.turn)
  val defender = state.players(defenderId)
  if defender.life.isEmpty then
    Outcome(state.copy(result = Some(GameResult.Winner(state.turn))))
      .emit(GameEvent.LeaderDamaged(defenderId, 0, banish))
  else takeLife(state, defenderId, damage, banish, Continuation(defenderId, CardRef.Leader, Nil))

// K.O. (10-2-1-2): move `owner`'s character to their trash. Emits CharacterKOd with the card as
// it was on the field, which [On K.O.] needs (10-2-17-1). Only for battles and effects: a rule
// trash (3-7-6-1-1) isn't a K.O. (10-2-1-3) and must not come through here.
private[optcg] def koCharacter(state: GameState, owner: PlayerId, instanceId: InstanceId): Outcome =
  state.players(owner).board.find(_.instanceId == instanceId) match
    case None => Outcome(state)
    case Some(card) =>
      val changes = effectChanges(current(state), owner, CardRef.Char(instanceId)) // as on the field, for [On K.O.]
      val koed = updatePlayer(state, owner)(p =>
        p.copy(board = p.board.filterNot(_.instanceId == instanceId), trash = p.trash :+ card.card))
      Outcome(koed).emit(GameEvent.CharacterKOd(owner, card, changes))

private[optcg] def attackWith(state: GameState, attacker: CardRef, target: CardRef): Either[GameError, Outcome] =
  for
    _ <- Either.cond(canAttackThisTurn(state), (), GameError.CantAttackYet)
    _ <- Either.cond(attackers(state).contains(attacker), (), GameError.IllegalAttacker(attacker))
    _ <- Either.cond(targetsFor(state, attacker).contains(target), (), GameError.IllegalTarget(target))
  yield
    // Attack Step (7-1-1): rest the attacker and declare the attack. Its auto effects resolve
    // in runUntilDecision, then endAttackStep moves on to the Block or Counter Step.
    val attacked = updateActive(state)(p => rest(p, attacker))
      .copy(battle = Some(Battle(attacker, target, step = BattleStep.Attack)))
    Outcome(attacked).emit(GameEvent.AttackDeclared(state.turn, attacker, target))

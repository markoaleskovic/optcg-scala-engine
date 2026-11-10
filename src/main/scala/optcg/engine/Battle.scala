package optcg.engine

import optcg.model.*

// Battles (7-1): declaring an attack, the Block and Counter Steps, the Damage Step, K.O., the End of the Battle.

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

def canAttackThisTurn(state: GameState): Boolean = state.turnCount > 2

// A Character played this turn can't attack (3-7-4), unless it has [Rush] (10-1-1-1) or [Rush: Character]
// (10-1-6-1). The first-turn rule (6-5-6-1) still applies to both, through canAttackThisTurn.
def attackers(p: Player): List[CardRef] =
  val leader = if p.leader.rested then Nil else List(CardRef.Leader)
  def mayAttackYet(c: CardInPlay) =
    !c.playedThisTurn || c.card.keywords.contains(Keyword.Rush) || c.card.keywords.contains(Keyword.RushCharacter)
  val chars = p.board
    .filter(c => !c.rested && mayAttackYet(c) && !c.statuses.contains(Status.CantAttack))
    .map(c => CardRef.Char(c.instanceId))
  leader ++ chars

// What `attacker` may attack: the opponent's Leader or one of their rested Characters (7-1-1-2). A
// Character attacking the turn it's played only thanks to [Rush: Character] may attack only
// Characters (10-1-6-1); with [Rush] it may attack anything.
def targetsFor(active: Player, attacker: CardRef, foe: Player): List[CardRef] =
  val chars = foe.board.filter(_.rested).map(c => CardRef.Char(c.instanceId))
  val onlyCharacters = attacker match
    case CardRef.Char(id) =>
      active.board.find(_.instanceId == id).exists(c => c.playedThisTurn && !c.card.keywords.contains(Keyword.Rush))
    case CardRef.Leader | CardRef.Stage(_) => false
  if onlyCharacters then chars else CardRef.Leader :: chars

def attackActions(state: GameState, active: Player): List[Action] =
  if !canAttackThisTurn(state) then Nil
  else
    val foe = state.players(opponent(state.turn))
    for
      a <- attackers(active)
      t <- targetsFor(active, a, foe)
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

// End of the Battle (7-1-5): the battle closes and "during this battle" effects end
def endBattle(state: GameState): GameState =
  expire(state.copy(battle = None), Duration.ThisBattle)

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
// - each life card pauses the damage with a question for its owner (takeLife, LifeTriggers.scala)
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
    _ <- Either.cond(targetsFor(active, attacker, foe).contains(target), (), GameError.IllegalTarget(target))
  yield
    // Attack Step (7-1-1): rest the attacker and declare the attack. Its auto effects resolve
    // in runUntilDecision, then endAttackStep moves on to the Block or Counter Step.
    val attacked = updateActive(state)(p => rest(p, attacker))
      .copy(battle = Some(Battle(attacker, target, step = BattleStep.Attack)))
    Outcome(attacked).emit(GameEvent.AttackDeclared(state.turn, attacker, target))

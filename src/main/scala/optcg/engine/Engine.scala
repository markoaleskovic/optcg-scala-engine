package optcg.engine

import optcg.model.*

def step(state: GameState, action: Action): Either[GameError, GameState] =
  if isOver(state) then Left(GameError.GameOver)
  else if state.phase != Phase.Main then
    Left(GameError.WrongPhase(Phase.Main, state.phase))
  else state.battle match
    case Some(battle) => battleStep(state, battle, action)
    case None => mainStep(state, action)

def mainStep(state: GameState, action: Action): Either[GameError, GameState] = action match
  case Action.EndTurn                     => Right(enterPhase(Phase.End, state))
  case Action.PlayCharacter(cardId)       => playCharacter(state, cardId)
  case Action.Attack(a, t)                => attackWith(state, a, t)
  case Action.AttachDon(target)           => attachDon(state, target)
  case Action.Counter(_) => Left(GameError.NoBattle)
  case Action.NoCounter => Left(GameError.NoBattle)

def battleStep(state: GameState, battle: Battle, action: Action): Either[GameError, GameState] = action match
  case Action.Counter(cardId) => playCounter(state, battle, cardId)
  case Action.NoCounter => Right(resolveBattle(state.copy(battle = None), battle))
  case _ => Left(GameError.BattlePending)

 
def playCharacter(state: GameState, cardId: String): Either[GameError, GameState] =
  val active = state.players(state.turn)
  for
    card <- active.hand.collectFirst { case c: Character if c.id == cardId => c }
              .toRight(GameError.CardNotInHand(cardId))
    _    <- Either.cond(card.cost <= active.activeDon, (),
              GameError.NotEnoughDon(card.cost, active.activeDon))
    _    <- Either.cond(active.board.size < 5, (), GameError.BoardFull)
  yield
    val (instanceId, withId) = mintInstanceId(state)
    val inPlay = CardInPlay(instanceId, card, rested = false, playedThisTurn = true)
    updateActive(withId) { p =>
      p.copy(
        hand = removeFirst(p.hand, card),
        board = p.board :+ inPlay,
        activeDon = p.activeDon - card.cost
      )
    }

//mint a new instance id
def mintInstanceId(state: GameState): (String, GameState) =
  val id = "c" + state.nextInstanceId
  (id, state.copy(nextInstanceId = state.nextInstanceId + 1))

def removeFirst[A](xs: List[A], x: A): List[A] =
  xs.indexOf(x) match
    case -1 => xs
    case i => xs.patch(i,Nil,1)

def legalActions(state: GameState): List[Action] = 
  if isOver(state) || state.phase != Phase.Main then Nil
  else state.battle match
    case Some(_) => counterActions(state.players(opponent(state.turn)))
    case None =>
      val active = state.players(state.turn)
      playActions(active) ++ donActions(active) ++ attackActions(state, active) ++ List(Action.EndTurn)

def playActions(active: Player): List[Action] =
  if active.board.size >= 5 then Nil
  else active.hand.collect {
    case c: Character if c.cost <= active.activeDon => Action.PlayCharacter(c.id)
  }.distinct

def counterActions(defender: Player): List[Action] = 
  defender.hand.collect { case c: Character if c.counter > 0 => Action.Counter(c.id) }.distinct :+ Action.NoCounter

def actingPlayer(state: GameState): PlayerId = 
  if state.battle.isDefined then opponent(state.turn) else state.turn

def canAttackThisTurn(state: GameState): Boolean = state.turnCount > 2

def attackers(p: Player): List[CardRef] =
  val leader = if p.leaderRested then Nil else List(CardRef.Leader)
  val chars = p.board
    .filter(c => !c.rested && !c.playedThisTurn && !c.statuses.contains(Status.CantAttack))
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

def playCounter(state: GameState, battle: Battle, cardId: String): Either[GameError, GameState] = 
  val defender = state.players(opponent(state.turn))
  for
    card <- defender.hand.collectFirst{ case c: Character if c.id == cardId => c }
              .toRight(GameError.CardNotInHand(cardId))
    _ <- Either.cond(card.counter > 0, (), GameError.NoCounterValue(cardId))
  yield
    val paid = updateOpponent(state)(p => p.copy(hand = removeFirst(p.hand, card), trash = p.trash :+ card))
    paid.copy(battle = Some(battle.copy(counterPower = battle.counterPower + card.counter)))



def donTargets(p: Player): List[CardRef] = 
  CardRef.Leader :: p.board.map(c => CardRef.Char(c.instanceId))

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
    attached.copy(activeDon = p.activeDon - 1)
  }

def rest(p: Player, ref: CardRef): Player = ref match
  case CardRef.Leader => p.copy(leaderRested = true)
  case CardRef.Char(id) => updateChar(p, id)(_.copy(rested = true))

def powerOf(state: GameState, owner: PlayerId, ref: CardRef): Int =
  val p = state.players(owner)
  val (base, don) = ref match
    case CardRef.Leader => (p.leader.power, p.leaderDon)
    case CardRef.Char(id) =>
      p.board.find(_.instanceId == id).map(c => (c.card.power, c.attachedDon)).getOrElse((0,0))
  if owner == state.turn then base + don * 1000 else base

def resolveBattle(state: GameState, battle: Battle): GameState =
  val atk = powerOf(state, state.turn, battle.attacker)
  val dfn = powerOf(state, opponent(state.turn), battle.target) + battle.counterPower
  if atk < dfn then state
  else battle.target match
    case CardRef.Leader => damageLeader(state)
    case CardRef.Char(id) => koCharacter(state, id)

def damageLeader(state: GameState): GameState = 
  state.players(opponent(state.turn)).life match
    case Nil => state.copy(result = Some(GameResult.Winner(state.turn)))
    case top :: rest => updateOpponent(state)(p => p.copy(life = rest, hand = p.hand :+ top))

def koCharacter(state: GameState, instanceId: String): GameState = 
  updateOpponent(state) { p => 
    val (koed, remaining) = p.board.partition(_.instanceId == instanceId)
    p.copy(board = remaining, trash = p.trash ++ koed.map(_.card))
  }

def attackWith(state: GameState, attacker: CardRef, target: CardRef): Either[GameError, GameState] =
  val active = state.players(state.turn)
  val foe = state.players(opponent(state.turn))
  for
    _ <- Either.cond(canAttackThisTurn(state), (), GameError.CantAttackYet)
    _ <- Either.cond(attackers(active).contains(attacker), (), GameError.IllegalAttacker(attacker))
    _ <- Either.cond(targets(foe).contains(target), (), GameError.IllegalTarget(target))
  yield
    updateActive(state)(p => rest(p, attacker))
      .copy(battle = Some(Battle(attacker, target)))
    

def isOver(state: GameState): Boolean = state.result.isDefined

def updateChar(p: Player, instanceId: String)(f: CardInPlay => CardInPlay): Player = 
  p.copy(board = p.board.map(c => if c.instanceId == instanceId then f(c) else c))



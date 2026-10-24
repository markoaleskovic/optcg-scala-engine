def step(state: GameState, action: Action): Either[GameError, GameState] =
  if isOver(state) then Left(GameError.GameOver)
  else if state.phase != Phase.Main then
    Left(GameError.WrongPhase(Phase.Main, state.phase))
  else action match
    case Action.EndTurn                     => Right(enterPhase(Phase.End, state))
    case Action.PlayCharacter(cardId)       => playCharacter(state, cardId)
    case Action.Attack(a, t)                => attackWith(state, a, t)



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
  else
    val active = state.players(state.turn)
    playActions(active) ++ attackActions(state, active) ++ List(Action.EndTurn)

def playActions(active: Player): List[Action] =
  if active.board.size >= 5 then Nil
  else active.hand.collect {
    case c: Character if c.cost <= active.activeDon => Action.PlayCharacter(c.id)
  }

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

def rest(p: Player, ref: CardRef): Player = ref match
  case CardRef.Leader => p.copy(leaderRested = true)
  case CardRef.Char(id) =>
    p.copy(board = p.board.map(c => if c.instanceId == id then c.copy(rested = true) else c))

def powerOf(p: Player, ref: CardRef): Int = ref match
  case CardRef.Leader => p.leader.power
  case CardRef.Char(id) => p.board.find(_.instanceId == id).map(_.card.power).getOrElse(0)

def resolveBattle(state: GameState, attacker: CardRef, target: CardRef): GameState =
  val atk = powerOf(state.players(state.turn), attacker)
  val dfn = powerOf(state.players(opponent(state.turn)), target)
  if atk < dfn then state
  else target match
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
    val declared = updateActive(state)(p => rest(p,attacker))
    resolveBattle(declared, attacker, target)

def isOver(state: GameState): Boolean = state.result.isDefined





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


def attackActions(state: GameState, active: Player): List[Action] =
  val foe = state.players(opponent(state.turn))
  val attackers = active.board.filter(c => !c.rested && c.playedThisTurn) 
  val targets = foe.leader.id :: foe.board.filter(_.rested).map(_.card.id)
  for
    a <- attackers
    t <- targets
  yield Action.Attack(a.instanceId, t)



def step(state: GameState, action: Action): Either[GameError, GameState] =
  if isOver(state) then Left(GameError.GameOver)
  else if state.phase != Phase.Main then
    Left(GameError.WrongPhase(Phase.Main, state.phase))
  else action match
    case Action.EndTurn                     => Right(enterPhase(Phase.End, state))
    case Action.PlayCharacter(cardId)       => playCharacter(state, cardId)
    case Action.Attack(aId, tId)                   => attackWith(state, aId, tId)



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


def attackWith(state: GameState, attackerId: String, targetId: String): Either[GameError, GameState] =
  Left(GameError.NotImplemented)

def isOver(state: GameState): Boolean = state.result.isDefined





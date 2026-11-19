package optcg.engine

import optcg.model.*

// Reading and changing the game state: players, cards in play (one lookup and one update for the
// Leader, Characters and the Stage), instance ids.

//mint a new instance id
private[optcg] def mintInstanceId(state: GameState): (InstanceId, GameState) =
  val id = InstanceId("c" + state.nextInstanceId)
  (id, state.copy(nextInstanceId = state.nextInstanceId + 1))

private[optcg] def removeFirst[A](xs: List[A], x: A): List[A] =
  xs.indexOf(x) match
    case -1 => xs
    case i => xs.patch(i,Nil,1)

// A player's leader and characters
private[optcg] def ownCards(p: Player): List[CardRef] =
  CardRef.Leader :: p.board.map(c => CardRef.Char(c.instanceId))

private[optcg] def rest(p: Player, ref: CardRef): Player = updateInPlay(p, ref)(_.copy(rested = true))

private[optcg] def updatePlayer(state: GameState, id: PlayerId)(f: Player => Player): GameState = 
  val updated = f(state.players(id))
  state.copy(players = state.players.updated(id, updated))

private[optcg] def updateActive(state: GameState)(f: Player => Player): GameState = 
  updatePlayer(state, state.turn)(f)

private[optcg] def updateOpponent(state: GameState)(f: Player => Player): GameState =
  updatePlayer(state, opponent(state.turn))(f)

private[optcg] def opponent(id: PlayerId): PlayerId = id match
  case PlayerId.P1 => PlayerId.P2
  case PlayerId.P2 => PlayerId.P1

// --- Cards in play: the one lookup and the one update every "card at this CardRef" goes through ---
// (findInPlay, not inPlay: the tests' helper that builds a card in play is called inPlay)

// The card in play at `ref`, or None if it isn't there (it left, or never was)
private[optcg] def findInPlay(p: CardsInPlay, ref: CardRef): Option[InPlay[Card]] = ref match
  case CardRef.Leader    => Some(p.leader)
  case CardRef.Char(id)  => p.board.find(_.instanceId == id)
  case CardRef.Stage(id) => p.stage.filter(_.instanceId == id)

// Change the in-play state of the card at `ref` (rested, DON!! given, …). `f` sees it as a card in
// play of any kind; only those state fields are taken back, so the card itself can't change here.
private[optcg] def updateInPlay(p: Player, ref: CardRef)(f: InPlay[Card] => InPlay[Card]): Player =
  def update[C <: Card](c: InPlay[C]): InPlay[C] =
    val n = f(c)
    c.copy(rested = n.rested, playedThisTurn = n.playedThisTurn, attachedDon = n.attachedDon)
  ref match
    case CardRef.Leader    => p.copy(leader = update(p.leader))
    case CardRef.Char(id)  => p.copy(board = p.board.map(c => if c.instanceId == id then update(c) else c))
    case CardRef.Stage(id) => p.copy(stage = p.stage.map(s => if s.instanceId == id then update(s) else s))

// Every card a player has in play with its ref: the Leader, Characters in board order, then the Stage
private[optcg] def allInPlay(p: CardsInPlay): List[(CardRef, InPlay[Card])] =
  (CardRef.Leader -> p.leader) :: p.board.map(c => CardRef.Char(c.instanceId) -> c) ++
    p.stage.map(s => CardRef.Stage(s.instanceId) -> s)

private[optcg] def cardAt(state: GameState, c: Chosen): Option[Card] = findInPlay(state.players(c.owner), c.ref).map(_.card)

private[optcg] def isRested(state: GameState, c: Chosen): Boolean   = findInPlay(state.players(c.owner), c.ref).exists(_.rested)

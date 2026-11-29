package optcg.engine

import optcg.model.*

// Main Phase plays (6-5-3-1, 6-5-5): paying for a card from the hand, playing Characters, giving DON!!.

// Take a card of one `kind` from the hand and pay its cost with active DON!! (2-7-2 to 2-7-4), or say
// why not. Characters, Stages and Events all start here, and so do their action lists.
private[optcg] def payFromHand[C <: Card](state: GameState, player: PlayerId, cardId: String, wrongKind: GameError)
                          (kind: PartialFunction[Card, C]): Either[GameError, (C, GameState)] =
  val p = state.players(player)
  for
    card <- p.hand.find(_.id == cardId).toRight(GameError.CardNotInHand(cardId))
    c    <- kind.lift(card).toRight(wrongKind)
    _    <- Either.cond(!cantPlay(state, player, c), (), GameError.CantBePlayed(cardId)) // 4-7-2
    cost  = handCostOf(state, player, c).getOrElse(0) // as changed by effects (2-7-6)
    _    <- Either.cond(cost <= p.activeDon, (), GameError.NotEnoughDon(cost, p.activeDon))
  yield (c, updatePlayer(state, player)(q => q.copy(hand = removeFirst(q.hand, c), activeDon = q.activeDon - cost)))

// Is `player` forbidden to play this card from the hand right now (4-7-2, 1-3-3)?
private[optcg] def cantPlay(state: GameState, player: PlayerId, card: Card): Boolean =
  state.restrictions.exists(r => r.player == player && (r.what match
    case PlayerCant.PlayCards(where) => where.forall(handCardHolds(state, player, card, _))
    case PlayerCant.ActivateBlocker(_) => false))

// Play a Character from the hand: pay, make room on a full board (3-7-6-1), then place it
private[optcg] def playCharacter(state: GameState, cardId: String, replacing: Option[InstanceId]): Either[GameError, Outcome] =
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
private[optcg] def placeCharacter(state: GameState, owner: PlayerId, card: Character, replacing: Option[InstanceId],
                   rested: Boolean = false): Outcome =
  val (instanceId, withId) = mintInstanceId(state)
  val placed = updatePlayer(withId, owner) { p =>
    val (trashed, kept) = p.board.partition(c => replacing.contains(c.instanceId))
    p.copy(board = kept :+ InPlay(instanceId, card, rested = rested, playedThisTurn = true), trash = p.trash ++ trashed.map(_.card))
  }
  Outcome(placed).emit(GameEvent.CharacterPlayed(owner, instanceId))

// Every play `playCharacter` accepts, with or without making room on the board
private[optcg] def playActions(state: GameState): List[Action] =
  val p = state.players(state.turn)
  for
    id <- p.hand.map(_.id).distinct
    r  <- None :: p.board.map(c => Some(c.instanceId))
    if playCharacter(state, id, r).isRight
  yield Action.PlayCharacter(id, r)

private[optcg] def donTargets(p: Player): List[CardRef] = ownCards(p)

private[optcg] def donActions(active: Player): List[Action] =
  if active.activeDon <= 0 then Nil
  else donTargets(active).map(Action.AttachDon(_))

private[optcg] def attachDon(state: GameState, target: CardRef): Either[GameError, Outcome] =
  val active = state.players(state.turn)
  for
    _ <- Either.cond(active.activeDon > 0, (), GameError.NotEnoughDon(1, active.activeDon))
    _ <- Either.cond(donTargets(active).contains(target), (), GameError.IllegalTarget(target))
  yield Outcome(updateActive(state)(p =>
    updateInPlay(p, target)(c => c.copy(attachedDon = c.attachedDon + 1)).copy(activeDon = p.activeDon - 1)))

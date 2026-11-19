package optcg.engine

import optcg.model.*

// Order of setup (5-2-1-4 to 5-2-1-7):
//   flip winner chooses first/second -> both draw 5 -> first player keeps or mulligans
//   -> second player keeps or mulligans -> both place life -> turn 1 begins
private[optcg] def pregameStep(state: GameState, pg: Pregame, action: Action): Either[GameError, Outcome] =
  (pg, action) match
    case (Pregame.ChooseOrder(chooser), Action.GoFirst)  => Right(chooseOrder(state, chooser, first = chooser))
    case (Pregame.ChooseOrder(chooser), Action.GoSecond) => Right(chooseOrder(state, chooser, first = opponent(chooser)))
    case (Pregame.Mulligan(who), Action.Mulligan)        => Right(nextDecision(mulligan(state, who), who))
    case (Pregame.Mulligan(who), Action.KeepHand)        => Right(nextDecision(state, who))
    case _                                               => Left(GameError.SetupPending)

private[optcg] def pregameActions(pg: Pregame): List[Action] = pg match
  case Pregame.ChooseOrder(_)    => List(Action.GoFirst, Action.GoSecond)
  case Pregame.StartOfGame(_, _) => Nil // the engine moves on by itself
  case Pregame.Mulligan(_)       => List(Action.KeepHand, Action.Mulligan)

// The order is chosen (5-2-1-5): "At the start of the game" effects activate next (5-2-1-5-1), from
// GameStarting; the decks are kept as they are now so finishStartOfGame can tell which changed
private[optcg] def chooseOrder(state: GameState, chooser: PlayerId, first: PlayerId): Outcome =
  val decks = PlayerId.values.map(id => id -> state.players(id).deck).toMap
  Outcome(state.copy(turn = first, pregame = Some(Pregame.StartOfGame(chooser, decks)))).emit(GameEvent.GameStarting(chooser))

// After "At the start of the game" effects: a deck they changed is shuffled by its owner (5-2-1-5-2),
// then both players draw 5 (5-2-1-6) and the first player decides on a mulligan
private[optcg] def finishStartOfGame(state: GameState, decks: Map[PlayerId, List[Card]]): Outcome =
  val shuffled = PlayerId.values.toList.foldLeft(Outcome(state)) { (o, id) =>
    if o.state.players(id).deck == decks(id) then o
    else o.flatMap { s =>
      val (deck, seeded) = withRng(s)(shuffle(s.players(id).deck, _))
      Outcome(updatePlayer(seeded, id)(_.copy(deck = deck))).emit(GameEvent.DeckShuffled(id))
    }
  }
  shuffled.map { s =>
    val dealt = PlayerId.values.foldLeft(s)((acc, id) => updatePlayer(acc, id)(drawOpeningHand))
    dealt.copy(pregame = Some(Pregame.Mulligan(s.turn)))
  }

private[optcg] def drawOpeningHand(p: Player): Player =
  val (hand, rest) = draw(p.deck, 5)
  p.copy(hand = hand, deck = rest)

// Hand back into the deck, reshuffle with the game's seed, draw 5 (5-2-1-6-1)
private[optcg] def mulligan(state: GameState, who: PlayerId): GameState =
  val p = state.players(who)
  val (reshuffled, seeded) = withRng(state)(shuffle(p.hand ++ p.deck, _))
  updatePlayer(seeded, who)(q => drawOpeningHand(q.copy(hand = Nil, deck = reshuffled)))

// The first player (state.turn) decides first, then the second; after that the game starts
private[optcg] def nextDecision(state: GameState, who: PlayerId): Outcome =
  if who == state.turn then Outcome(state.copy(pregame = Some(Pregame.Mulligan(opponent(who)))))
  else startGame(state)

private[optcg] def startGame(state: GameState): Outcome =
  val withLife = PlayerId.values.foldLeft(state)((s, id) => updatePlayer(s, id)(placeLife(_, lifeValueOf(s, id))))
  enterPhase(Phase.Refresh, withLife.copy(pregame = None))

// 5-2-1-7: as many cards as the Life value (2-9-2, made greater by effects, 2-9-4); the top card of the
// deck ends up at the BOTTOM of the life area. life.head is the card damage takes first, so the drawn
// cards are reversed.
private[optcg] def placeLife(p: Player, lifeValue: Int): Player =
  val (life, rest) = draw(p.deck, lifeValue)
  p.copy(life = life.reverse.map(InLife(_)), deck = rest)

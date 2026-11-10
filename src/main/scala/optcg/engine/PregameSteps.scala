package optcg.engine

import optcg.model.*

// Order of setup (5-2-1-4 to 5-2-1-7):
//   flip winner chooses first/second -> both draw 5 -> first player keeps or mulligans
//   -> second player keeps or mulligans -> both place life -> turn 1 begins
def pregameStep(state: GameState, pg: Pregame, action: Action): Either[GameError, Outcome] =
  (pg, action) match
    case (Pregame.ChooseOrder(chooser), Action.GoFirst)  => Right(Outcome(chooseOrder(state, first = chooser)))
    case (Pregame.ChooseOrder(chooser), Action.GoSecond) => Right(Outcome(chooseOrder(state, first = opponent(chooser))))
    case (Pregame.Mulligan(who), Action.Mulligan)        => Right(nextDecision(mulligan(state, who), who))
    case (Pregame.Mulligan(who), Action.KeepHand)        => Right(nextDecision(state, who))
    case _                                               => Left(GameError.SetupPending)

def pregameActions(pg: Pregame): List[Action] = pg match
  case Pregame.ChooseOrder(_) => List(Action.GoFirst, Action.GoSecond)
  case Pregame.Mulligan(_)    => List(Action.KeepHand, Action.Mulligan)

def chooseOrder(state: GameState, first: PlayerId): GameState =
  val dealt = PlayerId.values.foldLeft(state)((s, id) => updatePlayer(s, id)(drawOpeningHand))
  dealt.copy(turn = first, pregame = Some(Pregame.Mulligan(first)))

def drawOpeningHand(p: Player): Player =
  val (hand, rest) = draw(p.deck, 5)
  p.copy(hand = hand, deck = rest)

// Hand back into the deck, reshuffle with the game's seed, draw 5 (5-2-1-6-1)
def mulligan(state: GameState, who: PlayerId): GameState =
  val p = state.players(who)
  val (reshuffled, seeded) = withRng(state)(shuffle(p.hand ++ p.deck, _))
  updatePlayer(seeded, who)(q => drawOpeningHand(q.copy(hand = Nil, deck = reshuffled)))

// The first player (state.turn) decides first, then the second; after that the game starts
def nextDecision(state: GameState, who: PlayerId): Outcome =
  if who == state.turn then Outcome(state.copy(pregame = Some(Pregame.Mulligan(opponent(who)))))
  else startGame(state)

def startGame(state: GameState): Outcome =
  val withLife = PlayerId.values.foldLeft(state)((s, id) => updatePlayer(s, id)(placeLife))
  enterPhase(Phase.Refresh, withLife.copy(pregame = None))

// 5-2-1-7: the top card of the deck ends up at the BOTTOM of the life area.
// life.head is the card damage takes first, so the drawn cards are reversed.
def placeLife(p: Player): Player =
  val (life, rest) = draw(p.deck, p.leader.card.life)
  p.copy(life = life.reverse, deck = rest)

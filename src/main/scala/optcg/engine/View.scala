package optcg.engine

import optcg.model.*

// What one player may see of the game (C10): open areas in full, secret areas only as a count
// (3-1-4, 3-1-5). An API sends these to GUIs, bots and other clients, never the GameState. Built
// only by engine.viewFor. A view is what the player can see now, not what they remember: a card
// revealed into the opponent's hand earlier is only counted here; remembering it is the client's
// job, from the events.
// In the engine package because `legal` holds Actions; the model doesn't depend on the engine.

// A zone as one player sees it: the cards, or only how many there are
enum Cards:
  case Shown(cards: List[Card])
  case Hidden(count: Int)

  def size: Int = this match
    case Shown(cards) => cards.size
    case Hidden(count) => count

// One player's side, as the viewer sees it. The open areas are as in Player; hand, deck and life
// are Shown or Hidden depending on who's looking.
case class SideView(
  leader: InPlay[Leader],
  hand: Cards,  // Shown to its owner only (3-4-2, 3-4-3)
  deck: Cards,  // Hidden from both (3-2-2)
  life: Cards,  // Hidden from both (3-10-2)
  board: List[CardInPlay],
  don: Int,
  activeDon: Int,
  trash: List[Card],
  stage: Option[StageInPlay],
  resolving: Option[Card] // a revealed [Trigger] card (10-1-5-1): open
  )

// `players` has the same shape as GameState.players, so card references resolve the same way.
// `legal`: the viewer's legal actions, empty when it isn't their move.
case class PlayerView(
  viewer: PlayerId,
  players: Map[PlayerId, SideView],
  turn: PlayerId,
  phase: Phase,
  turnCount: Int,
  result: Option[GameResult],
  pregame: Option[Pregame],
  battle: Option[Battle],
  modifiers: List[Modifier],
  queue: List[TriggerGroup], // triggers come from cards in play or K.O.'d ones: open
  usedOnce: Set[OnceKey],    // [Once Per Turn] uses are seen by both players
  acting: PlayerId,
  legal: List[Action]
  )

// The view of `state` for `viewer`. Both GameState and Player are taken apart field by field, so a
// new field doesn't compile until someone decides whether players may see it.
def viewFor(state: GameState, viewer: PlayerId): PlayerView =
  val GameState(players, turn, phase, turnCount,
                _, // nextInstanceId: the engine's counter for new instance ids
                result,
                _, // seed: hidden from both, it would predict every later shuffle
                battle, pregame, modifiers, queue,
                _, // pending: the next step
                usedOnce) = state
  def side(owner: PlayerId, p: Player): SideView =
    val Player(leader, hand, deck, life, board, don, activeDon, trash, stage, resolving) = p
    SideView(leader,
             hand = if owner == viewer then Cards.Shown(hand) else Cards.Hidden(hand.size),
             deck = Cards.Hidden(deck.size),
             life = Cards.Hidden(life.size),
             board, don, activeDon, trash, stage, resolving)
  val acting = actingPlayer(state)
  PlayerView(viewer, players.map((id, p) => id -> side(id, p)), turn, phase, turnCount, result, pregame,
             battle, modifiers, queue, usedOnce, acting,
             legal = if acting == viewer then legalActions(state) else Nil)

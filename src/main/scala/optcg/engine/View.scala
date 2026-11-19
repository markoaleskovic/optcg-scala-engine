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

  // the cards the viewer can see here: all of them, or none
  def shown: List[Card] = this match
    case Shown(cards) => cards
    case Hidden(_)    => Nil

// One player's side, as the viewer sees it. The open areas are as in Player; hand, deck and life
// are Shown or Hidden depending on who's looking. `power`: the current power of the Leader and each
// Character, as the engine calculates it (open: it follows from open things), so a client never
// has to.
case class SideView(
  leader: InPlay[Leader],
  hand: Cards,  // Shown to its owner only (3-4-2, 3-4-3)
  deck: Cards,  // Hidden from both (3-2-2)
  // top first: a face-up card is open (3-10-2-1), a face-down one is hidden from both, its owner too (3-10-2)
  life: List[Option[Card]],
  board: List[CardInPlay],
  don: Int,
  activeDon: Int,
  trash: List[Card],
  stage: Option[StageInPlay],
  resolving: Option[Card], // a revealed [Trigger] card (10-1-5-1): open
  power: Map[CardRef, Int],
  keywords: Map[CardRef, Set[Keyword]], // current keywords: printed, gained from effects, from permanent effects
  cost: Map[CardRef, Int],              // current cost of the Characters and Stage in play (2-7-6)
  // the hand's current costs and counters, in hand order, only for its owner (Nil when the hand is hidden)
  handCosts: List[Option[Int]],
  handCounters: List[Int]
  ) extends CardsInPlay

// `players` has the same shape as GameState.players, so card references resolve the same way.
// `legal`: the viewer's legal actions; when it isn't their move, only conceding (1-2-3).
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
  restrictions: List[PlayerRestriction], // "can't" effects on players: open
  delayed: List[Delayed],    // "at the end of this battle / turn" effects waiting: card text, open
  acting: PlayerId,
  pending: Option[PendingView],
  legal: List[Action]
  )

// A pending question as one player sees it. The player who answers it sees all of it; so does the
// other player, unless it holds cards from a secret area: then they see who decides and about what.
// Open has the question and the effect it's part of (`source`, a card of `controller`'s), not the
// rest of that effect: what runs after the answer is the engine's work, not something to show.
enum PendingView:
  case Open(decider: PlayerId, controller: PlayerId, source: CardRef, question: Question)
  case Secret(decider: PlayerId, what: SecretQuestion)

// The part of a question the other player may see: only counts, nothing that depends on the
// hidden cards (not even how many of them match)
enum SecretQuestion:
  case Search(looked: Int)                       // looking at the top `looked` cards of their deck (11-3-1)
  case PlaceCards(remaining: Int, to: Placement) // which cards go there, and in what order, is hidden (3-1-8)
  case ChooseCards(from: Zone, among: Int, to: Destination) // choosing from their hand of `among` cards (3-4-3)
  case LifeCard(remaining: Int)                // a life card, with a [Trigger] or not (C10); `remaining` damage follows
  // playing `card` on a full board: which Character to trash first (3-7-6-1). `card` is being played,
  // so it's open; the `stillToPlay` cards chosen with it are still in the hand
  case ChooseTrashToPlay(card: Character, candidates: List[CardRef], stillToPlay: Int)
  case ArrangeLife(owner: PlayerId, remaining: Int) // looking at Life cards: which ones is secret (11-3-1)

// The view of `state` for `viewer`. Both GameState and Player are taken apart field by field, so a
// new field doesn't compile until someone decides whether players may see it.
private[optcg] def viewFor(state: GameState, viewer: PlayerId): PlayerView =
  sightFor(state, viewer).copy(legal = legalActionsFor(state, viewer))

// The same without `legal`: what the player sees of the game itself. The loop rule compares these
// (11-1-1-2, Loops.scala), and `legal` depends on it.
private[optcg] def sightFor(state: GameState, viewer: PlayerId): PlayerView =
  val GameState(players, turn, phase, turnCount,
                _, // nextInstanceId: the engine's counter for new instance ids
                result,
                _, // seed: hidden from both, it would predict every later shuffle
                battle, pregame, modifiers, queue,
                pending, usedOnce, restrictions, delayed,
                _, // loops: past positions, hands and decks included; what they mean is in legal
                _) = state // cacheValues: how the engine runs, not part of the game
  def side(owner: PlayerId, p: Player): SideView =
    val Player(leader, hand, deck, life, board, don, activeDon, trash, stage, resolving) = p
    SideView(leader,
             hand = if owner == viewer then Cards.Shown(hand) else Cards.Hidden(hand.size),
             deck = Cards.Hidden(deck.size),
             life = life.map(l => Option.when(l.faceUp)(l.card)),
             board, don, activeDon, trash, stage, resolving,
             power = allInPlay(p).flatMap((ref, _) => powerOf(state, owner, ref).map(ref -> _)).toMap,
             keywords = allInPlay(p).flatMap((ref, _) => keywordsOf(state, owner, ref).map(ref -> _)).toMap,
             cost = allInPlay(p).flatMap((ref, _) => current(state).cost(owner, ref).map(ref -> _)).toMap,
             handCosts = if owner == viewer then hand.map(handCostOf(state, owner, _)) else Nil,
             handCounters = if owner == viewer then hand.map { case c: Character => counterOf(state, owner, c); case _ => 0 } else Nil)
  val acting = actingPlayer(state)
  // the decks as they were before "At the start of the game" effects are secret (3-2-2): only the step shows
  val openPregame = pregame.map {
    case Pregame.StartOfGame(chooser, _) => Pregame.StartOfGame(chooser, Map.empty)
    case other                           => other
  }
  PlayerView(viewer, players.map((id, p) => id -> side(id, p)), turn, phase, turnCount, result, openPregame,
             battle, modifiers, queue, usedOnce, restrictions, delayed, acting, pending.map(pendingFor(_, viewer)),
             legal = Nil)

private[optcg] def pendingFor(p: Pending, viewer: PlayerId): PendingView =
  val open = PendingView.Open(p.decider, p.rest.controller, p.rest.source, p.question)
  if viewer == p.decider then open
  else secretPart(p.question).fold(open)(PendingView.Secret(p.decider, _))

// What `q` hides from the player who doesn't answer it, or None when it's open to both. Every
// question is listed, so a new one doesn't compile until someone decides whether it hides anything.
private[optcg] def secretPart(q: Question): Option[SecretQuestion] = q match
  case Question.YesNo(_, _)              => None // the effect is card text
  case Question.ChooseTargets(_, _)      => None // cards in play
  case Question.OrderTriggers(_)         => None // triggers of cards in play or K.O.'d
  case Question.ReturnDon(_, _)          => None // DON!! are open
  case Question.ChooseOption(_)          => None // the options are card text
  case Question.Search(looked, _, _)     => Some(SecretQuestion.Search(looked.size))
  case Question.PlaceCards(remaining, _, to) => Some(SecretQuestion.PlaceCards(remaining.size, to))
  case q: Question.ChooseCards           =>
    Option.when(isSecret(q.from))(SecretQuestion.ChooseCards(q.from, q.cards.size, q.to)) // the trash is open
  case q: Question.ChooseTrashToPlay     =>
    Option.when(isSecret(q.from))(SecretQuestion.ChooseTrashToPlay(q.card, q.candidates, q.toPlay.size))
  case Question.LifeCard(_, remaining)   => Some(SecretQuestion.LifeCard(remaining))
  case q: Question.ArrangeLife           => Some(SecretQuestion.ArrangeLife(q.owner, q.remaining.size))

package optcg.engine

import optcg.model.*

// Which cards in play match a CardFilter, seen from the effect's `controller`.
// `power` is how current power is read: normally powerOf; permanent effects pass a version
// without permanent effects, so a filter like "with 5000 power or less" inside a permanent
// effect can't make powerOf depend on itself (a simplification of 8-1-3-3-5's ordering).
type PowerLookup = (PlayerId, CardRef) => Option[Int]

def sidesFor(controller: PlayerId, side: Side): List[PlayerId] = side match
  case Side.Yours     => List(controller)
  case Side.Opponents => List(opponent(controller))
  case Side.Either    => List(controller, opponent(controller)) // the controller's cards first

// --- Cards in play: the one lookup and the one update every "card at this CardRef" goes through ---
// (findInPlay, not inPlay: the tests' helper that builds a card in play is called inPlay)

// The card in play at `ref`, or None if it isn't there (it left, or never was)
def findInPlay(p: Player, ref: CardRef): Option[InPlay[Card]] = ref match
  case CardRef.Leader    => Some(p.leader)
  case CardRef.Char(id)  => p.board.find(_.instanceId == id)
  case CardRef.Stage(id) => p.stage.filter(_.instanceId == id)

// Change the in-play state of the card at `ref` (rested, DON!! given, …). `f` sees it as a card in
// play of any kind; only those state fields are taken back, so the card itself can't change here.
def updateInPlay(p: Player, ref: CardRef)(f: InPlay[Card] => InPlay[Card]): Player =
  def update[C <: Card](c: InPlay[C]): InPlay[C] =
    val n = f(c)
    c.copy(rested = n.rested, playedThisTurn = n.playedThisTurn, attachedDon = n.attachedDon, statuses = n.statuses)
  ref match
    case CardRef.Leader    => p.copy(leader = update(p.leader))
    case CardRef.Char(id)  => p.copy(board = p.board.map(c => if c.instanceId == id then update(c) else c))
    case CardRef.Stage(id) => p.copy(stage = p.stage.map(s => if s.instanceId == id then update(s) else s))

// Every card a player has in play with its ref: the Leader, Characters in board order, then the Stage
def allInPlay(p: Player): List[(CardRef, InPlay[Card])] =
  (CardRef.Leader -> p.leader) :: p.board.map(c => CardRef.Char(c.instanceId) -> c) ++
    p.stage.map(s => CardRef.Stage(s.instanceId) -> s)

def cardAt(state: GameState, c: Chosen): Option[Card] = findInPlay(state.players(c.owner), c.ref).map(_.card)
def isRested(state: GameState, c: Chosen): Boolean   = findInPlay(state.players(c.owner), c.ref).exists(_.rested)

// A predicate on a card in play: power and rested/active come from the field, the rest from the card
def predicateHolds(state: GameState, c: Chosen, card: Card, pred: Predicate, power: PowerLookup): Boolean =
  pred match
    case Predicate.PowerAtMost(n) => power(c.owner, c.ref).exists(_ <= n) // current power (2-6-3)
    case Predicate.Rested         => isRested(state, c)
    case Predicate.Active         => !isRested(state, c)
    case Predicate.Not(p)         => !predicateHolds(state, c, card, p, power)
    case other                    => cardHolds(card, other)

// A predicate on a card itself, wherever it is (deck, hand, trash): printed values only.
// Active / rested are card states that only exist in play (4-4-1), so they never hold here.
def cardHolds(card: Card, pred: Predicate): Boolean = pred match
  case Predicate.CostAtMost(n)   => costOf(card).exists(_ <= n) // a Leader has no cost
  case Predicate.PowerAtMost(n)  => printedPower(card).exists(_ <= n)
  case Predicate.Rested | Predicate.Active => false
  case Predicate.HasType(t)      => hasType(card, t)
  case Predicate.TypeContains(s) => typeContains(card, s)
  case Predicate.Named(n)        => hasName(card, n)
  case Predicate.NameContains(s) => nameContains(card, s)
  case Predicate.HasColor(col)   => card.colors.contains(col)
  case Predicate.HasAttribute(a) => hasAttribute(card, a)
  case Predicate.OfCategory(cat) => categoryOf(card).contains(cat)
  case Predicate.Not(p)          => !cardHolds(card, p)

// Only Leaders and Characters have power (2-6-2)
def printedPower(card: Card): Option[Int] = card match
  case l: Leader     => Some(l.power)
  case ch: Character => Some(ch.power)
  case _: Event | _: Stage => None

def costOf(card: Card): Option[Int] = card match
  case ch: Character => Some(ch.cost)
  case e: Event      => Some(e.cost)
  case s: Stage      => Some(s.cost)
  case _: Leader     => None

def categoryOf(card: Card): Option[Category] = card match
  case _: Character => Some(Category.Character)
  case _: Event     => Some(Category.Event)
  case _: Stage     => Some(Category.Stage)
  case _: Leader    => None

// Every card in play that matches, in a fixed order: the controller's side first, then the
// opponent's; on each side the Leader, then characters in board order
// What "Leader" / "Character" in card text can match (2-2-3-1, 2-2-4-1). A match, not an if/else, so a
// new kind of card in play can't silently count as a Character: a Stage is neither, and no filter
// picks it (it was once wrongly offered as a "Leader or Character" target this way).
def kindOf(ref: CardRef): Option[Kind] = ref match
  case CardRef.Leader   => Some(Kind.Leader)
  case CardRef.Char(_)  => Some(Kind.Character)
  case CardRef.Stage(_) => None

def matching(state: GameState, controller: PlayerId, filter: CardFilter): List[Chosen] =
  matchingWith(state, controller, filter, (owner, ref) => powerOf(state, owner, ref))

def matchingWith(state: GameState, controller: PlayerId, filter: CardFilter, power: PowerLookup): List[Chosen] =
  for
    owner <- sidesFor(controller, filter.side)
    ref   <- cardsInPlay(state, owner)
    kind  <- kindOf(ref).toList
    if filter.kinds.contains(kind)
    c = Chosen(owner, ref)
    card <- cardAt(state, c).toList
    if filter.where.forall(predicateHolds(state, c, card, _, power))
  yield c

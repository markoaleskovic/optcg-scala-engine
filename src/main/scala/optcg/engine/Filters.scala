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

def cardAt(state: GameState, c: Chosen): Option[Card] =
  val p = state.players(c.owner)
  c.ref match
    case CardRef.Leader   => Some(p.leader)
    case CardRef.Char(id) => p.board.find(_.instanceId == id).map(_.card)
    case CardRef.Stage(id) => p.stage.filter(_.instanceId == id).map(_.card)

def isRested(state: GameState, c: Chosen): Boolean =
  val p = state.players(c.owner)
  c.ref match
    case CardRef.Leader   => p.leaderRested
    case CardRef.Char(id) => p.board.exists(ch => ch.instanceId == id && ch.rested)
    case CardRef.Stage(id) => p.stage.exists(s => s.instanceId == id && s.rested)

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
  case Predicate.PowerAtMost(n)  => card match
    case ch: Character => ch.power <= n
    case l: Leader     => l.power <= n
    case _             => false                                  // Events and Stages have no power (2-6-2)
  case Predicate.Rested | Predicate.Active => false
  case Predicate.HasType(t)      => hasType(card, t)
  case Predicate.TypeContains(s) => typeContains(card, s)
  case Predicate.Named(n)        => hasName(card, n)
  case Predicate.NameContains(s) => nameContains(card, s)
  case Predicate.HasColor(col)   => card.colors.contains(col)
  case Predicate.HasAttribute(a) => hasAttribute(card, a)
  case Predicate.OfCategory(cat) => categoryOf(card).contains(cat)
  case Predicate.Not(p)          => !cardHolds(card, p)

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

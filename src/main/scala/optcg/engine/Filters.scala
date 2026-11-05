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

def isRested(state: GameState, c: Chosen): Boolean =
  val p = state.players(c.owner)
  c.ref match
    case CardRef.Leader   => p.leaderRested
    case CardRef.Char(id) => p.board.exists(ch => ch.instanceId == id && ch.rested)

def predicateHolds(state: GameState, c: Chosen, card: Card, pred: Predicate, power: PowerLookup): Boolean =
  pred match
    case Predicate.CostAtMost(n) => card match
      case ch: Character => ch.cost <= n
      case _             => false // a Leader has no cost
    case Predicate.PowerAtMost(n)  => power(c.owner, c.ref).exists(_ <= n)
    case Predicate.Rested          => isRested(state, c)
    case Predicate.Active          => !isRested(state, c)
    case Predicate.HasType(t)      => hasType(card, t)
    case Predicate.TypeContains(s) => typeContains(card, s)
    case Predicate.Named(n)        => hasName(card, n)
    case Predicate.NameContains(s) => nameContains(card, s)
    case Predicate.HasColor(col)   => card.colors.contains(col)
    case Predicate.HasAttribute(a) => hasAttribute(card, a)

// Every card in play that matches, in a fixed order: the controller's side first, then the
// opponent's; on each side the Leader, then characters in board order
def matching(state: GameState, controller: PlayerId, filter: CardFilter): List[Chosen] =
  matchingWith(state, controller, filter, (owner, ref) => powerOf(state, owner, ref))

def matchingWith(state: GameState, controller: PlayerId, filter: CardFilter, power: PowerLookup): List[Chosen] =
  for
    owner <- sidesFor(controller, filter.side)
    ref   <- cardsInPlay(state, owner)
    kind = if ref == CardRef.Leader then Kind.Leader else Kind.Character
    if filter.kinds.contains(kind)
    c = Chosen(owner, ref)
    card <- cardAt(state, c).toList
    if filter.where.forall(predicateHolds(state, c, card, _, power))
  yield c

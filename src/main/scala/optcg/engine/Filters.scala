package optcg.engine

import optcg.model.*

// Which cards in play match a CardFilter, seen from the effect's `controller`.

private[optcg] def sidesFor(controller: PlayerId, side: Side): List[PlayerId] = side match
  case Side.Yours     => List(controller)
  case Side.Opponents => List(opponent(controller))
  case Side.Either    => List(controller, opponent(controller)) // the controller's cards first

// A predicate on a card in play: its values as `look` reads them (Values.scala)
private[optcg] def predicateHolds(look: Lookup, c: Chosen, card: Card, pred: Predicate): Boolean =
  look.facts(c).exists(holds(card, _, pred))

// Only Leaders and Characters have power (2-6-2)
private[optcg] def printedPower(card: Card): Option[Int] = card match
  case l: Leader     => Some(l.power)
  case ch: Character => Some(ch.power)
  case _: Event | _: Stage => None

private[optcg] def costOf(card: Card): Option[Int] = card match
  case ch: Character => Some(ch.cost)
  case e: Event      => Some(e.cost)
  case s: Stage      => Some(s.cost)
  case _: Leader     => None

private[optcg] def categoryOf(card: Card): Option[Category] = card match
  case _: Character => Some(Category.Character)
  case _: Event     => Some(Category.Event)
  case _: Stage     => Some(Category.Stage)
  case _: Leader    => None

// Every card in play that matches, in a fixed order: the controller's side first, then the
// opponent's; on each side the Leader, then characters in board order
// What "Leader" / "Character" in card text can match (2-2-3-1, 2-2-4-1). A match, not an if/else, so a
// new kind of card in play can't silently count as a Character: a Stage is neither, and no filter
// picks it (it was once wrongly offered as a "Leader or Character" target this way).
private[optcg] def kindOf(ref: CardRef): Option[Kind] = ref match
  case CardRef.Leader   => Some(Kind.Leader)
  case CardRef.Char(_)  => Some(Kind.Character)
  case CardRef.Stage(_) => Some(Kind.Stage)

private[optcg] def matching(state: GameState, controller: PlayerId, filter: CardFilter): List[Chosen] =
  matchingWith(state, controller, filter, current(state))

private[optcg] def matchingWith(state: GameState, controller: PlayerId, filter: CardFilter, look: Lookup): List[Chosen] =
  for
    owner <- sidesFor(controller, filter.side)
    ref   <- cardsInPlay(state, owner)
    kind  <- kindOf(ref).toList
    if filter.kinds.contains(kind)
    c = Chosen(owner, ref)
    card <- cardAt(state, c).toList
    if filter.where.forall(predicateHolds(look, c, card, _))
  yield c

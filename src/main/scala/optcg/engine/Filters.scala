package optcg.engine

import optcg.model.*

// Which cards in play match a CardFilter, seen from the effect's `controller`.

private[optcg] def sidesFor(controller: PlayerId, side: Side): List[PlayerId] = side match
  case Side.Yours     => List(controller)
  case Side.Opponents => List(opponent(controller))
  case Side.Either    => List(controller, opponent(controller)) // the controller's cards first

// Do all these predicates hold for a card in play? Its values are as `look` reads them (Values.scala).
private[optcg] def allHold(look: Lookup, c: Chosen, card: Card, where: List[Predicate], isSource: Boolean): Boolean =
  where.isEmpty || look.facts(c, isSource).exists(facts => where.forall(holds(card, facts, _)))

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

// What "Leader" / "Character" in card text can match (2-2-3-1, 2-2-4-1). A match, not an if/else, so a
// new kind of card in play can't silently count as a Character: a Stage is neither, and no filter
// picks it (it was once wrongly offered as a "Leader or Character" target this way).
private[optcg] def kindOf(ref: CardRef): Option[Kind] = ref match
  case CardRef.Leader   => Some(Kind.Leader)
  case CardRef.Char(_)  => Some(Kind.Character)
  case CardRef.Stage(_) => Some(Kind.Stage)

// Is `c` the card an effect of `controller`'s comes from? An instance id is only ever one card, so it
// says enough, also while the other player carries the effect out (Effect.By); both Leaders share theirs.
private[optcg] def isSourceCard(c: Chosen, controller: PlayerId, source: CardRef): Boolean =
  c.ref == source && (c.ref != CardRef.Leader || c.owner == controller)

// Every card in play that matches, in a fixed order: the controller's side first, then the
// opponent's; on each side the Leader, then characters in board order. `source` is the card the
// effect comes from (Predicate.Other).
private[optcg] def matching(state: GameState, controller: PlayerId, source: CardRef, filter: CardFilter): List[Chosen] =
  matchingWith(state, controller, source, filter, current(state))

private[optcg] def matchingWith(state: GameState, controller: PlayerId, source: CardRef, filter: CardFilter,
                                look: Lookup): List[Chosen] =
  for
    owner <- sidesFor(controller, filter.side)
    ref   <- cardsInPlay(state, owner)
    kind  <- kindOf(ref).toList
    if filter.kinds.contains(kind)
    c = Chosen(owner, ref)
    card <- cardAt(state, c).toList
    if allHold(look, c, card, filter.where, isSourceCard(c, controller, source))
  yield c

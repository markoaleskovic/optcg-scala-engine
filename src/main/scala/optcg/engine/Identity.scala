package optcg.engine

import optcg.model.*

// How card text refers to a card (Comprehensive Rules, chapter 2). Matching is exact and
// case-sensitive, like the printed text. These are the building blocks for 4d's effect filters
// ("K.O. up to 1 of your opponent's {Navy} Characters", "if your Leader is [X]").

// [Name] refers to cards with exactly that name (2-1-2)
def hasName(c: Card, name: String): Boolean = c.name == name

// "part" of a name refers to cards whose name contains it (2-1-2-1)
def nameContains(c: Card, part: String): Boolean = c.name.contains(part)

// {Type} refers to cards with that type; with several types, having any one counts (2-4-2, 2-4-3)
def hasType(c: Card, t: CardType): Boolean = c.types.contains(t)

// "part" of a type refers to cards with a type whose printed label contains it (2-4-3-1)
def typeContains(c: Card, part: String): Boolean = c.types.exists(_.label.contains(part))

// Attributes only exist on Leaders and Characters (2-5-5)
def attributesOf(c: Card): Set[Attribute] = c match
  case l: Leader    => l.attributes
  case ch: Character => ch.attributes
  case _: Event | _: Stage => Set.empty

// <Attribute> refers to cards with it; a card with several has all of them (2-5-4, 2-5-6)
def hasAttribute(c: Card, a: Attribute): Boolean = attributesOf(c).contains(a)

// For checking card data: does a partial type in some card text match any known type at all?
// A "contains" string that matches nothing is almost certainly a typo.
def matchesAnyType(part: String): Boolean = CardType.values.exists(_.label.contains(part))

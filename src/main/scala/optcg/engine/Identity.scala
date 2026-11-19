package optcg.engine

import optcg.model.*

// How card text refers to a card (Comprehensive Rules, chapter 2). Matching is exact and
// case-sensitive, like the printed text. These are the building blocks for 4d's effect filters
// ("K.O. up to 1 of your opponent's {Navy} Characters", "if your Leader is [X]").

// A card's names, types and attributes: the printed ones, then those its own text gives it (2-1-3,
// 2-4-4, 2-5-7). Every check below goes through these, so text-given identity counts everywhere: in
// filters, conditions and deck construction.
private[optcg] def namesOf(c: Card): List[String] = c.name :: c.identityText.collect { case IdentityText.AlsoNamed(n) => n }
private[optcg] def typesOf(c: Card): List[CardType] = (c.types ++ c.identityText.collect { case IdentityText.AlsoType(t) => t }).distinct
private[optcg] def attributesOf(c: Card): Set[Attribute] = c match
  case _: Leader | _: Character => c.attributes ++ c.identityText.collect { case IdentityText.AlsoAttribute(a) => a }
  case _: Event | _: Stage      => Set.empty // only Leaders and Characters have attributes (2-5-5)

// [Name] refers to cards with exactly that name (2-1-2)
private[optcg] def hasName(c: Card, name: String): Boolean = namesOf(c).contains(name)

// A card without card text (2-8-5): no abilities, permanent effects, keywords, [Trigger],
// deck-construction or identity text. "No base effect" in text means such a card.
private[optcg] def hasNoText(c: Card): Boolean =
  c.abilities.isEmpty && c.permanents.isEmpty && c.keywords.isEmpty && c.trigger.isEmpty && c.deckRules.isEmpty &&
    c.identityText.isEmpty

// "part" of a name refers to cards whose name contains it (2-1-2-1)
private[optcg] def nameContains(c: Card, part: String): Boolean = namesOf(c).exists(_.contains(part))

// {Type} refers to cards with that type; with several types, having any one counts (2-4-2, 2-4-3)
private[optcg] def hasType(c: Card, t: CardType): Boolean = typesOf(c).contains(t)

// "part" of a type refers to cards with a type whose printed label contains it (2-4-3-1)
private[optcg] def typeContains(c: Card, part: String): Boolean = typesOf(c).exists(_.label.contains(part))

// <Attribute> refers to cards with it; a card with several has all of them (2-5-4, 2-5-6)
private[optcg] def hasAttribute(c: Card, a: Attribute): Boolean = attributesOf(c).contains(a)

// For checking card data: does a partial type in some card text match any known type at all?
// A "contains" string that matches nothing is almost certainly a typo.
private[optcg] def matchesAnyType(part: String): Boolean = CardType.values.exists(_.label.contains(part))

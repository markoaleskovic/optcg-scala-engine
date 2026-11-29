package optcg.engine

import optcg.model.*
import CardType.*
import Attribute.*

// Card names (2-1), types (2-4) and attributes (2-5), and how card text refers to them
class IdentityTest extends EngineSuite:

  val luffy  = Character("L1", "Monkey.D.Luffy", Set(Color.Red), cost = 5, power = 6000,
                         types = List(ImpelDown, StrawHatCrew), attributes = Set(Strike))
  val zoro   = Character("Z1", "Roronoa Zoro", Set(Color.Red), cost = 3, power = 5000,
                         types = List(StrawHatCrew, Supernovas), attributes = Set(Slash, Strike))
  val event  = Event("E1", "Gum-Gum Event", Set(Color.Red), cost = 1, types = List(StrawHatCrew))
  val stage  = Stage("S1", "A Ship", Set(Color.Red), cost = 1)

  // --- The enums ---

  test("there are exactly six attributes, \"?\" included (2-5-2)"):
    assertEquals(Attribute.values.map(_.label).toList, List("Slash", "Strike", "Ranged", "Special", "Wisdom", "?"))

  test("every type label is unique and round-trips through fromLabel"):
    val labels = CardType.values.map(_.label).toList
    assertEquals(labels.distinct, labels)
    for t <- CardType.values do assertEquals(CardType.fromLabel(t.label), Some(t))

  test("an unknown or misspelled label is rejected, not invented"):
    assertEquals(CardType.fromLabel("Straw Hat Pirates"), None)
    assertEquals(CardType.fromLabel("straw hat crew"), None)

  // --- Names (2-1) ---

  test("[Name] is an exact, case-sensitive match (2-1-2)"):
    assert(hasName(luffy, "Monkey.D.Luffy"))
    assert(!hasName(luffy, "Luffy"))
    assert(!hasName(luffy, "monkey.d.luffy"))

  test("\"part\" of a name matches names containing it (2-1-2-1)"):
    assert(nameContains(luffy, "Luffy"))
    assert(nameContains(zoro, "Zoro"))
    assert(!nameContains(zoro, "Luffy"))
    assert(!nameContains(luffy, "luffy")) // case-sensitive, like the printed text

  // --- Types (2-4) ---

  test("{Type} matches any one of a card's types (2-4-2, 2-4-3)"):
    assert(hasType(luffy, ImpelDown))
    assert(hasType(luffy, StrawHatCrew))
    assert(!hasType(luffy, Supernovas))

  test("\"part\" of a type matches types whose label contains it (2-4-3-1)"):
    val pirates = Character("P1", "Pirate", Set(Color.Red), cost = 1, power = 1000, types = List(WhitebeardPirates))
    assert(typeContains(pirates, "Pirates"))
    assert(typeContains(luffy, "Straw Hat"))
    assert(!typeContains(luffy, "Pirates"))

  test("Events and Stages have types too; a card can have none"):
    assert(hasType(event, StrawHatCrew))
    assertEquals(stage.types, Nil)
    assert(!typeContains(stage, "Crew"))

  test("matchesAnyType tells a real partial type from a likely typo"):
    assert(matchesAnyType("Pirates"))
    assert(matchesAnyType("Straw Hat"))
    assert(!matchesAnyType("Strawhat"))

  // --- Attributes (2-5) ---

  test("a card with several attributes has all of them (2-5-4)"):
    assert(hasAttribute(zoro, Slash))
    assert(hasAttribute(zoro, Strike))
    assert(!hasAttribute(zoro, Ranged))

  test("only Leaders and Characters have attributes (2-5-5)"):
    val leaderWith = leader.copy(attributes = Set(Wisdom))
    assert(hasAttribute(leaderWith, Wisdom))
    assertEquals(event.attributes, Set.empty)
    assertEquals(stage.attributes, Set.empty)

  test("cards made without identity get empty defaults"):
    assertEquals((vanilla.types, vanilla.attributes), (Nil, Set.empty))

  // --- Identity from a card's own text (2-1-3, 2-4-4, 2-5-7) ---

  val alias = Character("AL", "Straw Hat", Set(Color.Red), cost = 2, power = 3000, attributes = Set(Strike),
                        identityText = List(IdentityText.AlsoNamed("Monkey.D.Luffy"), IdentityText.AlsoType(Navy),
                                            IdentityText.AlsoAttribute(Wisdom)))

  test("a name from the card's text counts like the printed one (2-1-3)"):
    assert(hasName(alias, "Monkey.D.Luffy") && hasName(alias, "Straw Hat"))
    assert(nameContains(alias, "Luffy"))
    assert(cardHolds(alias, Predicate.Named("Monkey.D.Luffy")))

  test("a type and an attribute from the card's text count too (2-4-4, 2-5-7)"):
    assert(hasType(alias, Navy) && typeContains(alias, "Nav"))
    assertEquals(attributesOf(alias), Set(Strike, Wisdom))
    // an Event or Stage never has an attribute (2-5-5), whatever its text says
    assertEquals(attributesOf(event.copy(identityText = List(IdentityText.AlsoAttribute(Slash)))), Set.empty)

  test("it counts in deck construction: a Leader that excludes [Monkey.D.Luffy] excludes the alias (2-1-3)"):
    val strict = leader.copy(deckRules = List(DeckRule.CantInclude(List(Predicate.Named("Monkey.D.Luffy")))))
    assert(excludedBy(strict, alias))
    assert(!excludedBy(strict, zoro))

  test("it counts in a Leader condition"):
    val navyLeader = leader.copy(identityText = List(IdentityText.AlsoType(Navy)))
    val s = midGame().copy(players = midGame().players.updated(PlayerId.P1, player().withLeader(navyLeader)))
    assert(conditionMet(s, PlayerId.P1, CardRef.Leader, None, Condition.LeaderMatches(List(Predicate.HasType(Navy))), current(s)))

  test("identity text is card text: the card has a base effect, and the text reads as printed"):
    assert(!hasNoText(alias))
    assertEquals(optcg.driver.cardText(alias).head, "Also treat this card's name as [Monkey.D.Luffy] according to the rules.")
    assertEquals(optcg.driver.showIdentity(alias), optcg.driver.showIdentity(alias.copy(identityText = Nil))) // the type line is printed

package optcg.model

// Card identity that effects can refer to, besides color and cost (Comprehensive Rules, chapter 2).
// Card names stay plain Strings (2-1): there are thousands, and many cards share one. Effects should
// refer to a card definition's `name` rather than retype it.

// Attributes (2-5): exactly six (2-5-2), written as <Slash> in card text (2-5-6).
// Only Leaders and Characters have them (2-5-5); a card can have several (2-5-3, 2-5-4).
enum Attribute(val label: String):
  case Slash   extends Attribute("Slash")
  case Strike  extends Attribute("Strike")
  case Ranged  extends Attribute("Ranged")
  case Special extends Attribute("Special")
  case Wisdom  extends Attribute("Wisdom")
  case Unknown extends Attribute("?")

// Types (2-4), written as {Straw Hat Crew} in card text (2-4-3). A card can have several (2-4-2).
// A closed list, so a typo in a card definition is a compile error. Each case carries the exact
// printed label, which is what partial matches ("Pirates", 2-4-3-1) and card data files use.
// Starter list: add cases as cards that need them are added, copying the label exactly from the
// official card list (https://en.onepiece-cardgame.com/cardlist/).
enum CardType(val label: String):
  case StrawHatCrew         extends CardType("Straw Hat Crew")
  case Supernovas           extends CardType("Supernovas")
  case Navy                 extends CardType("Navy")
  case ImpelDown            extends CardType("Impel Down")
  case WhitebeardPirates    extends CardType("Whitebeard Pirates")
  case AnimalKingdomPirates extends CardType("Animal Kingdom Pirates")

object CardType:
  private val byLabel: Map[String, CardType] = values.map(t => t.label -> t).toMap

  // The one way to turn printed text (e.g. from a card data file) into a type.
  // None for an unknown label: a loader should fail loudly, not invent a type.
  def fromLabel(label: String): Option[CardType] = byLabel.get(label)

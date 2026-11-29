package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import Predicate.*

// Which cards in play a CardFilter matches, seen from the effect's controller
class FilterTest extends EngineSuite:

  val navy = Character("NV", "Navy Officer", Set(Color.Blue), cost = 3, power = 4000,
                       types = List(CardType.Navy), attributes = Set(Attribute.Slash))
  val pirate = Character("PI", "Pirate Captain", Set(Color.Red), cost = 5, power = 6000,
                         types = List(CardType.WhitebeardPirates), attributes = Set(Attribute.Strike))

  // P1: leader, p1n (Navy, rested), p1p (Pirate); P2: leader, p2n (Navy)
  val s = midGame(p1 = player(board = List(inPlay("p1n", card = navy, rested = true), inPlay("p1p", card = pirate))),
                  p2 = player(board = List(inPlay("p2n", card = navy))))

  def refs(controller: PlayerId, f: CardFilter): List[(PlayerId, String)] =
    matching(s, controller, CardRef.Leader, f).map(c => (c.owner, c.ref match
      case CardRef.Leader   => "leader"
      case CardRef.Char(id) => id.text
      case CardRef.Stage(id) => s"stage $id"))

  def chars(side: Side, where: Predicate*) = CardFilter(side, Set(Kind.Character), where.toList)

  test("sides are relative to the controller, and Either lists the controller's cards first"):
    assertEquals(refs(P1, chars(Side.Yours)), List(P1 -> "p1n", P1 -> "p1p"))
    assertEquals(refs(P1, chars(Side.Opponents)), List(P2 -> "p2n"))
    assertEquals(refs(P2, chars(Side.Opponents)), List(P1 -> "p1n", P1 -> "p1p"))
    assertEquals(refs(P2, chars(Side.Either)), List(P2 -> "p2n", P1 -> "p1n", P1 -> "p1p"))

  test("kinds: Leader, Character, or both (leader first)"):
    assertEquals(refs(P1, CardFilter(Side.Yours, Set(Kind.Leader))), List(P1 -> "leader"))
    assertEquals(refs(P1, CardFilter(Side.Yours, Set(Kind.Leader, Kind.Character))),
                 List(P1 -> "leader", P1 -> "p1n", P1 -> "p1p"))

  test("cost: printed cost, and a Leader has none"):
    assertEquals(refs(P1, chars(Side.Yours, CostAtMost(3))), List(P1 -> "p1n"))
    assertEquals(refs(P1, CardFilter(Side.Yours, Set(Kind.Leader), List(CostAtMost(99)))), Nil)

  test("power: current power, with modifiers"):
    assertEquals(refs(P1, chars(Side.Yours, PowerAtMost(4000))), List(P1 -> "p1n"))
    val weakened = s.copy(modifiers = List(Modifier(P1, CardRef.Char("p1p"), Change.Power(-3000), Expiry.EndOfTurn(3))))
    assertEquals(matching(weakened, P1, CardRef.Leader, chars(Side.Yours, PowerAtMost(4000))).size, 2)

  test("rested / active"):
    assertEquals(refs(P1, chars(Side.Yours, Rested)), List(P1 -> "p1n"))
    assertEquals(refs(P1, chars(Side.Yours, Active)), List(P1 -> "p1p"))

  test("types, names, colors and attributes"):
    assertEquals(refs(P1, chars(Side.Either, HasType(CardType.Navy))), List(P1 -> "p1n", P2 -> "p2n"))
    assertEquals(refs(P1, chars(Side.Either, TypeContains("Pirates"))), List(P1 -> "p1p"))
    assertEquals(refs(P1, chars(Side.Either, Named("Pirate Captain"))), List(P1 -> "p1p"))
    assertEquals(refs(P1, chars(Side.Either, NameContains("Officer"))), List(P1 -> "p1n", P2 -> "p2n"))
    assertEquals(refs(P1, chars(Side.Either, HasColor(Color.Red))), List(P1 -> "p1p"))
    assertEquals(refs(P1, chars(Side.Either, HasAttribute(Attribute.Slash))), List(P1 -> "p1n", P2 -> "p2n"))

  test("all predicates must hold"):
    assertEquals(refs(P1, chars(Side.Either, HasType(CardType.Navy), Active)), List(P2 -> "p2n"))

  // --- "multicolor", "no base effect" and card numbers in card text (2-3-6, 2-8-5, 2-14-3) ---

  test("multicolor: more than one color"):
    val twoColors = navy.copy(id = "NV2", colors = Set(Color.Blue, Color.Green))
    assert(cardHolds(twoColors, Multicolor))
    assert(!cardHolds(navy, Multicolor))

  test("no base effect: a card with no card text at all, not even a keyword or [Trigger]"):
    assert(cardHolds(vanilla, NoBaseEffect))
    assert(!cardHolds(vanilla.copy(keywords = Set(Keyword.Blocker)), NoBaseEffect))
    assert(!cardHolds(vanilla.copy(trigger = Some(Effect.Draw(1))), NoBaseEffect))
    assert(!cardHolds(vanilla.copy(abilities = List(Ability(Timing.OnPlay, Effect.Draw(1)))), NoBaseEffect))

  test("a card number names exactly that card (copies and alternate arts share it)"):
    assert(cardHolds(navy, CardNumber("NV")))
    assert(!cardHolds(pirate, CardNumber("NV")))
    assertEquals(refs(P1, chars(Side.Either, Not(CardNumber("NV")))), List(P1 -> "p1p"))

  test("their text"):
    assertEquals(optcg.driver.showFilter(chars(Side.Yours, Multicolor, NoBaseEffect)), "your multicolor Characters with no base effect")
    assertEquals(optcg.driver.showDeckCards(List(Not(CardNumber("OP01-016"))), plural = false), "card other than OP01-016")

package optcg.engine

import optcg.model.*
import PlayerId.P1
import GameEvent.DonAdded

// "Add (up to) n DON!! cards from your DON!! deck and rest them / set them as active"
class AddDonTest extends EngineSuite:

  def adder(effect: Effect): Character =
    Character("ADD", "Adder", Set(Color.Red), cost = 1, power = 1000, abilities = List(Ability(Timing.OnPlay, effect)))
  val play = Action.PlayCharacter("ADD")
  def game(effect: Effect, don: Int = 5): GameState =
    midGame(p1 = player(hand = List(adder(effect)), don = don, activeDon = don))
  def events(s: GameState, a: Action): List[GameEvent] = stepWithEvents(s, a).fold(e => fail(e.toString), _.events)

  test("rested: one more DON!!, not usable this turn"):
    val s0 = game(Effect.AddDon(1, rested = true, upTo = false))
    assert(events(s0, play).contains(DonAdded(P1, 1, rested = true)))
    val s = run(s0, play)
    assertEquals((p1(s).don, p1(s).activeDon, s.pending), (6, 4, None)) // 1 paid for the card
    assertEquals(restedInCost(p1(s)), 2)

  test("set as active: usable at once"):
    val s = run(game(Effect.AddDon(1, rested = false, upTo = false)), play)
    assertEquals((p1(s).don, p1(s).activeDon), (6, 5))

  test("rested DON!! become active at the next refresh"):
    val s = run(game(Effect.AddDon(1, rested = true, upTo = false)), play, Action.EndTurn, Action.EndTurn)
    assertEquals(p1(s).activeDon, p1(s).don)

  test("\"up to 1\" asks; No adds nothing, Yes adds one (8-4-4-1)"):
    val s0 = run(game(Effect.AddDon(1, rested = true)), play)
    assertEquals(s0.pending.map(_.decider), Some(P1))
    assertEquals(p1(run(s0, Action.No)).don, 5)
    assertEquals(p1(run(s0, Action.Yes)).don, 6)

  test("\"up to 2\" asks once per DON!!, and No stops"):
    val s0 = run(game(Effect.AddDon(2, rested = true)), play, Action.Yes)
    assert(s0.pending.isDefined)
    val one = run(s0, Action.No)
    assertEquals((p1(one).don, one.pending), (6, None))
    assertEquals(p1(run(s0, Action.Yes)).don, 7)

  test("only as many as the DON!! deck holds; an empty DON!! deck asks nothing (6-4-3 by analogy)"):
    assertEquals(p1(run(game(Effect.AddDon(2, rested = false, upTo = false), don = 9), play)).don, 10)
    val s = run(game(Effect.AddDon(1, rested = true), don = 10), play)
    assertEquals((s.pending, p1(s).don), (None, 10))
    // with 1 left, "up to 2" asks once
    val last = run(game(Effect.AddDon(2, rested = true), don = 9), play, Action.Yes)
    assertEquals((last.pending, p1(last).don), (None, 10))

  test("the DON!! Phase uses the same DON!! deck"):
    val s = run(midGame(p2 = player(don = 9, activeDon = 9)), Action.EndTurn)
    assertEquals(s.players(PlayerId.P2).don, 10)

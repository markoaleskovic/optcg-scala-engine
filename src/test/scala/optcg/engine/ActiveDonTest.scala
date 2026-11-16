package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import GameEvent.*

// Effects on active and rested cards and DON!!: setting active, "won't become active" in the Refresh
// Phase (6-2-4, 1-3-3), giving DON!! by an effect (6-5-5), setting DON!! active, resting the opponent's
// DON!!; "up to" asks once per card or DON!! (4-8-1)
class ActiveDonTest extends EngineSuite:

  def onPlay(effect: Effect): Character =
    Character("EFF", "Effect", Set(Color.Red), cost = 1, power = 2000, abilities = List(Ability(Timing.OnPlay, effect)))
  // P1 plays a card (paying 1 of their 10 active DON!!) whose [On Play] is `effect`
  def played(effect: Effect, p1: Player = player(), p2: Player = player()): GameState =
    run(midGame(p1 = p1.copy(hand = onPlay(effect) :: p1.hand), p2 = p2), Action.PlayCharacter("EFF"))
  val yourCards = CardFilter(Side.Yours, Set(Kind.Leader, Kind.Character))

  // --- Setting active ---

  test("set one of your Characters as active; an active one stays as it is (1-3-2-1)"):
    val s = played(Effect.SetActive(Target.Choose(CardFilter(Side.Yours, Set(Kind.Character)), 1, upTo = false)),
                   p1 = player(board = List(inPlay("p1r", rested = true))))
    // the new card and p1r are the candidates; choose p1r
    val o = stepWithEvents(s, Action.Select(P1, CardRef.Char("p1r"))).fold(e => fail(e.toString), identity)
    assertEquals((o.events, p1(o.state).board.find(_.instanceId.text == "p1r").map(_.rested)), (List(CardSetActive(P1, CardRef.Char("p1r"))), Some(false)))
    val active = midGame(p1 = player(hand = List(onPlay(Effect.SetActive(Target.YourLeader)))))
    assertEquals(events(active, Action.PlayCharacter("EFF")).collect { case e: CardSetActive => e }, Nil) // already active

  test("\"won't become active in your next Refresh Phase\": it stays rested once, then refreshes again (6-2-4, 1-3-3)"):
    // P1 plays it in turn 3; both it and p1a are rested by the end of the turn
    val s0 = played(Effect.Forbid(Target.This, Restriction.BecomeActive, Duration.ThroughYourNextTurn),
                    p1 = player(board = List(inPlay("p1a", rested = true))))
    val eff = p1(s0).board.find(_.card.id == "EFF").get
    val restIt = s0.copy(players = s0.players.updated(P1, updateInPlay(p1(s0), CardRef.Char(eff.instanceId))(_.copy(rested = true))))
    val turn5 = run(restIt, Action.EndTurn, Action.EndTurn)
    assert(p1(turn5).board.find(_.instanceId == eff.instanceId).exists(_.rested))   // stayed rested in turn 5's Refresh
    assert(p1(turn5).board.find(_.instanceId.text == "p1a").exists(!_.rested))           // the others refreshed
    val turn7 = run(turn5, Action.EndTurn, Action.EndTurn)
    assert(p1(turn7).board.find(_.instanceId == eff.instanceId).exists(!_.rested))  // over at the end of turn 5

  // --- Giving DON!! by an effect ---

  test("give up to 2 rested DON!! to your Leader: one at a time, from the rested ones in the cost area"):
    val s0 = played(Effect.GiveDon(Target.YourLeader, 2, upTo = true), p1 = player(activeDon = 7)) // 3 rested, then 1 paid: 4
    assertEquals(choices(s0), List(Action.Yes, Action.No))
    val one = run(s0, Action.Yes)
    assertEquals((one.players(P1).leader.attachedDon, choices(one)), (1, List(Action.Yes, Action.No)))
    val es = events(one, Action.Yes)
    assertEquals(es, List(DonGiven(P1, CardRef.Leader, 1)))
    val two = run(one, Action.Yes)
    assertEquals((two.players(P1).leader.attachedDon, p1(two).don, p1(two).activeDon), (2, 10, 6))
    assertEquals(powerOf(two, P1, CardRef.Leader), Some(7000)) // +1000 each during your turn (6-5-5-2)
    assertEquals(run(s0, Action.No).players(P1).leader.attachedDon, 0)

  test("give 3 with only 2 rested: as many as there are (1-3-2)"):
    val s = played(Effect.GiveDon(Target.YourLeader, 3), p1 = player(activeDon = 9)) // 1 rested + 1 paid = 2
    assertEquals((s.players(P1).leader.attachedDon, p1(s).don), (2, 10))

  test("giving DON!! with none rested asks nothing; a Stage is never given DON!!"):
    val free = onPlay(Effect.GiveDon(Target.YourLeader, 1, upTo = true)).copy(cost = 0) // nothing paid: no DON!! rested
    assertEquals(run(midGame(p1 = player(hand = List(free))), Action.PlayCharacter("EFF")).pending, None)
    val ship = Stage("SH", "Ship", Set(Color.Red), cost = 1)
    val s = played(Effect.GiveDon(Target.Choose(CardFilter(Side.Yours, Set(Kind.Stage)), 1, upTo = false), 1),
                   p1 = player(activeDon = 5, stage = Some(InPlay("p1s", ship))))
    assertEquals(p1(s).stage.map(_.attachedDon), Some(0))

  // --- DON!! in the cost area ---

  test("set up to 1 of your DON!! as active"):
    val s0 = played(Effect.SetDonActive(1, upTo = true), p1 = player(activeDon = 5)) // 5 rested after paying
    assertEquals(events(s0, Action.Yes), List(DonSetActive(P1, 1)))
    assertEquals((p1(run(s0, Action.Yes)).activeDon, p1(run(s0, Action.No)).activeDon), (5, 4))
    assertEquals(played(Effect.SetDonActive(2)).pending, None) // nothing rested but the 1 paid: it's set active
    assertEquals(p1(played(Effect.SetDonActive(2))).activeDon, 10)

  test("rest up to 1 of your opponent's DON!!; with none active, nothing is asked"):
    val s0 = played(Effect.RestDon(Side.Opponents, 1, upTo = true), p2 = player(activeDon = 3))
    assertEquals(events(s0, Action.Yes), List(DonRested(P2, 1)))
    assertEquals(p2(run(s0, Action.Yes)).activeDon, 2)
    assertEquals(played(Effect.RestDon(Side.Opponents, 1, upTo = true), p2 = player(activeDon = 0)).pending, None)
    val both = played(Effect.RestDon(Side.Either, 2), p2 = player(activeDon = 1))
    assertEquals((p1(both).activeDon, p2(both).activeDon), (7, 0))

  // --- Card text ---

  test("card text"):
    def text(e: Effect) = optcg.driver.showEffect(e, "This Character")
    assertEquals(text(Effect.GiveDon(Target.Choose(yourCards, 1, upTo = true), 2, upTo = true)),
                 "Give up to 2 rested DON!! cards to up to 1 of your Leader or Character cards.")
    assertEquals(text(Effect.SetDonActive(1, upTo = true)), "Set up to 1 of your DON!! card as active.")
    assertEquals(text(Effect.RestDon(Side.Opponents, 1, upTo = true)), "Rest up to 1 of your opponent's DON!! card.")
    assertEquals(text(Effect.Forbid(Target.This, Restriction.BecomeActive, Duration.ThroughYourNextTurn)),
                 "This Character won't become active in the Refresh Phase until the end of your next turn.")

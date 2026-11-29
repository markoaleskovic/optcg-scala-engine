package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}

// "Stage" in card text means a Stage in the Stage area (2-2-6-1): filters and targets can pick one.
// It has no power (2-6-2) and is never K.O.'d (10-2-1).
class StageTargetTest extends EngineSuite:

  val ship = Stage("SH", "Ship", Set(Color.Red), cost = 1)
  def stageFilter(side: Side) = CardFilter(side, Set(Kind.Stage))

  // P1 plays a card whose [On Play] is `effect`; P2 has the Ship in play as "p2s" and one Character
  def played(effect: Effect): GameState =
    val card = Character("EFF", "Effect", Set(Color.Red), cost = 1, power = 2000, abilities = List(Ability(Timing.OnPlay, effect)))
    run(midGame(p1 = player(hand = List(card)), p2 = player(board = List(inPlay("p2a")), stage = Some(InPlay("p2s", ship)))),
        Action.PlayCharacter("EFF"))

  test("a Stage filter matches the Stage in play, and only it"):
    val s = played(Effect.Draw(0))
    assertEquals(matching(s, P1, CardRef.Leader, stageFilter(Side.Opponents)), List(Chosen(P2, CardRef.Stage("p2s"))))
    assertEquals(matching(s, P1, CardRef.Leader, stageFilter(Side.Yours)), Nil)

  test("rest the opponent's Stage"):
    val s = played(Effect.Rest(Target.Choose(stageFilter(Side.Opponents), 1, upTo = false)))
    assert(p2(s).stage.exists(_.rested))

  test("return a Stage to its owner's hand: the Stage area is empty again"):
    val o = stepWithEvents(midGame(p1 = player(hand = List(Character("EFF", "Effect", Set(Color.Red), cost = 1, power = 2000,
              abilities = List(Ability(Timing.OnPlay, Effect.ReturnToHand(Target.Choose(stageFilter(Side.Opponents), 1, upTo = false)))))))
              , p2 = player(stage = Some(InPlay("p2s", ship)))), Action.PlayCharacter("EFF")).fold(e => fail(e.toString), identity)
    assertEquals((p2(o.state).stage, p2(o.state).hand), (None, List(ship)))
    assert(o.events.contains(GameEvent.ReturnedToHand(P2, InPlay("p2s", ship))))

  test("a Stage is never K.O.'d and has no power to change"):
    val both = CardFilter(Side.Opponents, Set(Kind.Character, Kind.Stage))
    val ko = played(Effect.KO(Target.Choose(both, 2, upTo = false)))
    assertEquals((p2(ko).stage.map(_.instanceId.text), p2(ko).board), (Some("p2s"), Nil))
    val weaker = played(Effect.PowerMod(Target.Choose(stageFilter(Side.Opponents), 1, upTo = false), -1000, Duration.ThisTurn))
    assertEquals(weaker.modifiers, Nil)

  test("filter text names Stages"):
    assertEquals(optcg.driver.showFilter(stageFilter(Side.Opponents)), "your opponent's Stages")
    assertEquals(optcg.driver.showFilter(CardFilter(Side.Yours, Set(Kind.Character, Kind.Stage)), plural = false), "your Character or Stage card")

package optcg.driver

import optcg.model.*
import optcg.engine.*

// How the driver presents pending decisions
class RenderTest extends EngineSuite:

  test("\"you may\" card text"):
    assertEquals(showEffect(Effect.May(Effect.Draw(1)), "This Character"), "You may: Draw 1 card.")

  test("a pending question names its card and the effect behind Yes"):
    val card = Character("MAY", "Lookout", Set(Color.Red), cost = 1, power = 1000,
      abilities = List(Ability(Timing.OnPlay, Effect.May(Effect.Draw(1)))))
    val s = run(midGame(p1 = player(hand = List(card))), Action.PlayCharacter("MAY"))
    val id = p1(s).board.head.instanceId
    assertEquals(describe(s, Action.Yes), "Yes: Draw 1 card.")
    assertEquals(describe(s, Action.No), "No")
    assert(render(s).contains(s"DECISION for P1: an effect of Lookout [$id] asks \"you may\""))

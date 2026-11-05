package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}

// The Writer-style Outcome: a state plus the events produced, in order
class OutcomeTest extends EngineSuite:

  val e1 = GameEvent.CardsDrawn(P1, 1)
  val e2 = GameEvent.CardsDrawn(P2, 2)
  val s0 = midGame()

  test("map changes the state and keeps the events"):
    val o = Outcome(s0, List(e1)).map(_.copy(turnCount = 9))
    assertEquals(o.state.turnCount, 9)
    assertEquals(o.events, List(e1))

  test("flatMap chains states and joins the events in order"):
    val o = Outcome(s0, List(e1)).flatMap(s => Outcome(s.copy(turnCount = 9), List(e2)))
    assertEquals(o.state.turnCount, 9)
    assertEquals(o.events, List(e1, e2))

  test("Outcome works in a for-comprehension"):
    val o = for
      a <- Outcome(s0, List(e1))
      b <- Outcome(a.copy(turnCount = 7), List(e2))
    yield b.copy(turnCount = b.turnCount + 1)
    assertEquals(o.state.turnCount, 8)
    assertEquals(o.events, List(e1, e2))

  test("emit appends events"):
    assertEquals(Outcome(s0).emit(e1, e2).events, List(e1, e2))

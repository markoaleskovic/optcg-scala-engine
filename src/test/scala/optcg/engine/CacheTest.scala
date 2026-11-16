package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}

// GameState.cacheValues: the engine may keep the card values it worked out for the last state.
// It's speed only: every answer must be the same with it and without it.
class CacheTest extends EngineSuite:

  // The state without the flag, in its loop positions too
  def plain(s: GameState): GameState =
    s.copy(cacheValues = false, loops = s.loops.map(l => l.copy(from = l.from.copy(cacheValues = false), to = l.to.copy(cacheValues = false))))

  test("whole games are the same with the cache and without it: actions, states, legal actions, views"):
    for seed <- 1L to 6L do
      val without = randomPlayout(gameSeed = seed, agentSeed = seed * 23)
      val cached  = randomPlayout(gameSeed = seed, agentSeed = seed * 23, cacheValues = true)
      assertEquals(cached.actions, without.actions, s"seed $seed")
      assert(cached.states.forall(_.cacheValues) && !without.states.exists(_.cacheValues))
      for (c, w) <- cached.states.zip(without.states) do
        assertEquals(plain(c), w, s"seed $seed, turn ${w.turnCount}")
        assertEquals(legalActions(c), legalActions(w))
        for viewer <- PlayerId.values do assertEquals(viewFor(c, viewer), viewFor(w, viewer))

  test("the kept values are only given for the very same state, never for another one"):
    val weak   = midGame(p2 = player(board = List(inPlay("p2a")))).copy(cacheValues = true)
    val strong = weak.copy(modifiers = List(Modifier(P2, CardRef.Char("p2a"), Change.Power(2000), Expiry.EndOfTurn(3))))
    // asked in turn, each state gets its own answer every time
    for _ <- 1 to 3 do
      assertEquals(powerOf(weak, P2, CardRef.Char("p2a")), Some(3000))
      assertEquals(powerOf(strong, P2, CardRef.Char("p2a")), Some(5000))
    // an equal state that is another object: the same values, worked out from it
    assertEquals(powerOf(strong.copy(), P2, CardRef.Char("p2a")), Some(5000))
    assert(current(weak) eq current(weak))        // kept for the same object
    assert(current(strong.copy(cacheValues = false)) ne current(strong.copy(cacheValues = false))) // off: nothing kept

  test("off by default: a new game keeps nothing unless asked"):
    assert(!freshGame().cacheValues)
    assert(freshGame(cacheValues = true).cacheValues)

  test("views don't show the flag"):
    val s = midGame()
    assertEquals(viewFor(s.copy(cacheValues = true), P1), viewFor(s, P1))

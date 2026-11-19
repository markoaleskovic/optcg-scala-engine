package optcg.api

import optcg.model.*
import optcg.engine.*

// The facade (Phase 7 step 1): who may act, stale actions, and that playing through it is the same
// as playing the engine directly
class GameTest extends EngineSuite:

  def start(seed: Long = 42L): Game = Game.start(valid(mixedDeck), valid(mixedDeck), seed)

  // The acting player's first legal action other than conceding
  def firstMove(g: Game): Action = g.view(g.acting).legal.filterNot(_.isInstanceOf[Action.Concede]).head

  def accept(g: Game, player: PlayerId, action: Action): Accepted =
    g.submit(player, action, g.seq).fold(r => fail(s"$action by $player refused: $r"), identity)

  test("random games through Game end in the same states as through the engine"):
    for seed <- 1L to 5L do
      val rng = scala.util.Random(seed * 31)
      @annotation.tailrec
      def loop(g: Game): Game =
        val who = g.acting
        val moves = g.view(who).legal.filterNot(_.isInstanceOf[Action.Concede])
        if moves.isEmpty then g
        else
          val a = moves(rng.nextInt(moves.size))
          val before = g.state
          val acc = accept(g, who, a)
          assertEquals(acc.events, stepWithEvents(before, a).map(_.events).getOrElse(Nil))
          loop(acc.game)
      val played = randomPlayout(gameSeed = seed, agentSeed = seed * 31)
      val end = loop(start(seed))
      assertEquals(end.state, played.finalState, s"seed $seed")
      assertEquals(end.seq, played.actions.size, s"seed $seed")
      assert(end.result.isDefined, s"seed $seed")

  test("each accepted action counts one"):
    val g = start()
    val next = accept(g, g.acting, firstMove(g)).game
    assertEquals((g.seq, next.seq), (0, 1))

  test("an action with an old seq is refused, and the right seq still works"):
    val g = start()
    val a = firstMove(g)
    assertEquals(g.submit(g.acting, a, g.seq + 1), Left(Rejected.Stale(0)))
    assertEquals(g.submit(g.acting, a, g.seq - 1), Left(Rejected.Stale(0)))
    val next = accept(g, g.acting, a).game
    // the same action sent again with the seq it had: refused, though the old game still takes it
    assertEquals(next.submit(next.acting, a, 0), Left(Rejected.Stale(1)))

  test("the other player's action is NotLegal, whether or not the acting player could take it"):
    val g = start()
    val other = opponent(g.acting)
    assertEquals(g.submit(other, firstMove(g), g.seq), Left(Rejected.NotLegal)) // legal for the acting player
    assertEquals(g.submit(other, Action.EndTurn, g.seq), Left(Rejected.NotLegal)) // legal for nobody
    assertEquals(g.submit(g.acting, Action.EndTurn, g.seq), Left(Rejected.NotLegal))

  test("either player may concede at any time (1-2-3)"):
    val g = start()
    for who <- PlayerId.values do
      val after = accept(g, who, Action.Concede(who)).game
      assertEquals(after.result, Some(GameResult.Winner(opponent(who))))
    // conceding for the other player isn't theirs to do
    assertEquals(g.submit(g.acting, Action.Concede(opponent(g.acting)), g.seq), Left(Rejected.NotLegal))

  test("a finished game accepts nothing"):
    val g = start()
    val over = accept(g, g.acting, Action.Concede(g.acting)).game
    for who <- PlayerId.values do
      assertEquals(over.submit(who, Action.Concede(who), over.seq), Left(Rejected.NotLegal))
      assertEquals(over.view(who).legal, Nil)

  test("the view is the engine's view"):
    val g = start()
    for who <- PlayerId.values do assertEquals(g.view(who), viewFor(g.state, who))

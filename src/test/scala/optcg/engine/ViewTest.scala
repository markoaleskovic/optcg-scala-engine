package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}

// Per-player views (C10): what each player may see (3-1-4, 3-1-5)
class ViewTest extends EngineSuite:

  val game = midGame(p1 = player(hand = List(vanilla, counter1k), board = List(inPlay("p1a")), life = 4, deck = 20),
                     p2 = player(hand = List(counter2k), life = 3, deck = 25).copy(trash = List(big)))

  test("your own hand is shown, the opponent's only counted (3-4-2, 3-4-3)"):
    val v = viewFor(game, P1)
    assertEquals(v.players(P1).hand, Cards.Shown(List(vanilla, counter1k)))
    assertEquals(v.players(P2).hand, Cards.Hidden(1))
    assertEquals(viewFor(game, P2).players(P2).hand, Cards.Shown(List(counter2k)))
    assertEquals(viewFor(game, P2).players(P1).hand, Cards.Hidden(2))

  test("decks and life are only counted, for both players, your own too (3-2-2, 3-10-2, 3-1-4)"):
    for viewer <- PlayerId.values do
      val v = viewFor(game, viewer)
      assertEquals((v.players(P1).deck, v.players(P1).life), (Cards.Hidden(20), Cards.Hidden(4)))
      assertEquals((v.players(P2).deck, v.players(P2).life), (Cards.Hidden(25), Cards.Hidden(3)))

  test("open areas are the same for both players (3-1-5)"):
    for viewer <- PlayerId.values; id <- PlayerId.values do
      val (side, p) = (viewFor(game, viewer).players(id), game.players(id))
      assertEquals((side.leader, side.board, side.trash, side.stage, side.don, side.activeDon, side.resolving),
                   (p.leader, p.board, p.trash, p.stage, p.don, p.activeDon, p.resolving))
    assertEquals(viewFor(game, P1).players(P2).trash, List(big))

  test("legal: the acting player's legal actions, nothing for the other"):
    assertEquals(viewFor(game, P1).legal, legalActions(game))
    assertEquals(viewFor(game, P2).legal, Nil)
    assertEquals(viewFor(game, P2).acting, P1)

  test("in a battle the defender acts: their view has the counters"):
    val s = run(game, Action.Attack(CardRef.Leader, CardRef.Leader))
    assertEquals(viewFor(s, P2).legal, legalActions(s))
    assert(viewFor(s, P2).legal.contains(Action.Counter("K2", CardRef.Leader)))
    assertEquals(viewFor(s, P1).legal, Nil)
    assertEquals(viewFor(s, P1).battle, s.battle)

  test("during setup: who chooses is open, and only they get the choice"):
    val fresh = freshGame()
    val chooser = actingPlayer(fresh)
    assertEquals(viewFor(fresh, chooser).pregame, fresh.pregame)
    assertEquals(viewFor(fresh, chooser).legal, List(Action.GoFirst, Action.GoSecond))
    assertEquals(viewFor(fresh, opponent(chooser)).legal, Nil)

  test("the seed isn't in the view: two games that differ only in it look the same"):
    assertEquals(viewFor(game.copy(seed = 1L), P1), viewFor(game.copy(seed = 2L), P1))

  test("the opponent's hidden cards don't matter, only how many there are"):
    val other = game.copy(players = game.players.updated(P2, game.players(P2).copy(
      hand = List(big), deck = List.fill(25)(counter1k), life = List.fill(3)(big))))
    assertEquals(viewFor(other, P1), viewFor(game, P1))
    assertNotEquals(viewFor(other, P2), viewFor(game, P2)) // P2 sees their own hand changed

  test("open game facts are in the view: turn, phase, result, modifiers, [Once Per Turn] uses"):
    val key = OnceKey(P2, CardRef.Leader, 0)
    val mod = Modifier(P1, CardRef.Leader, 1000, Duration.ThisTurn)
    val s = game.copy(usedOnce = Set(key), modifiers = List(mod))
    val v = viewFor(s, P1)
    assertEquals((v.viewer, v.turn, v.phase, v.turnCount, v.result), (P1, s.turn, s.phase, s.turnCount, s.result))
    assertEquals((v.modifiers, v.usedOnce, v.queue), (List(mod), Set(key), Nil))

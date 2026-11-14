package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import GameEvent.*
import scala.concurrent.{ExecutionContext, Future}
import scala.concurrent.duration.*

// Infinite loops (11-1): exactly the same state again, instance ids aside (11-1-1-2); a loop no player
// can stop is a draw (11-1-1-1); one a player can stop, they stop, and can't restart it from the same state
class LoopTest extends EngineSuite:
  // a loop the engine doesn't catch never returns: on its own thread, it fails after this instead of
  // hanging the whole suite
  override val munitTimeout = 30.seconds

  // [On Play] K.O. this Character; [On K.O.] play a card named Phoenix from your trash: no decision anywhere
  val phoenix = Character("PHX", "Phoenix", Set(Color.Red), cost = 1, power = 1000, abilities = List(
    Ability(Timing.OnPlay, Effect.KO(Target.This)),
    Ability(Timing.OnKO, Effect.Move(Zone.Trash, Destination.Field(rested = false), 1, upTo = false, List(Predicate.Named("Phoenix"))))))

  test("the same position, whatever the instance ids: a replayed card is the same card"):
    val a = midGame(p1 = player(board = List(inPlay("c7", card = big)))).copy(nextInstanceId = 8,
              modifiers = List(Modifier(P1, CardRef.Char("c7"), Change.Power(1000), Expiry.EndOfTurn(3))))
    val b = midGame(p1 = player(board = List(inPlay("c42", card = big)))).copy(nextInstanceId = 43,
              modifiers = List(Modifier(P1, CardRef.Char("c42"), Change.Power(1000), Expiry.EndOfTurn(3))))
    assertNotEquals(a, b)
    assertEquals(positionOf(a), positionOf(b))
    val c = a.copy(modifiers = List(Modifier(P1, CardRef.Char("c7"), Change.Power(2000), Expiry.EndOfTurn(3))))
    assertNotEquals(positionOf(a), positionOf(c)) // anything else that differs, differs
    val swapped = midGame(p1 = player(board = List(inPlay("x", card = big), inPlay("y"))))
    assertNotEquals(positionOf(swapped), positionOf(midGame(p1 = player(board = List(inPlay("x"), inPlay("y", card = big))))))

  test("auto effects causing each other with no decision: no one can stop it, a draw (11-1-1-1)"):
    Future(stepWithEvents(midGame(p1 = player(hand = List(phoenix))), Action.PlayCharacter("PHX")))(using ExecutionContext.global).map { r =>
      val o = r.fold(e => fail(e.toString), identity)
      assertEquals((o.state.result, o.events.last), (Some(GameResult.Draw), InfiniteLoop))
      assertEquals((o.state.queue, o.state.pending), (Nil, None))
    }(using ExecutionContext.global)

  test("a loop with only forced decisions: a draw once it comes round (11-1-1-1)"):
    // [On K.O.] add this card from the trash to your hand, then play a Character from your hand: a choice
    // from the hand is always asked (C10), but with one card in it there's only one answer
    val bird = phoenix.copy(abilities = List(Ability(Timing.OnPlay, Effect.KO(Target.This)),
      Ability(Timing.OnKO, Effect.All(List(
        Effect.Move(Zone.Trash, Destination.Hand, 1, upTo = false, List(Predicate.Named("Phoenix"))),
        Effect.Move(Zone.Hand, Destination.Field(rested = false), 1, upTo = false))))))
    val start = run(midGame(p1 = player(hand = List(bird))), Action.PlayCharacter("PHX"))
    assertEquals((start.pending.map(_.decider), choices(start)), (Some(P1), List(Action.Pick(0))))
    // round once, forced all the way, back at the same position: it would go round forever
    val o = stepWithEvents(start, Action.Pick(0)).fold(e => fail(e.toString), identity)
    assertEquals((o.state.result, o.events.last), (Some(GameResult.Draw), InfiniteLoop))

  test("a loop the player could stop isn't a draw: from the same state they must choose otherwise"):
    // the same loop with "up to 1": each time round they may pick nothing
    val bird = phoenix.copy(abilities = List(Ability(Timing.OnPlay, Effect.KO(Target.This)),
      Ability(Timing.OnKO, Effect.All(List(
        Effect.Move(Zone.Trash, Destination.Hand, 1, upTo = false, List(Predicate.Named("Phoenix"))),
        Effect.Move(Zone.Hand, Destination.Field(rested = false), 1, upTo = true))))))
    val start = run(midGame(p1 = player(hand = List(bird))), Action.PlayCharacter("PHX"))
    assertEquals(choices(start), List(Action.Pick(0), Action.DoneSelecting))
    val once = run(start, Action.Pick(0)) // round once, by choice
    assertEquals((positionOf(once), once.result), (positionOf(start), None))
    assertEquals(choices(once), List(Action.DoneSelecting)) // the same choice again would restart it
    val stopped = run(once, Action.DoneSelecting)
    assertEquals((stopped.result, p1(stopped).hand), (None, List(bird)))

  test("a loop a player can stop: the same choice from the same state isn't allowed again (11-1-1-2)"):
    // [Activate: Main] rest this, then set this active: it comes back to the same state each time
    val toggle = Character("TOG", "Toggle", Set(Color.Red), cost = 1, power = 1000,
      abilities = List(Ability(Timing.ActivateMain, Effect.SetActive(Target.This), cost = List(Cost.RestThis))))
    val s0 = midGame(p1 = player(board = List(inPlay("p1t", card = toggle))))
    val act = Action.Activate(CardRef.Char("p1t"), 0)
    assert(choices(s0).contains(act))
    val s1 = run(s0, act)
    assertEquals(positionOf(s1), positionOf(s0)) // back where it started
    assert(!choices(s1).contains(act))
    assertEquals(step(s1, act).left.toOption, Some(GameError.RestartsLoop))
    assert(choices(s1).contains(Action.EndTurn)) // the player stops it by doing something else
    assertEquals(s1.result, None)

  test("forced: when every choice restarts it, the player may take it again"):
    val toggle = Character("TOG", "Toggle", Set(Color.Red), cost = 1, power = 1000,
      abilities = List(Ability(Timing.ActivateMain, Effect.SetActive(Target.This), cost = List(Cost.RestThis))))
    val s0 = midGame(p1 = player(board = List(inPlay("p1t", card = toggle))))
    val all = gameActions(s0) :+ Action.Concede(P1)
    // pretend every choice here already led back here
    val here = positionOf(s0)
    val looped = s0.copy(loops = List(LoopStep(here, here, forced = false)))
    assertEquals(loopAllowed(looped, all), all.filter(a => a == Action.EndTurn || isConcede(a) ||
      playStep(looped, a).exists(o => positionOf(o.state) != here)))
    val onlyRestarting = List(Action.Activate(CardRef.Char("p1t"), 0), Action.Concede(P1))
    assertEquals(loopAllowed(looped, onlyRestarting), onlyRestarting)

  test("a new turn starts a new list"):
    val s = run(midGame(p1 = player(board = List(inPlay("p1a", card = big)))), Action.Attack(CardRef.Char("p1a"), CardRef.Leader), Action.NoCounter, TakeLife)
    assert(s.loops.nonEmpty)
    val next = run(s, Action.EndTurn)
    assertEquals(next.turn, P2)
    assertEquals(next.loops, Nil)

  test("the views don't show past positions"):
    val s = run(midGame(p1 = player(hand = List(vanilla))), Action.PlayCharacter("VAN"))
    assert(s.loops.nonEmpty)
    assertEquals(viewFor(s, P2), viewFor(s.copy(loops = Nil), P2))

package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import GameEvent.{CardsDrawn, CharacterPlayed}

// Auto effects (8-1-3-1) with [On Play] (10-2-6-1) and Draw: the trigger machinery
class TriggerTest extends EngineSuite:

  def drawer(n: Int = 1, id: String = "DRW"): Character =
    Character(id, s"Draws $n", Set(Color.Red), cost = 1, power = 1000,
              abilities = List(Ability(Timing.OnPlay, Effect.Draw(n))))

  def events(s: GameState, a: Action): List[GameEvent] =
    stepWithEvents(s, a).fold(err => fail(s"$a was rejected: $err"), _.events)

  // --- [On Play] ---

  test("[On Play] Draw fires once when the character is played"):
    val s0 = midGame(p1 = player(hand = List(drawer()), deck = 10))
    val s = run(s0, Action.PlayCharacter("DRW"))
    assertEquals(p1(s).hand.size, 1)
    assertEquals(p1(s).deck.size, 9)
    assertEquals(p1(s).hand, s0.players(P1).deck.take(1)) // the top card of the deck

  test("stepWithEvents returns what happened, in order"):
    val s0 = midGame(p1 = player(hand = List(drawer(2))))
    val id = s"c${s0.nextInstanceId}"
    assertEquals(events(s0, Action.PlayCharacter("DRW")), List(CharacterPlayed(P1, id), CardsDrawn(P1, 2)))

  test("step and stepWithEvents agree on the state"):
    val s0 = midGame(p1 = player(hand = List(drawer())))
    assertEquals(stepWithEvents(s0, Action.PlayCharacter("DRW")).map(_.state), step(s0, Action.PlayCharacter("DRW")))

  test("a character without abilities only emits CharacterPlayed"):
    val s0 = midGame(p1 = player(hand = List(vanilla)))
    assertEquals(events(s0, Action.PlayCharacter("VAN")), List(CharacterPlayed(P1, s"c${s0.nextInstanceId}")))

  test("actions without events return none"):
    assertEquals(events(midGame(), Action.AttachDon(CardRef.Leader)), Nil)

  test("the queue is empty after a step"):
    assertEquals(run(midGame(p1 = player(hand = List(drawer()))), Action.PlayCharacter("DRW")).queue, Nil)

  test("[On Play] also fires for a character played onto a full board (3-7-6-1)"):
    val full = List.tabulate(5)(i => inPlay(s"p1$i"))
    val s = run(midGame(p1 = player(hand = List(drawer()), board = full)), Action.PlayCharacter("DRW", Some("p10")))
    assertEquals(p1(s).hand.size, 1)

  test("All resolves its effects in order"):
    val twice = drawer().copy(abilities = List(Ability(Timing.OnPlay, Effect.All(List(Effect.Draw(1), Effect.Draw(2))))))
    val s0 = midGame(p1 = player(hand = List(twice)))
    assertEquals(events(s0, Action.PlayCharacter("DRW")).tail, List(CardsDrawn(P1, 1), CardsDrawn(P1, 2)))

  // --- Rule processing during resolution (9-1-2) ---

  test("drawing more than the deck draws what's there, then that player loses at once"):
    val s = run(midGame(p1 = player(hand = List(drawer(3)), deck = 2)), Action.PlayCharacter("DRW"))
    assertEquals(p1(s).hand.size, 2)
    assertEquals(s.result, Some(GameResult.Winner(P2)))
    assertEquals(s.queue, Nil)

  // With only Draw available, a second draw from an empty deck looks the same as stopping,
  // so this can't yet catch All continuing after the game ends. TODO(4c step 3): add a
  // Draw-then-PowerMod version, where the modifier must not appear.
  test("after a deck-out, the rest of the effect doesn't happen"):
    val twice = drawer().copy(abilities = List(Ability(Timing.OnPlay, Effect.All(List(Effect.Draw(1), Effect.Draw(1))))))
    val s0 = midGame(p1 = player(hand = List(twice), deck = 1))
    assertEquals(events(s0, Action.PlayCharacter("DRW")).tail, List(CardsDrawn(P1, 1)))

  // --- Activation rules ---

  test("a trigger whose source left the field doesn't activate (8-1-3-1-3)"):
    val queued = midGame().copy(queue = List(Trigger(P1, CardRef.Char("gone"), Ability(Timing.OnPlay, Effect.Draw(1)))))
    val o = resolveTriggers(Outcome(queued))
    assertEquals(p1(o.state).hand, Nil)
    assertEquals(o.state.queue, Nil)
    assertEquals(o.events, Nil)

  test("triggers from one batch of events are queued turn player first (8-6-1)"):
    val p1Card = inPlay("p1d", card = drawer(id = "D1"))
    val p2Card = inPlay("p2d", card = drawer(id = "D2"))
    val s = midGame(p1 = player(board = List(p1Card)), p2 = player(board = List(p2Card)))
    val batch = List(CharacterPlayed(P2, "p2d"), CharacterPlayed(P1, "p1d"))
    assertEquals(collectTriggers(s, batch).map(_.controller), List(P1, P2))
    assertEquals(collectTriggers(s.copy(turn = P2), batch).map(_.controller), List(P2, P1))
    // and they resolve in that order
    assertEquals(resolveTriggers(Outcome(s, batch)).events.drop(2), List(CardsDrawn(P1, 1), CardsDrawn(P2, 1)))

  test("once the game is over, queued triggers don't resolve (9-1-2)"):
    // P1's draw empties P1's deck; P2's trigger is still queued behind it
    val s = midGame(p1 = player(board = List(inPlay("p1d", card = drawer(id = "D1"))), deck = 1),
                    p2 = player(board = List(inPlay("p2d", card = drawer(id = "D2")))))
    val o = resolveTriggers(Outcome(s, List(CharacterPlayed(P1, "p1d"), CharacterPlayed(P2, "p2d"))))
    assertEquals(o.state.result, Some(GameResult.Winner(P2)))
    assertEquals(p2(o.state).hand, Nil)
    assertEquals(o.state.queue, Nil)

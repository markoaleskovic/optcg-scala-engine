package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import Predicate.*

// [Once Per Turn] (10-2-13): once per card each turn; used when actually activated
class OncePerTurnTest extends EngineSuite:

  // P2's watcher triggers on each of P1's attacks
  def watcher(effect: Effect, once: Boolean = true, cost: List[Cost] = Nil, id: String = "WAT"): Character =
    Character(id, id, Set(Color.Red), cost = 2, power = 3000,
              abilities = List(Ability(Timing.OnOpponentsAttack, effect, Nil, cost, oncePerTurn = once)))

  // P1 has two attackers; P2 has the given watchers
  def game(watchers: CardInPlay*): GameState =
    midGame(p1 = player(board = List(inPlay("p1a", card = big), inPlay("p1b", card = big))),
            p2 = player(board = watchers.toList))

  val atkA = Action.Attack(CardRef.Char("p1a"), CardRef.Leader)
  val atkB = Action.Attack(CardRef.Char("p1b"), CardRef.Leader)

  test("a [Once Per Turn] ability works once per turn, however often it triggers (10-2-13-1, 10-2-13-3)"):
    val s = run(game(inPlay("p2w", card = watcher(Effect.Draw(1)))), atkA, Action.NoCounter, TakeLife, atkB, Action.NoCounter, TakeLife)
    // P2's hand: 1 card drawn by the effect (first attack only) + 2 life cards from the two hits
    assertEquals(p2(s).hand.size, 3)
    assertEquals(s.usedOnce, Set(OnceKey(P2, CardRef.Char("p2w"), 0)))

  test("without [Once Per Turn] it works every time"):
    val once  = run(game(inPlay("p2w", card = watcher(Effect.PowerMod(Target.YourLeader, 1000, Duration.ThisTurn)))),
                    atkA, Action.NoCounter, TakeLife, atkB, Action.NoCounter, TakeLife)
    val every = run(game(inPlay("p2w", card = watcher(Effect.PowerMod(Target.YourLeader, 1000, Duration.ThisTurn), once = false))),
                    atkA, Action.NoCounter, TakeLife, atkB, Action.NoCounter, TakeLife)
    assertEquals((once.modifiers.size, every.modifiers.size), (1, 2))

  test("it can be used again in a later turn"):
    val card = watcher(Effect.PowerMod(Target.YourLeader, 1000, Duration.ThisTurn))
    val s0 = run(game(inPlay("p2w", card = card)), atkA, Action.NoCounter, TakeLife)
    val nextP1Turn = run(s0, Action.EndTurn, Action.EndTurn)
    assertEquals(nextP1Turn.usedOnce, Set.empty)
    val s = run(nextP1Turn, atkA, Action.NoCounter, TakeLife)
    assertEquals(s.modifiers.size, 1)

  test("each card has its own use (10-2-13-2)"):
    val card = watcher(Effect.PowerMod(Target.YourLeader, 1000, Duration.ThisTurn))
    // both trigger on the first attack (P2 picks their order); neither triggers on the second
    val s = run(game(inPlay("p2w", card = card), inPlay("p2x", card = card)),
                atkA, Action.ResolveFirst(0), Action.NoCounter, TakeLife, atkB, Action.NoCounter, TakeLife)
    assertEquals(s.modifiers.size, 2)
    assertEquals(s.usedOnce.size, 2)

  test("answering No to \"you may\" doesn't use it up (8-1-2)"):
    val s0 = run(game(inPlay("p2w", card = watcher(Effect.May(Effect.Draw(1))))), atkA)
    val s1 = run(s0, Action.No, Action.NoCounter, TakeLife, atkB)
    assertEquals(s1.pending.map(_.decider), Some(P2)) // asked again on the second attack
    assertEquals(s1.usedOnce, Set.empty)
    val s2 = run(s1, Action.Yes)
    assertEquals(s2.usedOnce.size, 1)

  test("answering Yes to a cost uses it up, even before the cost is paid (10-2-13-5)"):
    val card = watcher(Effect.Draw(1), cost = List(Cost.TrashFromHand(1)))
    val start = game().copy(players = game().players.updated(P2,
                  player(hand = List(vanilla, counter1k), board = List(inPlay("p2w", card = card)))))
    val s0 = run(start, atkA, Action.Yes)
    assertEquals(s0.usedOnce.size, 1) // still choosing which card to trash
    val s1 = run(s0, Action.Pick(0), Action.NoCounter, TakeLife, atkB)
    assertEquals(s1.pending, None) // not asked again

  test("a card that leaves and comes back is a new card: it can be used again (10-2-13-4)"):
    val drawer = Character("DRW", "Drawer", Set(Color.Red), cost = 1, power = 1000,
      abilities = List(Ability(Timing.OnPlay, Effect.Draw(1), oncePerTurn = true)))
    val bounce = Character("BNC", "Bounce", Set(Color.Red), cost = 1, power = 1000,
      abilities = List(Ability(Timing.OnPlay, Effect.ReturnToHand(Target.Choose(CardFilter(Side.Yours, Set(Kind.Character), List(Named("Drawer"))), 1, upTo = false)))))
    val s = run(midGame(p1 = player(hand = List(drawer, bounce))),
                Action.PlayCharacter("DRW"), Action.PlayCharacter("BNC"), Action.PlayCharacter("DRW"))
    assertEquals(p1(s).hand.size, 2) // drew on both plays
    assertEquals(s.usedOnce.size, 2) // two different instances

  // No current timing queues the same ability twice before it resolves, so the check when a trigger
  // is activated can't be reached through play yet (future "whenever ..." timings can). Check it
  // directly: a queued trigger whose ability was used in the meantime doesn't resolve.
  test("a queued trigger whose [Once Per Turn] was used meanwhile doesn't resolve"):
    val ability = Ability(Timing.OnPlay, Effect.Draw(1), oncePerTurn = true)
    val src = CardRef.Char("p1d")
    val s = midGame(p1 = player(board = List(inPlay("p1d", card = Character("D", "D", Set(Color.Red), cost = 1, power = 1000,
                                                                              abilities = List(ability))))))
      .copy(queue = List(TriggerGroup(P1, List(Trigger(P1, TriggerSource.InPlay(src), ability, 0)))),
            usedOnce = Set(OnceKey(P1, src, 0)))
    assertEquals(p1(resolveTriggers(Outcome(s)).state).hand, Nil)

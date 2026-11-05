package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import GameEvent.{CardsDrawn, CharacterKOd}

// The order of simultaneous triggers: each player orders their own (6-6-1-1-3, 6-6-1-1-4, 8-6-1-1),
// the turn player's group first (8-6-1)
class OrderTest extends EngineSuite:

  def card(id: String, abilities: Ability*): Character =
    Character(id, id, Set(Color.Red), cost = 1, power = 2000, abilities = abilities.toList)

  def events(s: GameState, actions: Action*): List[GameEvent] =
    actions.foldLeft((s, List.empty[GameEvent])) { case ((st, acc), a) =>
      stepWithEvents(st, a).fold(e => fail(s"$a was rejected: $e"), o => (o.state, acc ++ o.events))
    }._2

  val draw1 = Ability(Timing.OnPlay, Effect.Draw(1))
  val draw2 = Ability(Timing.OnPlay, Effect.Draw(2))

  test("two different triggers at once: their controller chooses which resolves first"):
    val s = run(midGame(p1 = player(hand = List(card("TWO", draw1, draw2)))), Action.PlayCharacter("TWO"))
    assertEquals(s.pending.map(_.decider), Some(P1))
    assertEquals(legalActions(s), List(Action.ResolveFirst(0), Action.ResolveFirst(1)))
    // the second one first; the last one left needs no question
    assertEquals(events(s, Action.ResolveFirst(1)), List(CardsDrawn(P1, 2), CardsDrawn(P1, 1)))
    assertEquals(run(s, Action.ResolveFirst(1)).pending, None)

  test("identical triggers can't be told apart, so they resolve without asking"):
    val s = run(midGame(p1 = player(hand = List(card("SAME", draw1, draw1)))), Action.PlayCharacter("SAME"))
    assertEquals(s.pending, None)
    assertEquals(p1(s).hand.size, 2)

  test("two Characters K.O.'d by one effect: their owner orders the [On K.O.] effects"):
    val koA = card("KA", Ability(Timing.OnKO, Effect.Draw(1)))
    val koB = card("KB", Ability(Timing.OnKO, Effect.Draw(2)))
    val wipe = card("WIPE", Ability(Timing.OnPlay, Effect.KO(Target.AllMatching(CardFilter(Side.Opponents)))))
    val s = run(midGame(p1 = player(hand = List(wipe)), p2 = player(board = List(inPlay("p2a", card = koA), inPlay("p2b", card = koB)))),
                Action.PlayCharacter("WIPE"))
    assertEquals(s.pending.map(_.decider), Some(P2)) // the owner decides, during P1's turn
    assertEquals(events(s, Action.ResolveFirst(1)), List(CardsDrawn(P2, 2), CardsDrawn(P2, 1)))

  test("End Phase: the turn player orders theirs, then the other player orders theirs (6-6-1-1-3/4)"):
    val mine   = card("MINE", Ability(Timing.EndOfYourTurn, Effect.Draw(1)), Ability(Timing.EndOfYourTurn, Effect.Draw(2)))
    val theirs = card("THEIRS", Ability(Timing.EndOfOpponentsTurn, Effect.Draw(1)), Ability(Timing.EndOfOpponentsTurn, Effect.Draw(2)))
    val s0 = run(midGame(p1 = player(board = List(inPlay("p1m", card = mine))), p2 = player(board = List(inPlay("p2t", card = theirs)))),
                 Action.EndTurn)
    assertEquals((s0.pending.map(_.decider), s0.phase), (Some(P1), Phase.End))
    val s1 = run(s0, Action.ResolveFirst(0))
    assertEquals(s1.pending.map(_.decider), Some(P2))
    val s2 = run(s1, Action.ResolveFirst(1))
    assertEquals((s2.turn, s2.phase, s2.pending), (P2, Phase.Main, None))
    assertEquals((p1(s2).hand.size, p2(s2).hand.size), (3, 4)) // P2: 3 from effects + the Draw Phase

  test("a trigger caused meanwhile waits behind the rest of the group (8-6-1-1)"):
    // P1's A (K.O. P2's card, whose [On K.O.] is C) and B (draw 1) trigger together. P1 picks A first:
    // A's K.O. triggers P2's C, but P1's B still resolves before C.
    val c = card("C", Ability(Timing.OnKO, Effect.Draw(1)))
    val ab = card("AB", Ability(Timing.OnPlay, Effect.KO(Target.AllMatching(CardFilter(Side.Opponents)))), draw1)
    val s = run(midGame(p1 = player(hand = List(ab)), p2 = player(board = List(inPlay("p2c", card = c)))), Action.PlayCharacter("AB"))
    val order = events(s, Action.ResolveFirst(0)).collect {
      case CharacterKOd(_, k) => s"A K.O.s ${k.card.id}"
      case CardsDrawn(P1, _)  => "B: P1 draws"
      case CardsDrawn(P2, _)  => "C: P2 draws"
    }
    assertEquals(order, List("A K.O.s C", "B: P1 draws", "C: P2 draws"))

  test("an index outside the options is rejected, and so are other answers"):
    val s = run(midGame(p1 = player(hand = List(card("TWO", draw1, draw2)))), Action.PlayCharacter("TWO"))
    assertEquals(rejected(s, Action.ResolveFirst(2)), GameError.NoSuchOption(2))
    assertEquals(rejected(s, Action.ResolveFirst(-1)), GameError.NoSuchOption(-1))
    assertEquals(rejected(s, Action.Yes), GameError.NoDecision)
    assertEquals(rejected(midGame(), Action.ResolveFirst(0)), GameError.NoDecision)

  test("the rest of the turn player's group still comes before the other player's waiting group (8-6-1)"):
    // P1's attacker has two [When Attacking] effects, P2 has an [On Your Opponent's Attack]; all
    // trigger together. After P1 picks one, P1's other effect resolves before P2's.
    val attacker = card("ATK", Ability(Timing.WhenAttacking, Effect.Draw(1)), Ability(Timing.WhenAttacking, Effect.Draw(2)))
    val watcher = card("WAT", Ability(Timing.OnOpponentsAttack, Effect.Draw(1)))
    val s = run(midGame(p1 = player(board = List(inPlay("p1a", card = attacker))), p2 = player(board = List(inPlay("p2w", card = watcher)))),
                Action.Attack(CardRef.Char("p1a"), CardRef.Leader))
    assertEquals(s.pending.map(_.decider), Some(P1))
    assertEquals(events(s, Action.ResolveFirst(0)), List(CardsDrawn(P1, 1), CardsDrawn(P1, 2), CardsDrawn(P2, 1)))

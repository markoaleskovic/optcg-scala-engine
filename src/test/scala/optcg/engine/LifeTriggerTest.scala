package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import GameEvent.{CardsDrawn, LeaderDamaged, TriggerCardTrashed, TriggerRevealed}

// Life [Trigger] (10-1-5, 4-6-3, 7-1-4-1-1-2, 8-6-2): damage moves life cards one at a time, and
// every life card pauses it with a question for the damaged player, so a pause doesn't give away
// that the card has a [Trigger] (C10)
class LifeTriggerTest extends EngineSuite:

  def trig(effect: Effect, id: String = "TR"): Character =
    Character(id, s"Trigger $id", Set(Color.Red), cost = 1, power = 1000, trigger = Some(effect))
  val drawTrig = trig(Effect.Draw(1))
  val koTrig   = trig(Effect.KO(Target.Choose(CardFilter(Side.Opponents, Set(Kind.Character)), 1, upTo = true)), "KO")

  val ended = GameEvent.BattleEnded(P1, CardRef.Char("p1a"), CardRef.Leader) // the last event of each battle here

  // P1 attacks P2's Leader with `attacker`; P2's life is `life`, top first; P1 then passes on counters
  def hit(life: List[Card], keywords: Set[Keyword] = Set.empty, p1Board: List[CardInPlay] = Nil, p2Deck: Int = 30): GameState =
    val atk = Character("ATK", "Attacker", Set(Color.Red), cost = 4, power = 6000, keywords = keywords)
    val s0 = midGame(p1 = player(board = inPlay("p1a", card = atk) :: p1Board),
                     p2 = player(deck = p2Deck).withLife(life))
    run(s0, Action.Attack(CardRef.Char("p1a"), CardRef.Leader))

  test("a life card with [Trigger] asks the damaged player; it stays in life until the answer"):
    val s0 = hit(List(drawTrig, vanilla))
    val s = run(s0, Action.NoCounter)
    assertEquals(s.pending.map(_.decider), Some(P2))
    assertEquals(choices(s), List(Action.Yes, Action.No))
    assertEquals(p2(s).life.size, 2)

  test("a life card without [Trigger] asks too, with only \"add to hand\""):
    val s = run(hit(List(vanilla, vanilla)), Action.NoCounter)
    assertEquals(s.pending.map(p => (p.decider, p.question)), Some((P2, Question.LifeCard(vanilla, 0))))
    assertEquals(choices(s), List(TakeLife))
    assertEquals(rejected(s, Action.Yes), GameError.NoTrigger)
    assertEquals(p2(s).life.size, 2) // still on top of life until the answer
    assertEquals(events(s, TakeLife), List(LeaderDamaged(P2, 1, banished = false), ended))
    val after = run(s, TakeLife)
    assertEquals((p2(after).hand, p2(after).life.size, after.pending, after.battle), (List(vanilla), 1, None, None))

  test("Double Attack asks once per life card, with or without [Trigger]"):
    val s0 = run(hit(List(vanilla, vanilla, vanilla), keywords = Set(Keyword.DoubleAttack)), Action.NoCounter)
    assertEquals(s0.pending.map(_.question), Some(Question.LifeCard(vanilla, 1)))
    val s1 = run(s0, TakeLife)
    assertEquals(s1.pending.map(_.question), Some(Question.LifeCard(vanilla, 0)))
    val s2 = run(s1, TakeLife)
    assertEquals((p2(s2).life.size, s2.pending), (1, None))

  test("No: the card goes to the hand without being revealed (10-1-5-2)"):
    val s0 = run(hit(List(drawTrig, vanilla)), Action.NoCounter)
    assertEquals(events(s0, Action.No), List(LeaderDamaged(P2, 1, banished = false), ended))
    val s = run(s0, Action.No)
    assertEquals((p2(s).hand, p2(s).life.size, s.pending, s.battle), (List(drawTrig), 1, None, None))

  test("Yes: it's revealed, its [Trigger] resolves instead of adding it to the hand, then it's trashed (10-1-5-1, 10-1-5-3)"):
    val s0 = run(hit(List(drawTrig, vanilla)), Action.NoCounter)
    assertEquals(events(s0, Action.Yes), List(TriggerRevealed(P2, drawTrig), CardsDrawn(P2, 1), TriggerCardTrashed(P2, drawTrig), ended))
    val s = run(s0, Action.Yes)
    assertEquals((p2(s).hand.size, p2(s).hand.contains(drawTrig), p2(s).trash, p2(s).life.size), (1, false, List(drawTrig), 1))
    assertEquals((s.battle, p2(s).resolving), (None, None))

  test("while its [Trigger] waits for a decision, the card is in no area (10-1-5-3)"):
    val s0 = run(hit(List(koTrig), p1Board = List(inPlay("p1b"))), Action.NoCounter, Action.Yes)
    assertEquals(s0.pending.map(_.decider), Some(P2)) // the defender chooses: it's their [Trigger]
    assertEquals((p2(s0).resolving, p2(s0).lifeCards, p2(s0).hand, p2(s0).trash), (Some(koTrig), Nil, Nil, Nil))
    val s = run(s0, Action.Select(P1, CardRef.Char("p1b")))
    assertEquals((p1(s).board.map(_.instanceId.text), p2(s).trash, p2(s).resolving), (List("p1a"), List(koTrig), None))

  test("Banish: the card is trashed and nothing is asked (10-1-3-1)"):
    val s = run(hit(List(drawTrig), keywords = Set(Keyword.Banish)), Action.NoCounter)
    assertEquals((s.pending, p2(s).trash, p2(s).hand), (None, List(drawTrig), Nil))

  test("Double Attack: the second life card waits until the first [Trigger] is done (8-6-2-1)"):
    val second = trig(Effect.Draw(1), "SECOND")
    val s0 = run(hit(List(koTrig, second), keywords = Set(Keyword.DoubleAttack), p1Board = List(inPlay("p1b"))),
                 Action.NoCounter, Action.Yes)
    assertEquals(p2(s0).lifeCards, List(second)) // not reached yet
    val s1 = run(s0, Action.Select(P1, CardRef.Char("p1b")))
    s1.pending match
      case Some(Pending(P2, Question.LifeCard(card, 0), _)) => assertEquals(card, second)
      case other                                        => fail(s"expected the second [Trigger] question, got $other")
    val s = run(s1, Action.Yes)
    assertEquals((p2(s).lifeCards, p2(s).trash, p2(s).hand.size), (Nil, List(koTrig, second), 1))

  test("a card without [Trigger] after one with asks too, with only \"add to hand\""):
    val s0 = run(hit(List(drawTrig, vanilla, vanilla), keywords = Set(Keyword.DoubleAttack)), Action.NoCounter, Action.No)
    assertEquals(s0.pending.map(_.question), Some(Question.LifeCard(vanilla, 0)))
    val s = run(s0, TakeLife)
    assertEquals((p2(s).hand, p2(s).life.size, s.pending), (List(drawTrig, vanilla), 1, None))

  test("auto effects caused during damage wait until all damage is done (8-6-2)"):
    val onKO = Character("OK", "Drawer", Set(Color.Red), cost = 1, power = 1000, abilities = List(Ability(Timing.OnKO, Effect.Draw(1))))
    val s0 = run(hit(List(koTrig, drawTrig), keywords = Set(Keyword.DoubleAttack), p1Board = List(inPlay("p1k", card = onKO))),
                 Action.NoCounter, Action.Yes, Action.Select(P1, CardRef.Char("p1k")))
    assert(s0.pending.exists(_.question.isInstanceOf[Question.LifeCard])) // the second life card first
    assertEquals(p1(s0).hand, Nil)                                 // [On K.O.] hasn't resolved yet
    val s = run(s0, Action.No)
    assertEquals(p1(s).hand.size, 1)                               // now it has

  test("the [Trigger] is its owner's: \"your\" means the damaged player"):
    val add = trig(Effect.AddDon(1, rested = true, upTo = false), "ADD")
    val s0 = hit(List(add))
    val s = run(s0.copy(players = s0.players.updated(P2, p2(s0).copy(don = 5, activeDon = 5))), Action.NoCounter, Action.Yes)
    assertEquals((p2(s).don, p1(s).don), (6, 10)) // P2's DON!! deck, not the attacker's

  test("a [Trigger] that empties the deck loses the game at once (9-1-2)"):
    val s = run(hit(List(trig(Effect.Draw(2))), p2Deck = 1), Action.NoCounter, Action.Yes)
    assertEquals(s.result, Some(GameResult.Winner(P1)))

  test("at 0 life the attacker wins: no life card, no question (7-1-4-1-1-1)"):
    val s = run(hit(Nil), Action.NoCounter)
    assertEquals((s.result, s.pending), (Some(GameResult.Winner(P1)), None))

  test("only Yes or No while the question is open"):
    val s = run(hit(List(drawTrig)), Action.NoCounter)
    assertEquals(rejected(s, Action.Select(P1, CardRef.Leader)), GameError.NoDecision)
    assertEquals(rejected(s, Action.EndTurn), GameError.DecisionPending)

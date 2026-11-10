package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import Duration.{ThisBattle, ThisTurn}
import GameEvent.CardsDrawn

// "You may ..." (8-1-2): resolution stops, the controller answers Yes or No, and the rest of
// the effect, the trigger queue and the turn continue on the next step (8-4-4)
class MayTest extends EngineSuite:

  def withAbility(timing: Timing, effect: Effect, id: String = "MAY", keywords: Set[Keyword] = Set.empty): Character =
    Character(id, id, Set(Color.Red), cost = 1, power = 3000, keywords = keywords, abilities = List(Ability(timing, effect)))
  def withAbilities(abilities: Ability*): Character =
    Character("MAY", "MAY", Set(Color.Red), cost = 1, power = 3000, abilities = abilities.toList)

  val mayDraw = Effect.May(Effect.Draw(1))

  def playMay(effect: Effect = mayDraw, deck: Int = 30): GameState =
    run(midGame(p1 = player(hand = List(withAbility(Timing.OnPlay, effect)), deck = deck)), Action.PlayCharacter("MAY"))

  // --- Asking and answering ---

  test("a may effect stops and asks its controller"):
    val s = playMay()
    assertEquals(s.pending.map(_.decider), Some(P1))
    assertEquals(actingPlayer(s), P1)
    assertEquals(legalActions(s), List(Action.Yes, Action.No))
    assertEquals(p1(s).hand, Nil) // nothing drawn yet

  test("Yes does it, No doesn't, and either way the question is gone"):
    val yes = run(playMay(), Action.Yes)
    assertEquals(p1(yes).hand.size, 1)
    assertEquals(yes.pending, None)
    val no = run(playMay(), Action.No)
    assertEquals(p1(no).hand, Nil)
    assertEquals(no.pending, None)

  test("the answer step returns the effect's events"):
    val o = stepWithEvents(playMay(), Action.Yes).fold(e => fail(e.toString), identity)
    assertEquals(o.events, List(CardsDrawn(P1, 1)))

  test("the rest of an effect runs after the answer, Yes or No"):
    val effect = Effect.All(List(Effect.Draw(1), mayDraw, Effect.Draw(1)))
    val s = playMay(effect)
    assertEquals(p1(s).hand.size, 1) // the first draw happened before the question
    assertEquals(p1(run(s, Action.No)).hand.size, 2)
    assertEquals(p1(run(s, Action.Yes)).hand.size, 3)

  test("triggers queued behind the question wait for it"):
    val card = withAbilities(Ability(Timing.OnPlay, mayDraw), Ability(Timing.OnPlay, Effect.Draw(2)))
    // two different triggers at once: the player first picks the order, here the "may" one
    val s = run(midGame(p1 = player(hand = List(card))), Action.PlayCharacter("MAY"), Action.ResolveFirst(0))
    assertEquals(p1(s).hand, Nil)
    assertEquals(s.queue.map(_.triggers.size), List(1)) // the Draw 2 waits behind the question
    val after = run(s, Action.Yes)
    assertEquals(p1(after).hand.size, 3)
    assertEquals(after.queue, Nil)

  test("a deck-out during the answer ends the game and clears the question"):
    val s = run(playMay(deck = 1), Action.Yes)
    assertEquals(s.result, Some(GameResult.Winner(P2)))
    assertEquals((s.pending, s.queue), (None, Nil))

  // --- Pauses where the engine used to run straight through (C1) ---

  test("a question in [When Attacking] keeps the battle in its Attack step until answered"):
    val boost = Effect.May(Effect.PowerMod(Target.This, 1000, ThisBattle))
    val s = run(midGame(p1 = player(board = List(inPlay("p1a", card = withAbility(Timing.WhenAttacking, boost))))),
                Action.Attack(CardRef.Char("p1a"), CardRef.Leader))
    assertEquals(s.battle.map(_.step), Some(BattleStep.Attack))
    assertEquals(actingPlayer(s), P1)
    val answered = run(s, Action.Yes)
    assertEquals(answered.battle.map(_.step), Some(BattleStep.Counter))
    assertEquals(powerOf(answered, P1, CardRef.Char("p1a")), Some(4000))

  test("the non-turn player answers for their own [On K.O.], before the battle ends"):
    val koCard = withAbility(Timing.OnKO, mayDraw)
    val s = run(midGame(p1 = player(leaderDon = 1), p2 = player(board = List(inPlay("p2k", card = koCard, rested = true)))),
                Action.Attack(CardRef.Leader, CardRef.Char("p2k")), Action.NoCounter)
    assertEquals(s.pending.map(_.decider), Some(P2))
    assertEquals(actingPlayer(s), P2)
    assertEquals(s.battle.map(_.step), Some(BattleStep.EndOfBattle))
    val answered = run(s, Action.Yes)
    assertEquals(p2(answered).hand.size, 1)
    assertEquals(answered.battle, None)
    assertEquals(actingPlayer(answered), P1) // back to the attacker's Main Phase

  test("a question at end of turn keeps the End Phase until answered, then the turn passes"):
    val ender = withAbility(Timing.EndOfOpponentsTurn, Effect.May(Effect.PowerMod(Target.YourLeader, 1000, ThisTurn)))
    val s = run(midGame(p2 = player(board = List(inPlay("p2e", card = ender)))), Action.EndTurn)
    assertEquals(s.phase, Phase.End)
    assertEquals((s.turn, actingPlayer(s)), (P1, P2))
    val answered = run(s, Action.Yes)
    assertEquals((answered.turn, answered.phase), (P2, Phase.Main))
    assertEquals(answered.modifiers, Nil) // "this turn" ended with P1's turn (6-6-1-3)

  // --- Rejections ---

  test("while a question is pending, nothing else is accepted"):
    val s = playMay()
    assertEquals(rejected(s, Action.EndTurn), GameError.DecisionPending)
    assertEquals(rejected(s, Action.AttachDon(CardRef.Leader)), GameError.DecisionPending)

  test("an answer with no question pending is rejected"):
    assertEquals(rejected(midGame(), Action.Yes), GameError.NoDecision)
    val inBattle = run(midGame(), Action.Attack(CardRef.Leader, CardRef.Leader))
    assertEquals(rejected(inBattle, Action.No), GameError.NoDecision)

  // Normal play can't reach this (nothing resolves while a question waits, and every way a game
  // ends is checked at once), so check the guard directly: a finished game never waits.
  test("a finished game never keeps a pending question or queue"):
    val q = Pending(P1, Question.YesNo(Effect.Draw(1)), Continuation(P1, CardRef.Leader, Nil))
    val over = midGame().copy(result = Some(GameResult.Winner(P2)), pending = Some(q),
      queue = List(TriggerGroup(P1, List(Trigger(P1, TriggerSource.InPlay(CardRef.Leader), Ability(Timing.OnPlay, Effect.Draw(1)))))))
    val o = resolveTriggers(Outcome(over))
    assertEquals((o.state.pending, o.state.queue), (None, Nil))

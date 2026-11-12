package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import GameEvent.*

// Timings at the start of a turn (6-2-2), of the Main Phase (6-5-1) and of the game (5-2-1-5-1), at the
// end of a battle (7-1-5-2), and delayed effects ("then, at the end of this battle / turn")
class TimingTest extends EngineSuite:

  def withAbility(id: String, a: Ability*): Character =
    Character(id, id, Set(Color.Red), cost = 2, power = 3000, abilities = a.toList)

  // --- At the start of a turn (6-2-2) ---

  test("\"at the start of your turn\" activates in the Refresh Phase, before given DON!! go back (6-2-2, 6-2-3)"):
    // P1 gave a DON!! to it in turn 3; at the start of turn 5 the DON!! is still there, so it draws
    val drawer = withAbility("SD", Ability(Timing.StartOfYourTurn, Effect.Draw(1), List(Condition.DonAtLeast(1))))
    val s0 = run(midGame(p1 = player(board = List(inPlay("p1d", card = drawer)))), Action.AttachDon(CardRef.Char("p1d")))
    val es = events(s0, Action.EndTurn, Action.EndTurn)
    val turn5 = es.dropWhile(_ != TurnStarted(P1, 5))
    assertEquals(turn5.take(3), List(TurnStarted(P1, 5), CardsDrawn(P1, 1), CardsDrawn(P1, 1))) // the effect, then the Draw Phase
    val s = run(s0, Action.EndTurn, Action.EndTurn)
    assertEquals(p1(s).board.head.attachedDon, 0) // 6-2-3 came after

  test("\"at the start of your opponent's turn\" activates in the opponent's Refresh Phase"):
    val watcher = withAbility("SO", Ability(Timing.StartOfOpponentsTurn, Effect.Draw(1)))
    val es = events(midGame(p1 = player(board = List(inPlay("p1w", card = watcher)))), Action.EndTurn)
    assertEquals(es.take(3), List(EndPhase(P1), TurnStarted(P2, 4), CardsDrawn(P1, 1)))

  test("a start-of-turn effect sees its own cards still rested, then they're set active (6-2-4)"):
    val waker = withAbility("WK", Ability(Timing.StartOfYourTurn, Effect.May(Effect.Draw(1))))
    val s0 = midGame(turn = P2, turnCount = 4, p1 = player(board = List(inPlay("p1w", card = waker, rested = true))))
    val asking = run(s0, Action.EndTurn)
    assertEquals((asking.phase, asking.pending.map(_.decider)), (Phase.Refresh, Some(P1)))
    assert(p1(asking).board.head.rested)
    val s = run(asking, Action.No)
    assertEquals((s.phase, p1(s).board.head.rested), (Phase.Main, false))

  // --- At the start of the Main Phase (6-5-1) ---

  test("\"at the start of your Main Phase\" activates after the Draw and DON!! Phases, before the player acts"):
    val starter = withAbility("SM", Ability(Timing.StartOfYourMainPhase, Effect.Draw(1)))
    val es = events(midGame(turn = P2, turnCount = 4, p1 = player(board = List(inPlay("p1s", card = starter)), don = 6)), Action.EndTurn)
    assertEquals(es.dropWhile(_ != MainPhaseStarted(P1)), List(MainPhaseStarted(P1), CardsDrawn(P1, 1)))
    assertEquals(es.takeRight(3).head, DonAdded(P1, 2))

  // --- At the end of the battle (7-1-5-2) ---

  val endDraw = Ability(Timing.EndOfThisBattle, Effect.Draw(1))

  test("\"at the end of a battle in which this card battles\": the attacker's and the attacked card's, nobody else's"):
    val atk = withAbility("AT", endDraw).copy(power = 6000)
    val bystander = withAbility("BY", endDraw)
    val s0 = run(midGame(p1 = player(board = List(inPlay("p1a", card = atk), inPlay("p1b", card = bystander))),
                         p2 = player(board = List(inPlay("p2a", card = withAbility("DF", endDraw).copy(power = 7000), rested = true)))),
                 Action.Attack(CardRef.Char("p1a"), CardRef.Char("p2a")))
    val es = events(s0, Action.NoCounter)
    assertEquals(es, List(BattleEnded(P1, CardRef.Char("p1a"), CardRef.Char("p2a")), CardsDrawn(P1, 1), CardsDrawn(P2, 1)))

  test("it resolves while \"during this battle\" effects still apply, then they end (7-1-5-2, 7-1-5-3)"):
    val asker = withAbility("AS", Ability(Timing.EndOfThisBattle, Effect.May(Effect.Draw(1)))).copy(power = 6000)
    val s0 = run(midGame(p1 = player(board = List(inPlay("p1a", card = asker))), p2 = player(hand = List(counter1k))),
                 Action.Attack(CardRef.Char("p1a"), CardRef.Leader), Action.Counter("K1", CardRef.Leader), Action.NoCounter, TakeLife)
    assertEquals(s0.battle.map(_.step), Some(BattleStep.Ended))
    assertEquals(s0.modifiers.map(_.until), List(Expiry.EndOfBattle)) // the counter's +1000 still applies
    val s = run(s0, Action.No)
    assertEquals((s.battle, s.modifiers), (None, Nil))

  test("a battle cut short ends the same way: its end-of-battle effects activate (7-1-1-4)"):
    // P2's [On Your Opponent's Attack] K.O.s the attacker in the Attack Step
    val koAttacker = withAbility("KA", Ability(Timing.OnOpponentsAttack,
      Effect.KO(Target.Choose(CardFilter(Side.Opponents, Set(Kind.Character)), 1, upTo = false))), endDraw)
    val s0 = midGame(p1 = player(board = List(inPlay("p1a"))), p2 = player(board = List(inPlay("p2k", card = koAttacker))))
    val es = events(s0, Action.Attack(CardRef.Char("p1a"), CardRef.Leader))
    assertEquals(es.takeRight(1), List(BattleEnded(P1, CardRef.Char("p1a"), CardRef.Leader)))
    assertEquals(run(s0, Action.Attack(CardRef.Char("p1a"), CardRef.Leader)).battle, None)

  // --- Delayed effects ---

  test("\"then, at the end of this battle, return this Character to hand\""):
    val bouncer = withAbility("BO", Ability(Timing.WhenAttacking, Effect.Later(Moment.EndOfThisBattle, Effect.ReturnToHand(Target.This))))
    val s0 = run(midGame(p1 = player(board = List(inPlay("p1a", card = bouncer)))), Action.Attack(CardRef.Char("p1a"), CardRef.Leader))
    assertEquals(s0.delayed, List(Delayed(P1, CardRef.Char("p1a"), Effect.ReturnToHand(Target.This), Moment.EndOfThisBattle)))
    val s = run(s0, Action.NoCounter)
    assertEquals((p1(s).board, p1(s).hand.map(_.id), s.delayed), (Nil, List("BO"), Nil))

  test("\"at the end of this turn\" happens in the End Phase; \"at the end of this battle\" outside a battle means nothing"):
    val later = withAbility("LT", Ability(Timing.OnPlay, Effect.All(List(
      Effect.Later(Moment.EndOfThisTurn, Effect.KO(Target.This)),
      Effect.Later(Moment.EndOfThisBattle, Effect.Draw(5))))))
    val s0 = run(midGame(p1 = player(hand = List(later))), Action.PlayCharacter("LT"))
    assertEquals(s0.delayed.map(_.at), List(Moment.EndOfThisTurn))
    val s = run(s0, Action.EndTurn)
    assertEquals((p1(s).board, p1(s).trash.map(_.id), s.delayed), (Nil, List("LT"), Nil))

  // --- At the start of the game (5-2-1-5-1, 5-2-1-5-2) ---

  def startLeader(id: String, effect: Effect) = leader.copy(id = id, abilities = List(Ability(Timing.StartOfGame, effect)))
  def gameWith(p1Leader: Leader, p2Leader: Leader = leader): GameState =
    Setup.newGame(valid(mixedDeck.copy(leader = p1Leader)), valid(mixedDeck.copy(leader = p2Leader)), 42L)

  test("\"At the start of the game\": after the order is chosen, before hands are drawn; a changed deck is shuffled"):
    val fresh = gameWith(startLeader("L1", Effect.TrashFromTop(1)), startLeader("L2", Effect.TrashFromTop(1)))
    val chooser = actingPlayer(fresh)
    val o = stepWithEvents(fresh, Action.GoSecond).fold(e => fail(e.toString), identity)
    val trashed = o.events.collect { case TrashedFromDeck(p, _) => p }
    assertEquals(trashed, List(chooser, opponent(chooser))) // the chooser's effect first, even going second
    assertEquals(o.events.collect { case DeckShuffled(p) => p }.toSet, PlayerId.values.toSet)
    assert(o.events.indexWhere(_.isInstanceOf[TrashedFromDeck]) < o.events.indexWhere(_.isInstanceOf[DeckShuffled]))
    for id <- PlayerId.values do assertEquals((o.state.players(id).hand.size, o.state.players(id).trash.size), (5, 1))
    assertEquals(o.state.pregame, Some(Pregame.Mulligan(opponent(chooser))))

  test("an unchanged deck isn't shuffled; a question during it is answered like any other"):
    val fresh = gameWith(startLeader("L1", Effect.May(Effect.TrashFromTop(1))))
    val chooser = actingPlayer(fresh)
    val asking = run(fresh, Action.GoFirst)
    if chooser == P1 then
      assertEquals((asking.pending.map(_.decider), choices(asking)), (Some(P1), List(Action.Yes, Action.No)))
      val o = stepWithEvents(asking, Action.No).fold(e => fail(e.toString), identity)
      assertEquals(o.events.collect { case DeckShuffled(p) => p }, Nil)
      assertEquals(o.state.pregame, Some(Pregame.Mulligan(chooser)))
    else assert(asking.pending.isDefined)

  test("the view hides the decks kept for the shuffle check"):
    val fresh = gameWith(startLeader("L1", Effect.May(Effect.TrashFromTop(1))), startLeader("L2", Effect.May(Effect.TrashFromTop(1))))
    val asking = run(fresh, Action.GoFirst)
    assert(asking.pregame.exists(_.isInstanceOf[Pregame.StartOfGame]))
    for viewer <- PlayerId.values do
      assertEquals(viewFor(asking, viewer).pregame, Some(Pregame.StartOfGame(actingPlayer(fresh), Map.empty)))

  // --- Card text ---

  test("card text for the new timings and delayed effects"):
    assertEquals(optcg.driver.showAbility(Ability(Timing.StartOfYourTurn, Effect.Draw(1)), "This Character"),
                 "At the start of your turn, draw 1 card.")
    assertEquals(optcg.driver.showAbility(Ability(Timing.EndOfThisBattle, Effect.Draw(1), oncePerTurn = true), "This Character"),
                 "[Once Per Turn] At the end of a battle in which this card battles, draw 1 card.")
    assertEquals(optcg.driver.showEffect(Effect.Later(Moment.EndOfThisTurn, Effect.KO(Target.This)), "This Character"),
                 "At the end of this turn, K.O. this Character.")

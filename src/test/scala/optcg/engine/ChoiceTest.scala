package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import GameEvent.*

// Choosing one of several effects, a number (1-3-5) or a player, and both players acting at once,
// the turn player first (1-3-10, 1-3-4)
class ChoiceTest extends EngineSuite:

  def onPlay(effect: Effect): Character =
    Character("EFF", "Effect", Set(Color.Red), cost = 1, power = 2000, abilities = List(Ability(Timing.OnPlay, effect)))
  def played(effect: Effect, p1: Player = player(), p2: Player = player(), turn: PlayerId = P1): GameState =
    val (me, other) = if turn == P1 then (p1, p2) else (p2, p1)
    val withCard = me.copy(hand = onPlay(effect) :: me.hand)
    val s = if turn == P1 then midGame(p1 = withCard, p2 = other) else midGame(p1 = other, p2 = withCard, turn = P2)
    run(s, Action.PlayCharacter("EFF"))
  val boost = Effect.PowerMod(Target.YourLeader, 1000, Duration.ThisTurn)

  // --- Choose one ---

  test("\"choose one\": the controller picks, then the rest of the effect follows"):
    val s0 = played(Effect.All(List(Choose.one(Side.Yours, Effect.Draw(1), boost), Effect.Draw(1))))
    assertEquals((s0.pending.map(_.decider), choices(s0)), (Some(P1), List(Action.ChooseOption(0), Action.ChooseOption(1))))
    val drew = run(s0, Action.ChooseOption(0))
    assertEquals((p1(drew).hand.size, drew.modifiers), (2, Nil))
    val boosted = run(s0, Action.ChooseOption(1))
    assertEquals((p1(boosted).hand.size, powerOf(boosted, P1, CardRef.Leader)), (1, Some(6000)))
    assertEquals(rejected(s0, Action.ChooseOption(2)), GameError.NoSuchOption(2))

  test("\"your opponent chooses one\": the opponent decides, the effect is still the controller's"):
    val s0 = played(Choose.one(Side.Opponents, Effect.Draw(2), boost))
    assertEquals(s0.pending.map(_.decider), Some(P2))
    assertEquals(viewFor(s0, P1).pending, s0.pending.map(PendingView.Open(_))) // card text: open to both
    assertEquals(p1(run(s0, Action.ChooseOption(0))).hand.size, 2) // P1 draws, though P2 chose

  // --- Choose a number (1-3-5) ---

  test("\"choose a number\": whole numbers from 0, each with its effect"):
    val koCost = Choose.number(Side.Yours, -1, 3)(n => Effect.KO(Target.AllMatching(CardFilter(Side.Opponents, Set(Kind.Character),
      List(Predicate.CostAtMost(n), Predicate.Not(Predicate.CostAtMost(n - 1)))))))
    koCost match
      case Effect.ChooseOne(_, options) => assertEquals(options.flatMap(_.number), List(0, 1, 2, 3)) // never negative (1-3-5)
      case other                        => fail(other.toString)
    val s0 = played(koCost, p2 = player(board = List(inPlay("p2a"), inPlay("p2b", card = counter2k))))
    val s = run(s0, Action.ChooseOption(2)) // cost 2: the vanilla (cost 2), not counter2k (cost 3)
    assertEquals(p2(s).board.map(_.instanceId.text), List("p2b"))

  // --- Both players (1-3-10) and choosing a player ---

  test("\"each player draws 1 card\": the turn player first (1-3-10)"):
    assertEquals(events(midGame(p1 = player(hand = List(onPlay(Effect.By(Side.Either, Effect.Draw(1)))))), Action.PlayCharacter("EFF"))
                   .collect { case d: CardsDrawn => d }, List(CardsDrawn(P1, 1), CardsDrawn(P2, 1)))
    // the same card played by P2 in their turn: P2 first, whoever controls it
    val s = midGame(p2 = player(hand = List(onPlay(Effect.By(Side.Either, Effect.Draw(1))))), turn = P2)
    assertEquals(events(s, Action.PlayCharacter("EFF")).collect { case d: CardsDrawn => d }, List(CardsDrawn(P2, 1), CardsDrawn(P1, 1)))

  test("the turn player first even when the other player controls the effect (1-3-10)"):
    // P2's [On Your Opponent's Attack] "each player draws 1 card", in P1's turn: P1 draws first
    val watcher = Character("WAT", "Watcher", Set(Color.Red), cost = 1, power = 1000,
                            abilities = List(Ability(Timing.OnOpponentsAttack, Effect.By(Side.Either, Effect.Draw(1)))))
    val s = midGame(p2 = player(board = List(inPlay("p2w", card = watcher))))
    assertEquals(events(s, Action.Attack(CardRef.Leader, CardRef.Leader)).collect { case d: CardsDrawn => d },
                 List(CardsDrawn(P1, 1), CardsDrawn(P2, 1)))

  test("\"each player trashes 1 card from their hand\": the turn player chooses first, then the other (1-3-4)"):
    val trash1 = Effect.By(Side.Either, Effect.Move(Zone.Hand, Destination.Trash, 1, upTo = false))
    val s0 = played(trash1, p1 = player(hand = List(vanilla, big)), p2 = player(hand = List(counter1k, counter2k)))
    assertEquals(s0.pending.map(_.decider), Some(P1))
    val s1 = run(s0, Action.Pick(1))
    assertEquals(s1.pending.map(_.decider), Some(P2))
    val s = run(s1, Action.Pick(0))
    assertEquals((p1(s).trash, p2(s).trash), (List(big), List(counter1k)))

  test("\"choose a player: that player draws 2\""):
    val s0 = played(Choose.player(Side.Yours, Effect.Draw(2)))
    assertEquals((p1(run(s0, Action.ChooseOption(0))).hand.size, p2(run(s0, Action.ChooseOption(1))).hand.size), (2, 2))

  test("card text"):
    def text(e: Effect) = optcg.driver.showEffect(e, "This Character")
    assertEquals(text(Choose.one(Side.Opponents, Effect.Draw(1), boost)),
                 "Your opponent chooses one: Draw 1 card. Or: Your Leader gains +1000 power during this turn.")
    assertEquals(text(Choose.number(Side.Yours, 0, 1)(n => Effect.Draw(n))), "Choose a number from 0 to 1: 0: Draw 0 cards. / 1: Draw 1 card.")
    assertEquals(text(Effect.By(Side.Either, Effect.Draw(1))), "Each player, the turn player first: Draw 1 card.")

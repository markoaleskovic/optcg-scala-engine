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
      assertEquals((v.players(P1).deck, v.players(P1).life), (Cards.Hidden(20), List.fill(4)(None)))
      assertEquals((v.players(P2).deck, v.players(P2).life), (Cards.Hidden(25), List.fill(3)(None)))

  test("open areas are the same for both players (3-1-5)"):
    for viewer <- PlayerId.values; id <- PlayerId.values do
      val (side, p) = (viewFor(game, viewer).players(id), game.players(id))
      assertEquals((side.leader, side.board, side.trash, side.stage, side.don, side.activeDon, side.resolving),
                   (p.leader, p.board, p.trash, p.stage, p.don, p.activeDon, p.resolving))
    assertEquals(viewFor(game, P1).players(P2).trash, List(big))

  test("legal: the acting player's legal actions; for the other, only conceding (1-2-3)"):
    assertEquals(viewFor(game, P1).legal, legalActions(game))
    assert(viewFor(game, P1).legal.contains(Action.Concede(P1)))
    assertEquals(viewFor(game, P2).legal, List(Action.Concede(P2)))
    assertEquals(viewFor(game, P2).acting, P1)

  test("in a battle the defender acts: their view has the counters"):
    val s = run(game, Action.Attack(CardRef.Leader, CardRef.Leader))
    assertEquals(viewFor(s, P2).legal, legalActions(s))
    assert(viewFor(s, P2).legal.contains(Action.Counter("K2", CardRef.Leader)))
    assertEquals(viewFor(s, P1).legal, List(Action.Concede(P1)))
    assertEquals(viewFor(s, P1).battle, s.battle)

  test("during setup: who chooses is open, and only they get the choice"):
    val fresh = freshGame()
    val chooser = actingPlayer(fresh)
    assertEquals(viewFor(fresh, chooser).pregame, fresh.pregame)
    assertEquals(viewFor(fresh, chooser).legal, List(Action.GoFirst, Action.GoSecond, Action.Concede(chooser)))
    assertEquals(viewFor(fresh, opponent(chooser)).legal, List(Action.Concede(opponent(chooser))))

  test("the seed isn't in the view: two games that differ only in it look the same"):
    assertEquals(viewFor(game.copy(seed = 1L), P1), viewFor(game.copy(seed = 2L), P1))

  test("the opponent's hidden cards don't matter, only how many there are"):
    val other = game.copy(players = game.players.updated(P2, game.players(P2).copy(
      hand = List(big), deck = List.fill(25)(counter1k), life = List.fill(3)(InLife(big)))))
    assertEquals(viewFor(other, P1), viewFor(game, P1))
    assertNotEquals(viewFor(other, P2), viewFor(game, P2)) // P2 sees their own hand changed

  test("open game facts are in the view: turn, phase, result, modifiers, [Once Per Turn] uses"):
    val key = OnceKey(P2, CardRef.Leader, 0)
    val mod = Modifier(P1, CardRef.Leader, Change.Power(1000), Expiry.EndOfTurn(3))
    val s = game.copy(usedOnce = Set(key), modifiers = List(mod))
    val v = viewFor(s, P1)
    assertEquals((v.viewer, v.turn, v.phase, v.turnCount, v.result), (P1, s.turn, s.phase, s.turnCount, s.result))
    assertEquals((v.modifiers, v.usedOnce, v.queue), (List(mod), Set(key), Nil))

  // --- Questions: open to the decider; the other player sees only counts when cards are secret ---

  // P1 plays a card whose [On Play] is `effect`
  def onPlay(effect: Effect, p1: Player = player(), p2: Player = player()): GameState =
    val card = Character("EFF", "Effect", Set(Color.Red), cost = 1, power = 2000, abilities = List(Ability(Timing.OnPlay, effect)))
    run(midGame(p1 = p1.copy(hand = card :: p1.hand), p2 = p2), Action.PlayCharacter("EFF"))

  def views(s: GameState): (Option[PendingView], Option[PendingView]) =
    (viewFor(s, P1).pending, viewFor(s, P2).pending)

  test("no question: no pending in either view"):
    assertEquals(views(game), (None, None))

  test("a search: the decider sees the cards, the other player only how many (11-3-1)"):
    val deck = List(counter1k, big, vanilla, counter2k)
    val s = onPlay(Effect.LookAtTop(3, Take(1), Placement.Bottom), p1 = player().copy(deck = deck))
    assertEquals(views(s), (s.pending.map(PendingView.Open(_)), Some(PendingView.Secret(P1, SecretQuestion.Search(3)))))

  test("placing cards on the deck: which ones and their order are hidden (3-1-8)"):
    val s = run(onPlay(Effect.LookAtTop(3, Take(1), Placement.Bottom), p1 = player().copy(deck = List(counter1k, big, vanilla))),
                Action.Pick(0))
    assertEquals(viewFor(s, P2).pending, Some(PendingView.Secret(P1, SecretQuestion.PlaceCards(2, Placement.Bottom))))
    assertEquals(viewFor(s, P1).pending, s.pending.map(PendingView.Open(_)))

  test("choosing from a hand is secret; choosing from the trash is open (3-4-3, 3-5)"):
    val fromHand = onPlay(Effect.Move(Zone.Hand, Destination.Trash, 1, upTo = false), p1 = player(hand = List(vanilla, big)))
    assertEquals(viewFor(fromHand, P2).pending,
                 Some(PendingView.Secret(P1, SecretQuestion.ChooseCards(Zone.Hand, 2, Destination.Trash))))
    assertEquals(viewFor(fromHand, P1).pending, fromHand.pending.map(PendingView.Open(_)))
    val fromTrash = onPlay(Effect.Move(Zone.Trash, Destination.Hand, 1, upTo = false), p1 = player().copy(trash = List(vanilla, big)))
    assertEquals(views(fromTrash), (fromTrash.pending.map(PendingView.Open(_)), fromTrash.pending.map(PendingView.Open(_))))

  test("a trash-from-hand cost is secret too"):
    val drawer = Character("DRW", "Drawer", Set(Color.Red), cost = 1, power = 1000,
                           abilities = List(Ability(Timing.ActivateMain, Effect.Draw(1), cost = List(Cost.TrashFromHand(1)))))
    val s = run(midGame(p1 = player(hand = List(vanilla, big), board = List(inPlay("p1d", card = drawer)))),
                Action.Activate(CardRef.Char("p1d"), 0))
    assertEquals(viewFor(s, P2).pending,
                 Some(PendingView.Secret(P1, SecretQuestion.ChooseCards(Zone.Hand, 2, Destination.Trash))))

  test("a life card looks the same to the attacker with or without a [Trigger] (C10)"):
    val trig = Character("TR", "Lucky", Set(Color.Red), cost = 1, power = 1000, trigger = Some(Effect.Draw(1)))
    def hitOn(top: Card) = run(midGame(p1 = player(leaderDon = 1), p2 = player().withLife(List(top, vanilla))),
                               Action.Attack(CardRef.Leader, CardRef.Leader), Action.NoCounter)
    val (withTrigger, without) = (hitOn(trig), hitOn(vanilla))
    assertEquals(viewFor(withTrigger, P1).pending, Some(PendingView.Secret(P2, SecretQuestion.LifeCard(0))))
    assertEquals(viewFor(withTrigger, P1), viewFor(without, P1))
    assertEquals(viewFor(withTrigger, P2).pending, withTrigger.pending.map(PendingView.Open(_)))
    assertNotEquals(viewFor(withTrigger, P2).legal, viewFor(without, P2).legal) // only the decider sees the difference

  test("playing from the hand on a full board: the card being played is open, the ones still to play aren't"):
    val cheap = Character("CH", "Cheap", Set(Color.Red), cost = 2, power = 3000)
    val board = List.tabulate(4)(i => inPlay(s"p1$i")) // + the effect card = 5: full
    val s0 = onPlay(Effect.Move(Zone.Hand, Destination.Field(rested = false), 2, upTo = true), p1 = player(hand = List(cheap, cheap, big), board = board))
    val s = run(s0, Action.Pick(0), Action.Pick(1))
    s.pending.map(_.question) match
      case Some(q: Question.ChooseTrashToPlay) =>
        assertEquals(viewFor(s, P2).pending,
                     Some(PendingView.Secret(P1, SecretQuestion.ChooseTrashToPlay(cheap, q.candidates, stillToPlay = 1))))
      case other => fail(s"expected the full-board question, got $other")

  test("choosing targets and \"you may\" are open to both"):
    val koChoice = Effect.KO(Target.Choose(CardFilter(Side.Opponents, Set(Kind.Character)), 1, upTo = true))
    val targets = onPlay(koChoice, p2 = player(board = List(inPlay("p2a"), inPlay("p2b"))))
    assertEquals(views(targets), (targets.pending.map(PendingView.Open(_)), targets.pending.map(PendingView.Open(_))))
    val may = onPlay(Effect.May(Effect.Draw(1)))
    assertEquals(viewFor(may, P2).pending, may.pending.map(PendingView.Open(_)))

  // --- No question skipped because of secret cards (3b): the other player can't tell the difference ---

  val navy = Character("NV", "Navy", Set(Color.Red), cost = 1, power = 1000, types = List(CardType.Navy))
  val navyOnly = List(Predicate.HasType(CardType.Navy))

  test("a search looks the same to the other player whether any card matches"):
    def searched(deck: List[Card]) = onPlay(Effect.LookAtTop(3, Take(1, navyOnly), Placement.Bottom), p1 = player().copy(deck = deck))
    val (hit, miss) = (searched(List(navy, vanilla, big, vanilla)), searched(List(big, vanilla, big, vanilla)))
    assertEquals(viewFor(hit, P2), viewFor(miss, P2))
    assertEquals(viewFor(hit, P2).pending, Some(PendingView.Secret(P1, SecretQuestion.Search(3))))

  test("placing identical cards looks the same as placing different ones"):
    def placing(deck: List[Card]) = run(onPlay(Effect.LookAtTop(2, Take(0), Placement.Bottom), p1 = player().copy(deck = deck)), Action.DoneSelecting)
    assertEquals(viewFor(placing(List(vanilla, vanilla, big)), P2), viewFor(placing(List(vanilla, big, big)), P2))

  test("choosing from a hand looks the same whether a card matches, or the matches are copies"):
    def chose(hand: List[Card]) = onPlay(Effect.Move(Zone.Hand, Destination.Trash, 1, upTo = false, where = navyOnly), p1 = player(hand = hand))
    val views2 = List(List(vanilla, big), List(navy, big), List(navy, navy)).map(h => viewFor(chose(h), P2))
    assertEquals(views2.distinct.size, 1)
    assertEquals(views2.head.pending, Some(PendingView.Secret(P1, SecretQuestion.ChooseCards(Zone.Hand, 2, Destination.Trash))))

  test("\"you may [trash a matching card]\" looks the same whether the hand can pay"):
    def offered(hand: List[Card]) =
      val card = Character("EFF", "Effect", Set(Color.Red), cost = 1, power = 2000,
                           abilities = List(Ability(Timing.OnPlay, Effect.Draw(1), Nil, List(Cost.TrashFromHand(1, navyOnly)))))
      run(midGame(p1 = player(hand = card :: hand)), Action.PlayCharacter("EFF"))
    val (can, cant) = (offered(List(navy)), offered(List(vanilla)))
    assertEquals(viewFor(can, P2), viewFor(cant, P2))
    assertEquals((viewFor(can, P1).legal, viewFor(cant, P1).legal),
                 (List(Action.Yes, Action.No, Action.Concede(P1)), List(Action.No, Action.Concede(P1))))

  test("power is in the view, as the engine calculates it, the same for both players"):
    val s = game.copy(modifiers = List(Modifier(P1, CardRef.Char("p1a"), Change.Power(2000), Expiry.EndOfTurn(3))))
    for viewer <- PlayerId.values do
      val power = viewFor(s, viewer).players(P1).power
      assertEquals(power, Map(CardRef.Leader -> powerOf(s, P1, CardRef.Leader).get, CardRef.Char("p1a") -> 5000))

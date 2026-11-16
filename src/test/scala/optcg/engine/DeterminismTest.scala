package optcg.engine

import optcg.model.*

// Whole games played by a random (but seeded) player: checks determinism and
// invariants that must hold after every single step.
class DeterminismTest extends EngineSuite:

  def cardCount(p: Player): Int =
    p.hand.size + p.deck.size + p.life.size + p.board.size + p.trash.size + p.stage.size + p.resolving.size

  test("same seeds and same choices give the same game"):
    val a = randomPlayout(gameSeed = 1L, agentSeed = 99L)
    val b = randomPlayout(gameSeed = 1L, agentSeed = 99L)
    assertEquals(a.actions, b.actions)
    assertEquals(a.finalState, b.finalState)

  test("replaying the recorded actions reproduces the final state"):
    val played = randomPlayout(gameSeed = 3L, agentSeed = 4L)
    assertEquals(run(freshGame(3L), played.actions*), played.finalState)

  test("different seeds lead to different games"):
    assertNotEquals(
      randomPlayout(gameSeed = 1L, agentSeed = 1L).finalState,
      randomPlayout(gameSeed = 2L, agentSeed = 1L).finalState
    )

  test("random games always finish and never break the invariants"):
    for seed <- 1L to 20L do
      val played = randomPlayout(gameSeed = seed, agentSeed = seed * 31)
      assert(isOver(played.finalState), s"seed $seed did not finish in time")
      for s <- played.states; id <- PlayerId.values do
        val p = s.players(id)
        val where = s"seed $seed, turn ${s.turnCount}, $id"
        assertEquals(cardCount(p), 50, where)
        assert(p.board.size <= 5, where)
        assert(0 <= p.activeDon && p.activeDon <= p.don && p.don <= p.leader.card.maxDon, where)
        assert(restedInCost(p) >= 0, s"$where: more DON!! active or given than on the field")
        assertEquals(legalActions(s).isEmpty, isOver(s), where)
      for s <- played.states do
        val where = s"seed $seed, turn ${s.turnCount}"
        if s.pending.isEmpty then
          // with no decision pending: a running game waits in the Main Phase, every triggered
          // ability has resolved, and no battle sits in an internal step
          assert(isOver(s) || s.pregame.isDefined || s.phase == Phase.Main, where)
          assertEquals(s.queue, Nil, where)
          assert(!s.battle.exists(b => b.step == BattleStep.Attack || b.step == BattleStep.EndOfBlock || b.step == BattleStep.EndOfBattle), where)
          // a [Trigger] card is only in no area while its [Trigger] waits for a decision (10-1-5-3)
          assert(isOver(s) || s.players.values.forall(_.resolving.isEmpty), where)
        else
          // a pending decision belongs to the player who must act, and only answers are legal
          assertEquals(s.pending.map(_.decider), Some(actingPlayer(s)), where)
        // battle-length modifiers only exist during a battle (7-1-5)
        assert(s.battle.isDefined || !s.modifiers.exists(_.until == Expiry.EndOfBattle), where)
        // no modifier points at a card that has left the field (3-1-6), a Stage included
        assert(s.modifiers.forall(m => findInPlay(s.players(m.owner), m.target).isDefined), where)
        // nothing lasts past its end: a turn-length effect is gone once that turn is over
        assert(s.modifiers.forall(m => m.until match
          case Expiry.EndOfTurn(t)   => t >= s.turnCount
          case Expiry.StartOfTurn(t) => t > s.turnCount || s.phase == Phase.Refresh
          case Expiry.EndOfBattle    => true), where)
        // DON!! given to cards are part of the player's DON!!, and a Stage never has any (6-5-5-1)
        for id <- PlayerId.values do assert(s.players(id).stage.forall(_.attachedDon == 0), where)
        // the loop rule's list only holds this turn's decisions
        assert(s.loops.forall(l => l.from.turnCount == s.turnCount), where)

  // --- C8: legalActions and step must agree in both directions ---
  // legal ⇒ accepted: randomPlayout checks it for the action the agent picks; this checks every legal
  // action in every state (a counter for a card that had left was once listed and then refused).
  // The mixed deck, with a [Counter] Event that takes the defender's own Characters off the field in
  // the middle of a battle: the attacked card can be gone while the Counter Step goes on (7-1-3-1-3)
  val vanishDeck: Deck = mixedDeck.copy(cards = mixedDeck.cards.map {
    case e: Event if e.id == "E4" => e.copy(abilities = List(Ability(Timing.Counter,
      Effect.ReturnToHand(Target.AllMatching(CardFilter(Side.Yours, Set(Kind.Character)))))))
    case other => other
  })

  test("step accepts every legal action, in every state"):
    var checked, targetGone = 0
    for (deck, seeds) <- List(mixedDeck -> (1L to 8L), vanishDeck -> (1L to 8L)); seed <- seeds do
      val played = randomPlayout(gameSeed = seed, agentSeed = seed * 13, deck = deck)
      for s <- played.states do
        if s.battle.exists(b => findInPlay(s.players(opponent(s.turn)), b.target).isEmpty) && s.pending.isEmpty then targetGone += 1
        for player <- PlayerId.values; a <- legalActionsFor(s, player) do
          checked += 1
          step(s, a) match
            case Right(_) => ()
            case Left(e)  => fail(s"$a is legal but step refused it with $e (seed $seed, turn ${s.turnCount}, battle ${s.battle})")
    assert(checked > 10000, s"only $checked legal actions checked")
    assert(targetGone > 0, "no Counter Step went on after the attacked card left")

  // The test below checks illegal ⇒ rejected.

  val ghost = "ghost" // an id that never exists

  // Every action shape, built from the ids that exist in this state (both players,
  // every zone) plus ids that don't. Much wider than what's legal, on purpose.
  // When a new Action case is added, add it here too: the coverage check below
  // fails as soon as random games produce a legal action this list doesn't contain.
  // Every action some player may take now: the acting player's legalActions, and conceding for the
  // other one (1-2-3)
  def anyoneMay(s: GameState): Set[Action] = PlayerId.values.toList.flatMap(legalActionsFor(s, _)).toSet

  def candidateActions(s: GameState): List[Action] =
    val players  = PlayerId.values.toList.map(s.players)
    val cardIds  = players.flatMap(p => p.hand ++ p.deck ++ p.lifeCards ++ p.trash).map(_.id).distinct :+ ghost
    val handIds  = players.flatMap(_.hand).map(_.id).distinct :+ ghost
    val instIds  = players.flatMap(_.board).map(_.instanceId.text) :+ ghost
    // Stage refs too, so attacks, DON!!, counters and selections aimed at a Stage are tried (and must be refused)
    val stageIds = players.flatMap(_.stage).map(_.instanceId.text) :+ ghost
    val refs     = CardRef.Leader :: instIds.map(CardRef.Char(_)) ++ stageIds.map(CardRef.Stage(_))
    PlayerId.values.toList.map(Action.Concede(_)) ++
    List(Action.EndTurn, Action.NoBlock, Action.NoCounter, Action.GoFirst, Action.GoSecond, Action.Mulligan, Action.KeepHand,
         Action.Yes, Action.No, Action.DoneSelecting) ++
      // ResolveFirst indexes into the triggers to order: up to one past how many there are in this state
      (-1 to s.pending.collect { case Pending(_, Question.OrderTriggers(o), _) => o.size }.getOrElse(1)).toList
        .map(Action.ResolveFirst(_)) ++
      // Pick indexes into a hand, trash or looked-at cards: up to one past the largest zone in this state
      (-1 to players.map(p => p.hand.size max p.trash.size max p.deck.size).max).toList.map(Action.Pick(_)) ++
      (-1 to 6).toList.map(Action.PlaceNext(_)) ++
      (-1 to 10).toList.map(Action.ChooseOption(_)) ++
      (for i <- (-1 to 6).toList; onTop <- List(true, false) yield Action.PlaceLife(i, onTop)) ++
      (List(DonSource.CostActive, DonSource.CostRested) ++ refs.map(DonSource.Given(_))).map(Action.ReturnDon(_)) ++
      (for r <- refs; i <- -1 to 3 yield Action.Activate(r, i)) ++
      (for owner <- PlayerId.values.toList; r <- refs yield Action.Select(owner, r)) ++
      instIds.map(Action.Block(_)) ++
      (for id <- cardIds; r <- None :: instIds.map(i => Some(InstanceId(i))) yield Action.PlayCharacter(id, r)) ++
      (for a <- refs; t <- refs yield Action.Attack(a, t)) ++
      refs.map(Action.AttachDon(_)) ++
      (for id <- handIds; t <- refs yield Action.Counter(id, t)) ++
      cardIds.map(Action.ActivateEvent(_)) ++ cardIds.map(Action.PlayStage(_))

  test("step rejects every action no player may take (legalActionsFor)"):
    for seed <- 1L to 10L do
      val played = randomPlayout(gameSeed = seed, agentSeed = seed * 17)
      for s <- played.states do
        val legal = anyoneMay(s)
        val candidates = candidateActions(s)
        val where = s"seed $seed, turn ${s.turnCount}, pregame ${s.pregame}, battle ${s.battle}"
        // coverage: the generator must reach at least everything that's legal
        val missed = legal -- candidates.toSet
        assert(missed.isEmpty, s"candidateActions misses legal actions $missed at $where")
        for a <- candidates if !legal.contains(a) do
          step(s, a) match
            case Left(_)  => ()
            case Right(_) => fail(s"$a is not in legalActions but step accepted it at $where")

  // The events must be complete enough to follow the game without reading the state:
  // after setup, every change to deck size, life and DON!! is reported by an event.
  test("events account for every change to deck, life and DON!!"):
    for seed <- 1L to 10L do
      val played = randomPlayout(gameSeed = seed, agentSeed = seed * 7)
      played.actions.zip(played.states).foreach { (action, before) =>
        if before.pregame.isEmpty then // setup moves cards around without events (hands, mulligans, life)
          val o = stepWithEvents(before, action).fold(e => fail(e.toString), identity)
          for id <- PlayerId.values do
            val (b, a) = (before.players(id), o.state.players(id))
            val where = s"seed $seed, turn ${before.turnCount}, $id, $action"
            // the deck only shrinks by draws, searches (revealed to hand) and trashing from it,
            // and only grows by cards moved to its bottom
            val drawn = o.events.collect {
              case GameEvent.CardsDrawn(`id`, n)       => n
              case GameEvent.RevealedToHand(`id`, cs)  => cs.size
              case GameEvent.TrashedFromDeck(`id`, cs) => cs.size
              case GameEvent.CardsMoved(`id`, cs, Zone.DeckTop, _)           => cs.size
              case GameEvent.CardsMoved(`id`, cs, _, Destination.DeckBottom) => -cs.size
              case GameEvent.MovedFromField(`id`, _, Destination.DeckBottom, _) => -1
            }.sum
            val lifeLost = o.events.collect {
              case GameEvent.LeaderDamaged(`id`, n, _) => n
              case GameEvent.TriggerRevealed(`id`, _)  => 1 // leaves the life area for no area
              case GameEvent.CardsMoved(`id`, cs, Zone.Life, _)               => cs.size
              case GameEvent.CardsMoved(`id`, cs, _, Destination.LifeTop(_))  => -cs.size
              case GameEvent.MovedFromField(`id`, _, Destination.LifeTop(_), _) => -1
            }.sum
            val donAdded = o.events.collect {
              case GameEvent.DonAdded(`id`, n, _) => n
              case GameEvent.DonReturned(`id`, _) => -1
            }.sum
            assertEquals(b.deck.size - a.deck.size, drawn, where)
            assertEquals(b.life.size - a.life.size, lifeLost, where)
            assertEquals(a.don - b.don, donAdded, where)
      }

  // A deck that floods the board: cheap characters whose [On Play] plays more characters from the
  // hand or trash. Random games with it reach full-board plays (3-7-6-1), which the mixed deck
  // almost never does.
  val swarmDeck: Deck =
    def playMore(from: Zone) = Ability(Timing.OnPlay, Effect.Move(from, Destination.Field(rested = from == Zone.Trash), 1,
      upTo = true, List(Predicate.CostAtMost(2))))
    val pool = List.tabulate(13) { i =>
      Character(f"S$i%02d", s"Swarm $i", Set(Color.Red), cost = 1 + i % 2, power = 1000 + 1000 * (i % 3),
                counter = if i % 3 == 0 then 1000 else 0,
                abilities = if i % 3 == 0 then Nil else List(playMore(if i % 3 == 1 then Zone.Hand else Zone.Trash)))
    }
    Deck(leader, pool.flatMap(c => List.fill(4)(c)).take(50))

  test("a board-flooding deck reaches full-board plays and keeps every rule"):
    var fullBoardQuestions = 0
    for seed <- 1L to 10L do
      val played = randomPlayout(gameSeed = seed, agentSeed = seed * 41, deck = swarmDeck)
      for s <- played.states do
        val where = s"swarm seed $seed, turn ${s.turnCount}"
        for id <- PlayerId.values do
          assertEquals(cardCount(s.players(id)), 50, where)
          assert(s.players(id).board.size <= 5, where)
        assertEquals(legalActions(s).isEmpty, isOver(s), where)
        if s.pending.exists(_.question.isInstanceOf[Question.ChooseTrashToPlay]) then
          fullBoardQuestions += 1
          val legal = anyoneMay(s)
          for a <- candidateActions(s) if !legal.contains(a) do
            assert(step(s, a).isLeft, s"$a is not legal but was accepted at $where")
    assert(fullBoardQuestions > 0, "the swarm deck never reached a full-board play")

  test("a Leader with \"At the start of the game\" effects: setup asks, shuffles and deals, and every rule holds"):
    val startLeader = leader.copy(abilities = List(Ability(Timing.StartOfGame, Effect.May(Effect.TrashFromTop(2))),
                                                   Ability(Timing.StartOfGame, Effect.AddDon(1, rested = true))))
    var asked = 0
    for seed <- 1L to 10L do
      val played = randomPlayout(gameSeed = seed, agentSeed = seed * 29, deck = mixedDeck.copy(leader = startLeader))
      for s <- played.states do
        val where = s"start seed $seed, turn ${s.turnCount}, pregame ${s.pregame}"
        for id <- PlayerId.values do assertEquals(cardCount(s.players(id)), 50, where)
        if s.pregame.exists(_.isInstanceOf[Pregame.StartOfGame]) then
          asked += 1
          val legal = anyoneMay(s)
          for a <- candidateActions(s) if !legal.contains(a) do assert(step(s, a).isLeft, s"$a is not legal but was accepted at $where")
    assert(asked > 0, "no game stopped for an \"At the start of the game\" question")

  // Every card has a [Trigger] (a K.O. with a choice, so a question can come up while a card is in no
  // area, or "Play this card", which can meet a full board) and every Character has [Double Attack]. Random games with it reach a
  // second life card after a [Trigger] (8-6-2-1), which the mixed deck almost never does.
  val triggerDeck: Deck =
    val pool = List.tabulate(13) { i =>
      Character(f"D$i%02d", s"Double $i", Set(Color.Red), cost = 1 + i % 3, power = 5000 + 1000 * (i % 3),
                keywords = Set(Keyword.DoubleAttack),
                trigger = Some(i % 3 match
                  case 0 => Effect.Draw(1)
                  case 1 => Effect.KO(Target.Choose(CardFilter(Side.Opponents, Set(Kind.Character)), 1, upTo = true))
                  case _ => Effect.PlayThis))
    }
    Deck(leader, pool.flatMap(c => List.fill(4)(c)).take(50))

  test("a deck of [Trigger]s and [Double Attack] reaches paused damage and keeps every rule"):
    var resumed = 0
    for seed <- 1L to 10L do
      val played = randomPlayout(gameSeed = seed, agentSeed = seed * 43, deck = triggerDeck)
      for s <- played.states do
        val where = s"trigger seed $seed, turn ${s.turnCount}"
        for id <- PlayerId.values do assertEquals(cardCount(s.players(id)), 50, where)
        assertEquals(legalActions(s).isEmpty, isOver(s), where)
        if s.pending.isEmpty then assert(isOver(s) || s.players.values.forall(_.resolving.isEmpty), where)
        s.pending match
          case Some(Pending(_, Question.LifeCard(_, more), _)) if more > 0 =>
            resumed += 1
            val legal = anyoneMay(s)
            for a <- candidateActions(s) if !legal.contains(a) do
              assert(step(s, a).isLeft, s"$a is not legal but was accepted at $where")
          case _ =>
    assert(resumed > 0, "the trigger deck never paused damage with more to come")

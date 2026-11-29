package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}

// Shared fixtures and helpers for every engine test suite
abstract class EngineSuite extends munit.FunSuite:
  // Tests name cards in play with plain text ("p2a"): turned into an InstanceId where one is expected
  given Conversion[String, InstanceId] = InstanceId(_)

  val leader    = Leader("LDR", "Test Leader", Set(Color.Red), life = 5, power = 5000, types = List(CardType.Navy))
  val vanilla   = Character("VAN", "Vanilla", Set(Color.Red), cost = 2, power = 3000)
  val counter1k = Character("K1", "Counter 1000", Set(Color.Red), cost = 1, power = 2000, counter = 1000)
  val counter2k = Character("K2", "Counter 2000", Set(Color.Red), cost = 3, power = 4000, counter = 2000)
  val big       = Character("BIG", "Big", Set(Color.Red), cost = 5, power = 7000)

  // A legal 50-card deck (see mixedDeck): 13 Characters and 4 Events.
  // A few carry keywords or abilities, so the random playouts exercise them too.
  val poolAbilities: Map[Int, List[Ability]] =
    Map(
      0  -> List(Ability(Timing.ActivateMain, Effect.Draw(1), Nil, List(Cost.RestDon(1)), oncePerTurn = true),
                 Ability(Timing.EndOfYourTurn, Effect.Draw(1), List(Condition.DonAtLeast(1))),
                 Ability(Timing.EndOfYourTurn, Effect.Rest(Target.Choose(
                   CardFilter(Side.Opponents, Set(Kind.Leader, Kind.Character, Kind.Stage)), 1, upTo = true))),
                 Ability(Timing.EndOfYourTurn, Effect.May(Effect.KO(Target.Choose(
                   CardFilter(Side.Yours, Set(Kind.Character)), 1, upTo = false)))),
                 Ability(Timing.OnPlay, Effect.CostMod(Target.Choose(CardFilter(Side.Opponents, Set(Kind.Character)), 1, upTo = true),
                                                       -2, Duration.ThroughOpponentsNextTurn))),
      // T12 can rest itself and set itself active again: a loop its player can stop (11-1-1-2)
      12 -> List(Ability(Timing.ActivateMain, Effect.SetActive(Target.This), Nil, List(Cost.RestThis)),
                 Ability(Timing.ActivateMain, Effect.Move(Zone.Trash, Destination.Hand, 1, upTo = true), Nil,
                   List(Cost.DonMinus(1))),
                 Ability(Timing.EndOfOpponentsTurn, Effect.May(Effect.PowerMod(Target.YourLeader, 1000, Duration.ThisTurn))),
                 Ability(Timing.EndOfOpponentsTurn, Effect.Move(Zone.Trash, Destination.Hand, 1, upTo = true,
                   List(Predicate.OfCategory(Category.Character), Predicate.Not(Predicate.NoBaseEffect)))),
                 Ability(Timing.EndOfOpponentsTurn, Effect.Move(Zone.Hand, Destination.DeckBottom, 1, upTo = true)),
                 Ability(Timing.OnPlay, Effect.ReturnToHand(Target.Choose(CardFilter(Side.Opponents, Set(Kind.Stage)), 1, upTo = true))),
                 Ability(Timing.StartOfOpponentsTurn, Effect.May(Effect.PowerMod(Target.This, 1000, Duration.ThisTurn))),
                 Ability(Timing.WhenAttacking, Effect.PowerPerCount(Target.This, Count.HandCards(Side.Yours), 1000, 2, Duration.ThisBattle)),
                 Ability(Timing.OnPlay, Effect.DealDamage(Side.Opponents, 1), oncePerTurn = true)),
      2  -> List(Ability(Timing.OnPlay, Effect.Move(Zone.Hand, Destination.Trash, 1, upTo = false)),
                 Ability(Timing.OnPlay, Effect.All(List(Effect.Draw(1), Effect.PowerMod(Target.This, 1000, Duration.ThisTurn))),
                         List(Condition.YourTurn)),
                 Ability(Timing.OnPlay, Effect.All(List(Effect.Draw(2, upTo = true), Effect.ShuffleDeck))),
                 Ability(Timing.StartOfYourTurn, Effect.PowerMod(Target.YourLeader, 1000, Duration.ThisTurn))),
      1  -> List(Ability(Timing.OnBlock, Effect.May(Effect.PowerMod(Target.This, 1000, Duration.ThisBattle)), oncePerTurn = true),
                 Ability(Timing.OnPlay, Effect.LookAtLife(Side.Opponents, 2)),
                 Ability(Timing.OnOpponentsAttack, Effect.PowerMod(Target.YourLeader, 1000, Duration.ThisBattle), oncePerTurn = true)),
      3  -> List(Ability(Timing.OnPlay, Effect.Draw(1), Nil, List(Cost.RestThis)),
                 Ability(Timing.EndOfThisBattle, Effect.SetActive(Target.This), oncePerTurn = true),
                 Ability(Timing.OnPlay, Choose.one(Side.Opponents, Effect.Draw(1), Effect.PowerMod(Target.This, 2000, Duration.ThisTurn))),
                 Ability(Timing.WhenAttacking, Effect.PowerMod(
              Target.Choose(CardFilter(Side.Yours, Set(Kind.Leader, Kind.Character)), 1, upTo = false), 1000, Duration.ThisBattle))),
      4  -> List(Ability(Timing.OnPlay, Effect.LookAtTop(5, Take(1, List(Predicate.OfCategory(Category.Character),
                   Predicate.Not(Predicate.Named("Test 4")), Predicate.Not(Predicate.CardNumber("T00")))), Placement.Bottom)),
                 Ability(Timing.OnPlay, Effect.KO(Target.Choose(
                   CardFilter(Side.Opponents, Set(Kind.Character), List(Predicate.CostAtMost(2))), 1, upTo = true))),
                 Ability(Timing.OnPlay, Effect.SetDonActive(1, upTo = true)),
                 Ability(Timing.OnPlay, Effect.Move(Zone.DeckTop, Destination.LifeTop(faceUp = true), 1, upTo = true))),
      9  -> List(Ability(Timing.OnPlay, Effect.Move(Zone.Hand, Destination.Trash, 1, upTo = false, whose = Side.Opponents)),
                 Ability(Timing.OnPlay, Effect.PowerMod(
              Target.Choose(CardFilter(Side.Opponents, Set(Kind.Character), List(Predicate.CostAtMost(3), Predicate.Not(Predicate.Multicolor))),
                            2, upTo = true), -2000, Duration.ThisTurn)),
                 Ability(Timing.OnPlay, Effect.Forbid(Target.Choose(CardFilter(Side.Opponents, Set(Kind.Character)), 1, upTo = true),
                                                      Restriction.Attack, Duration.UntilYourNextTurn))),
      5  -> List(Ability(Timing.ActivateMain, Effect.PowerMod(Target.Choose(CardFilter(Side.Opponents), 1, upTo = true),
                   -1000, Duration.ThisTurn), Nil, List(Cost.RestThis)),
                 Ability(Timing.OnKO, Effect.May(Effect.Draw(1))),
                 Ability(Timing.OnKO, Effect.LookAtTop(3, Take(0), Placement.Top)),
                 Ability(Timing.OnKO, Effect.By(Side.Either, Effect.Draw(1))),
                 Ability(Timing.OnPlay, Effect.Gain(Target.This, Keyword.Blocker, Duration.ThroughOpponentsNextTurn))),
      6  -> List(Ability(Timing.OnPlay, Effect.Draw(2), Nil, List(Cost.TrashFromHand(1))),
                 Ability(Timing.OnPlay, Effect.Move(Zone.Life, Destination.Trash, 1, upTo = true, whose = Side.Opponents)),
                 Ability(Timing.OnPlay, Effect.SetPowerToZero(Target.Choose(CardFilter(Side.Opponents, Set(Kind.Character)), 1, upTo = true),
                                                              Duration.ThisTurn)),
                 Ability(Timing.OnPlay, Effect.May(Effect.Draw(1))),
                 Ability(Timing.OnPlay, Effect.All(List(
                   Effect.If(List(Condition.LeaderMatches(List(Predicate.HasType(CardType.Navy)))),
                             Effect.PowerMod(Target.YourLeader, 1000, Duration.ThisTurn)),
                   Effect.If(List(Condition.LeaderMatches(List(Predicate.Named("Nobody")))), Effect.Draw(3)))))),
      8  -> List(Ability(Timing.OnKO, Effect.Move(Zone.Trash, Destination.Field(rested = true), 1, upTo = true,
                   List(Predicate.CostAtMost(2)))),
                 Ability(Timing.OnKO, Effect.PowerMod(Target.YourLeader, 1000, Duration.ThisTurn),
                         List(Condition.OpponentsTurn)),
                 Ability(Timing.OnKO, Effect.Draw(1),
                         List(Condition.CountAtLeast(CardFilter(Side.Opponents), 3))),
                 Ability(Timing.EndOfThisBattle, Effect.May(Effect.Draw(1))),
                 Ability(Timing.OnPlay, Choose.number(Side.Yours, 0, 3)(n => Effect.KO(Target.AllMatching(CardFilter(Side.Opponents,
                   Set(Kind.Character), List(Predicate.CostAtMost(n), Predicate.Not(Predicate.CostAtMost(n - 1))))))))),
      7  -> List(Ability(Timing.WhenAttacking, Effect.Draw(1), Nil, List(Cost.DonMinus(1))),
                 Ability(Timing.WhenAttacking, Effect.Later(Moment.EndOfThisTurn, Effect.ReturnToHand(Target.This)), oncePerTurn = true),
                 Ability(Timing.WhenAttacking, Effect.Forbid(Target.This, Restriction.BecomeActive, Duration.ThroughYourNextTurn)),
                 Ability(Timing.WhenAttacking, Effect.All(List(Effect.PowerMod(Target.This, 1000, Duration.ThisBattle),
                                                                  Effect.May(Effect.Draw(1))))),
                 Ability(Timing.WhenAttacking, Effect.ForbidPlayer(Side.Opponents,
                   PlayerCant.PlayCards(List(Predicate.OfCategory(Category.Character), Predicate.CostAtMost(2))),
                   Duration.ThroughOpponentsNextTurn), oncePerTurn = true),
                 Ability(Timing.WhenAttacking, Effect.ForbidPlayer(Side.Opponents,
                   PlayerCant.ActivateBlocker(List(Predicate.Not(Predicate.PowerAtMost(2000)))), Duration.ThisBattle)),
                 Ability(Timing.WhenAttacking, Effect.Negate(Target.Choose(CardFilter(Side.Opponents, Set(Kind.Character)), 1, upTo = true),
                                                             Negation.All, Duration.ThisTurn))),
      10 -> List(Ability(Timing.OnOpponentsAttack, Effect.PowerMod(Target.YourLeader, 2000, Duration.ThisBattle), Nil,
                   List(Cost.RestDon(1)), oncePerTurn = true),
                 Ability(Timing.OnPlay, Effect.Move(Zone.Hand, Destination.Field(rested = false), 1, upTo = true,
                   List(Predicate.CostAtMost(3)))),
                 Ability(Timing.OnOpponentsAttack, Effect.PowerMod(Target.YourLeader, 1000, Duration.ThisBattle)),
                 Ability(Timing.OnOpponentsAttack, Effect.ReturnToHand(Target.Choose(
                   CardFilter(Side.Opponents, Set(Kind.Character)), 1, upTo = true))),
                 Ability(Timing.OnPlay, Effect.RestDon(Side.Opponents, 1, upTo = true)),
                 Ability(Timing.OnPlay, Choose.player(Side.Yours, Effect.Move(Zone.Hand, Destination.Trash, 1, upTo = false)))),
      11 -> List(Ability(Timing.OnPlay, Effect.PowerMod(Target.Choose(
                   CardFilter(Side.Yours, Set(Kind.Leader, Kind.Character), List(Predicate.Other)), 1, upTo = true), 1000, Duration.ThisTurn)),
                 Ability(Timing.OnPlay, Effect.Rest(Target.Choose(
                   CardFilter(Side.Opponents, Set(Kind.Character), List(Predicate.HasKeyword(Keyword.Blocker))), 1, upTo = true))),
                 Ability(Timing.OnPlay, Effect.AddDon(1, rested = false, upTo = false)),
                 Ability(Timing.OnPlay, Effect.GiveDon(Target.Choose(CardFilter(Side.Yours, Set(Kind.Leader, Kind.Character)), 1, upTo = true),
                                                       2, upTo = true)),
                 Ability(Timing.OnBlock, Effect.PowerMod(Target.This, 2000, Duration.ThisBattle),
                         List(Condition.DonAtLeast(0))),
                 Ability(Timing.OnBlock, Effect.All(List(Effect.TrashFromTop(1),
                   Effect.LookAtTop(2, Take(1, List(Predicate.CostAtMost(2))), Placement.Trash)))))
    )
  val poolPermanents: Map[Int, List[Permanent]] =
    Map(
      3 -> List(Permanent(PermanentEffect.Power(Target.This, 1000), List(Condition.DonAtLeast(1))),
                Permanent(PermanentEffect.Cant(Target.This, Restriction.BeKOdByEffects))),
      1 -> List(Permanent(PermanentEffect.BasePower(Target.This, 5000), List(Condition.YourTurn)),
                Permanent(PermanentEffect.PowerPerCount(Target.This, Count.InPlay(CardFilter(Side.Yours, Set(Kind.Character),
                                                          List(Predicate.Other, Predicate.HasKeyword(Keyword.Blocker)))), 1000, 1),
                          List(Condition.DonAtLeast(1))),
                Permanent(PermanentEffect.Negate(Target.AllMatching(CardFilter(Side.Opponents, Set(Kind.Character), List(Predicate.CostAtMost(1)))),
                                                 Negation.OfTiming(Timing.OnPlay)))),
      2 -> List(Permanent(PermanentEffect.Replace(Replacement(Situation.KOd(Target.This, KOCause.Any), Instead.Pay(List(Cost.TrashFromHand(1))))))),
      12 -> List(Permanent(PermanentEffect.Replace(Replacement(Situation.RemovedByOpponent(Target.This), Instead.Pay(List(Cost.RestThis)))))),
      6 -> List(Permanent(PermanentEffect.Replace(Replacement(Situation.KOd(Target.This, KOCause.Battle), Instead.SendTo(Destination.DeckBottom),
                                                              optional = false)))),
      11 -> List(Permanent(PermanentEffect.Gains(Target.This, Keyword.Rush), List(Condition.DonAtLeast(1))),
                 Permanent(PermanentEffect.Cant(Target.This, Restriction.BeKOdInBattle), List(Condition.OpponentsTurn))),
      9 -> List(Permanent(PermanentEffect.Power(Target.YourLeader, 1000), List(Condition.OpponentsTurn)),
                Permanent(PermanentEffect.Power(Target.AllMatching(
                  CardFilter(Side.Opponents, Set(Kind.Character), List(Predicate.PowerAtMost(3000)))), -1000), List(Condition.YourTurn)),
                Permanent(PermanentEffect.ExtraCondition(Target.AllMatching(CardFilter(Side.Opponents, Set(Kind.Character))),
                                                         Timing.WhenAttacking, List(Condition.DonAtLeast(1)))),
                Permanent(PermanentEffect.ExtraCost(Target.AllMatching(CardFilter(Side.Opponents, Set(Kind.Leader, Kind.Character, Kind.Stage))),
                                                    Timing.ActivateMain, List(Cost.RestDon(1)))))
    )
  val poolKeywords: Map[Int, Set[Keyword]] =
    Map(1 -> Set(Keyword.Blocker), 3 -> Set(Keyword.Rush), 4 -> Set(Keyword.RushCharacter), 6 -> Set(Keyword.DoubleAttack),
        9 -> Set(Keyword.Banish), 11 -> Set(Keyword.Blocker), 12 -> Set(Keyword.Unblockable))
  // [Trigger]s (4f): a K.O. with a choice, draws, "+1000 during this battle", a DON!! (T06 also has
  // Double Attack, so its hits can reach a second [Trigger]), and "Play this card" (T01)
  val poolTriggers: Map[Int, Effect] =
    Map(2 -> Effect.KO(Target.Choose(CardFilter(Side.Opponents, Set(Kind.Character), List(Predicate.CostAtMost(3))), 1, upTo = true)),
        5 -> Effect.Draw(1),
        7 -> Effect.PowerMod(Target.YourLeader, 1000, Duration.ThisBattle),
        0 -> Effect.Draw(1),
        6 -> Effect.AddDon(1, rested = true),
        1 -> Effect.PlayThis)
  val deckPool: List[Character] = List.tabulate(13) { i =>
    Character(f"T$i%02d", s"Test $i", Set(Color.Red),
              cost = i % 5 + 1, power = 2000 + 1000 * (i % 5), counter = if i % 2 == 0 then 1000 else 0,
              keywords = poolKeywords.getOrElse(i, Set.empty), abilities = poolAbilities.getOrElse(i, Nil),
              permanents = poolPermanents.getOrElse(i, Nil), trigger = poolTriggers.get(i),
              // T05 is also named "Test 4" (2-1-3), so T04's search for cards other than [Test 4] skips it too
              identityText = if i == 5 then List(IdentityText.AlsoNamed("Test 4")) else Nil)
  }
  // Events (4f): [Main] a draw then a DON!! choice, an optional hand cost, a ① cost on a 0-cost Event;
  // E3 has both [Main] ("up to 2" DON!!, two questions) and [Counter]; E4 is a [Counter] with a target
  val poolEvents: List[Event] = List(
    Event("E0", "Test Event 0", Set(Color.Red), cost = 1, abilities = List(Ability(Timing.Main,
      Effect.All(List(Effect.Draw(1), Effect.AddDon(1, rested = true))))),
      trigger = Some(Effect.ActivateThisMain)),
    Event("E1", "Test Event 1", Set(Color.Red), cost = 2, abilities = List(Ability(Timing.Main,
      Effect.KO(Target.Choose(CardFilter(Side.Opponents, Set(Kind.Character), List(Predicate.CostAtMost(3))), 1, upTo = true)),
      cost = List(Cost.TrashFromHand(1))))),
    Event("E2", "Test Event 2", Set(Color.Red), cost = 0, abilities = List(Ability(Timing.Main,
      Effect.PowerMod(Target.Choose(CardFilter(Side.Yours, Set(Kind.Leader, Kind.Character)), 1, upTo = true), 2000,
                      Duration.ThisTurn),
      cost = List(Cost.RestDon(1))))),
    Event("E3", "Test Event 3", Set(Color.Red), cost = 3, abilities = List(
      Ability(Timing.Main, Effect.AddDon(2, rested = true)),
      Ability(Timing.Counter, Effect.All(List(Effect.PowerMod(Target.YourLeader, 2000, Duration.ThisBattle),
                                              Effect.AddDon(1, rested = true))))),
      trigger = Some(Effect.ActivateThisCounter)),
    Event("E4", "Test Counter", Set(Color.Red), cost = 1, abilities = List(Ability(Timing.Counter,
      Effect.PowerMod(Target.Choose(CardFilter(Side.Yours, Set(Kind.Leader, Kind.Character)), 1, upTo = true), 3000,
                      Duration.ThisBattle))),
      trigger = Some(Effect.AddDon(1, rested = true)))
  )
  // Stages (4f): S0 "rest this Stage" [Activate: Main] with a target; S1 a [Your Turn] permanent,
  // [On Play] and [End of Your Turn], [Once Per Turn] on [Activate: Main]
  val poolStages: List[Stage] = List(
    Stage("S0", "Test Stage 0", Set(Color.Red), cost = 1, abilities = List(Ability(Timing.ActivateMain,
      Effect.PowerMod(Target.Choose(CardFilter(Side.Yours, Set(Kind.Leader, Kind.Character)), 1, upTo = true), 1000,
                      Duration.ThisTurn), Nil, List(Cost.RestThis))),
      permanents = List(Permanent(PermanentEffect.HandCost(List(Predicate.OfCategory(Category.Event)), -1)),
                        Permanent(PermanentEffect.CostInstead(Target.AllMatching(CardFilter(Side.Yours, Set(Kind.Leader, Kind.Character, Kind.Stage))),
                                                              Timing.ActivateMain, List(Cost.RestDon(1))))),
      trigger = Some(Effect.PlayThis)),
    Stage("S1", "Test Stage 1", Set(Color.Red), cost = 2,
      abilities = List(Ability(Timing.OnPlay, Effect.Draw(1)),
                       Ability(Timing.EndOfYourTurn, Effect.AddDon(1, rested = true)),
                       Ability(Timing.StartOfYourMainPhase, Effect.PowerMod(Target.YourLeader, 1000, Duration.ThisTurn)),
                       Ability(Timing.ActivateMain, Effect.Draw(1), Nil, List(Cost.RestDon(1)), oncePerTurn = true)),
      permanents = List(Permanent(PermanentEffect.Power(Target.YourLeader, 1000), List(Condition.YourTurn)),
                        Permanent(PermanentEffect.ExtraCounter(List(Predicate.OfCategory(Category.Character), Predicate.CostAtMost(1)), 1000))))
  )
  // T00 × 4, T01–T08 × 3, T09–T12 × 2, the five Events × 2, the two Stages × 2: 4 + 24 + 8 + 10 + 4 = 50.
  // The first card has 4 copies and the last only 2, which DeckTest relies on.
  val mixedDeck: Deck = Deck(leader,
    List.fill[DeckCard](4)(deckPool.head) ++ deckPool.slice(1, 9).flatMap(c => List.fill(3)(c)) ++
    deckPool.drop(9).flatMap(c => List.fill(2)(c)) ++ poolEvents.flatMap(e => List.fill(2)(e)) ++
    poolStages.flatMap(s => List.fill(2)(s)))

  // Validates a fixture deck, failing the test loudly if it's illegal
  def valid(deck: Deck): ValidDeck =
    ValidDeck.from(deck).fold(errors => fail(s"illegal test deck: $errors"), identity)

  // A game straight from Setup, waiting for the flip winner to choose the turn order
  def freshGame(seed: Long = 42L, deck: Deck = mixedDeck, cacheValues: Boolean = false): GameState =
    Setup.newGame(valid(deck), valid(deck), seed, cacheValues)

  // A whole game played by a random (but seeded) player, every state from before setup to the end
  case class Playout(states: Vector[GameState], actions: Vector[Action]):
    def finalState: GameState = states.last

  // The acting player's choices: the legal actions without conceding, which is always among them (1-2-3)
  def choices(s: GameState): List[Action] = legalActions(s).filterNot(_.isInstanceOf[Action.Concede])

  // Picks uniformly among the legal actions until the game ends, never conceding (or most games
  // would end that way). The agent's RNG is test-side (driver) state, separate from the engine's seed.
  def randomPlayout(gameSeed: Long, agentSeed: Long, maxSteps: Int = 5000, deck: Deck = mixedDeck, cacheValues: Boolean = false): Playout =
    val rng = scala.util.Random(agentSeed)

    @annotation.tailrec
    def loop(s: GameState, states: Vector[GameState], actions: Vector[Action]): Playout =
      val legal = choices(s)
      if legal.isEmpty || actions.size >= maxSteps then Playout(states, actions)
      else
        val a = legal(rng.nextInt(legal.size))
        step(s, a) match
          case Right(next) => loop(next, states :+ next, actions :+ a)
          case Left(err)   => fail(s"legal action $a was rejected with $err on turn ${s.turnCount}")

    val start = freshGame(gameSeed, deck, cacheValues) // random agents also choose the order and mulligan
    loop(start, Vector(start), Vector.empty)

  // The sample deck file, through the catalog and the deck checks, as the driver reads it
  lazy val sampleDeck: Deck =
    optcg.cards.Sets.catalog.flatMap(c => optcg.driver.readDeck(optcg.driver.DefaultDeck, c).left.map(_.mkString("; ")))
      .fold(e => fail(s"sample deck: $e"), _.deck)

  // A real game played through setup so that P1 goes first and both keep their hands.
  // It starts in P1's first main phase.
  def newGame(seed: Long = 42L, deck: Deck = mixedDeck): GameState =
    val fresh = freshGame(seed, deck)
    val order = if actingPlayer(fresh) == P1 then Action.GoFirst else Action.GoSecond
    run(fresh, order, Action.KeepHand, Action.KeepHand)

  // Life cards, top first, face-down, as tests mostly want them
  extension (p: Player) def withLife(cards: List[Card]): Player = p.copy(life = cards.map(InLife(_)))

  // A player built by hand, for setting up exact mid-game situations
  def player(
    hand: List[Card] = Nil,
    board: List[CardInPlay] = Nil,
    life: Int = 5,
    deck: Int = 30,
    don: Int = 10,
    activeDon: Int = 10,
    leaderRested: Boolean = false,
    leaderDon: Int = 0,
    stage: Option[StageInPlay] = None
  ): Player =
    Player(
      leader = InPlay(LeaderId, leader, rested = leaderRested, attachedDon = leaderDon),
      hand = hand,
      deck = List.fill(deck)(vanilla),
      life = List.fill(life)(InLife(vanilla)),
      board = board,
      don = don,
      activeDon = activeDon,
      stage = stage
    )

  def inPlay(
    instanceId: String,
    card: Character = vanilla,
    rested: Boolean = false,
    playedThisTurn: Boolean = false,
    don: Int = 0
  ): CardInPlay =
    InPlay(instanceId, card, rested, playedThisTurn, attachedDon = don)

  // A state in someone's main phase, past both first turns by default.
  // nextInstanceId starts high so minted ids never collide with hand-picked ones.
  def midGame(p1: Player = player(), p2: Player = player(), turn: PlayerId = P1, turnCount: Int = 3): GameState =
    GameState(
      players = Map(P1 -> p1, P2 -> p2),
      turn = turn,
      phase = Phase.Main,
      turnCount = turnCount,
      nextInstanceId = 100,
      result = None,
      seed = 0L
    )

  // Every life card taken by damage asks its owner (Question.LifeCard); No adds it to the hand (10-1-5-2)
  val TakeLife = Action.No

  // Answer every life-card question in a row with TakeLife, e.g. after a [Double Attack] hit
  @annotation.tailrec
  final def takeAllLife(s: GameState): GameState = s.pending match
    case Some(Pending(_, _: Question.LifeCard, _)) => takeAllLife(run(s, TakeLife))
    case _                                         => s

  // Apply actions in order, failing the test on the first rejected one
  def run(state: GameState, actions: Action*): GameState =
    actions.foldLeft(state) { (s, a) =>
      step(s, a) match
        case Right(next) => next
        case Left(err)   => fail(s"$a was rejected: $err")
    }

  // The events of applying actions in order, failing the test on the first rejected one
  def events(state: GameState, actions: Action*): List[GameEvent] =
    actions.foldLeft((state, List.empty[GameEvent])) { case ((s, acc), a) =>
      stepWithEvents(s, a).fold(err => fail(s"$a was rejected: $err"), o => (o.state, acc ++ o.events))
    }._2

  // Expect the action to be rejected and return the error
  def rejected(state: GameState, action: Action): GameError =
    step(state, action) match
      case Left(err) => err
      case Right(_)  => fail(s"$action was accepted but should have been rejected")

  // The same player with another Leader card (its state in play unchanged)
  extension (p: Player) def withLeader(l: Leader): Player = p.copy(leader = p.leader.copy(card = l))

  // A pending question as the player who answers it sees it, in full
  def openView(p: Pending): PendingView = PendingView.Open(p.decider, p.rest.controller, p.rest.source, p.question)

  def p1(s: GameState): Player = s.players(P1)
  def p2(s: GameState): Player = s.players(P2)

  def char(p: Player, instanceId: String): CardInPlay =
    p.board.find(_.instanceId.text == instanceId).getOrElse(fail(s"$instanceId is not on the board"))

  def attacks(s: GameState): List[Action.Attack] =legalActions(s).collect { case a: Action.Attack => a }

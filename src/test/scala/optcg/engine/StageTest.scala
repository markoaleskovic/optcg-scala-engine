package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import GameEvent.{CardsDrawn, CharacterKOd, StagePlayed}

// Stages (2-7-4, 3-8): played to the Stage area, one at a time; their text only works there
class StageTest extends EngineSuite:

  def stage(id: String = "ST", cost: Int = 1, abilities: List[Ability] = Nil, permanents: List[Permanent] = Nil): Stage =
    Stage(id, s"Stage $id", Set(Color.Red), cost, abilities = abilities, permanents = permanents)
  def play(id: String = "ST") = Action.PlayStage(id)
  def stageOf(s: GameState, id: PlayerId = P1): Option[StageInPlay] = s.players(id).stage
  def stageRef(s: GameState): CardRef = CardRef.Stage(stageOf(s).get.instanceId)
  def events(s: GameState, a: Action): List[GameEvent] = stepWithEvents(s, a).fold(e => fail(e.toString), _.events)

  // --- Playing ---

  test("listed when affordable; playing rests DON!! and puts it in the Stage area, active (2-7-4, 3-8-4)"):
    val st = stage(cost = 2)
    val s0 = midGame(p1 = player(hand = List(st), activeDon = 3))
    assert(legalActions(s0).contains(play()))
    val s = run(s0, play())
    assertEquals((stageOf(s).map(_.card), stageOf(s).map(_.rested), p1(s).hand, p1(s).activeDon), (Some(st), Some(false), Nil, 1))
    assertEquals(events(s0, play()), List(StagePlayed(P1, stageOf(s).get.instanceId, None)))

  test("[On Play] on a Stage (10-2-6-1)"):
    val s = run(midGame(p1 = player(hand = List(stage(abilities = List(Ability(Timing.OnPlay, Effect.Draw(1))))))), play())
    assertEquals(p1(s).hand.size, 1)

  test("a new Stage trashes the old one first; that's not a K.O. (3-8-5, 3-8-5-1)"):
    val old = stage("OLD", abilities = List(Ability(Timing.OnKO, Effect.Draw(1))))
    val s0 = run(midGame(p1 = player(hand = List(old, stage("NEW")))), play("OLD"))
    val es = events(s0, play("NEW"))
    assert(!es.exists(_.isInstanceOf[CharacterKOd]))
    assert(!es.exists(_.isInstanceOf[CardsDrawn]))
    val s = run(s0, play("NEW"))
    assertEquals((stageOf(s).map(_.card.id), p1(s).trash.map(_.id)), (Some("NEW"), List("OLD")))
    assertEquals(es, List(StagePlayed(P1, stageOf(s).get.instanceId, Some(old))))

  test("a copy of the same Stage replaces it as a new card (3-1-6)"):
    val st = stage()
    val s0 = run(midGame(p1 = player(hand = List(st, st))), play())
    val first = stageOf(s0).get.instanceId
    val s = run(s0, play())
    assertNotEquals(stageOf(s).get.instanceId, first)
    assertEquals(p1(s).trash, List(st))

  test("not when too expensive, not a Stage, not in hand; not in battle or while a decision is pending"):
    val s = midGame(p1 = player(hand = List(stage(cost = 3), vanilla), activeDon = 2))
    assert(!legalActions(s).exists(_.isInstanceOf[Action.PlayStage]))
    assertEquals(rejected(s, play()), GameError.NotEnoughDon(3, 2))
    assertEquals(rejected(s, play("VAN")), GameError.NotAStage("VAN"))
    assertEquals(rejected(s, play("nope")), GameError.CardNotInHand("nope"))
    val inBattle = run(midGame(p1 = player(hand = List(stage()))), Action.Attack(CardRef.Leader, CardRef.Leader))
    assertEquals(rejected(inBattle, play()), GameError.BattlePending)
    val may = Character("MAY", "May", Set(Color.Red), cost = 1, power = 1000, abilities = List(Ability(Timing.OnPlay, Effect.May(Effect.Draw(1)))))
    val asking = run(midGame(p1 = player(hand = List(may, stage()))), Action.PlayCharacter("MAY"))
    assertEquals(rejected(asking, play()), GameError.DecisionPending)

  // --- What a Stage isn't ---

  test("no power, no DON!!, can't attack or be attacked, isn't a counter target or a Leader-or-Character target (2-6-2, 6-5-5-1)"):
    val s = run(midGame(p1 = player(hand = List(stage())), p2 = player(hand = List(counter1k))), play())
    val ref = stageRef(s)
    assertEquals(powerOf(s, P1, ref), None)
    assert(!legalActions(s).exists {
      case Action.AttachDon(`ref`) | Action.Attack(`ref`, _) => true
      case _                                                 => false
    })
    assertEquals(rejected(s, Action.AttachDon(ref)), GameError.IllegalTarget(ref))
    assertEquals(rejected(s, Action.Attack(ref, CardRef.Leader)), GameError.IllegalAttacker(ref))
    assertEquals(matching(s, P1, CardFilter(Side.Yours, Set(Kind.Leader, Kind.Character))).map(_.ref), List(CardRef.Leader))
    // the opponent can't attack it, and in their battle it isn't a counter target
    val theirTurn = run(s, Action.EndTurn)
    assert(!legalActions(theirTurn).exists { case Action.Attack(_, CardRef.Stage(_)) => true; case _ => false })
    val countering = run(theirTurn, Action.Attack(CardRef.Leader, CardRef.Leader))
    assert(!legalActions(countering).exists { case Action.Counter(_, CardRef.Stage(_)) => true; case _ => false })

  // --- Its text, only in the Stage area (2-8-2) ---

  test("a permanent effect works only while the Stage is in the Stage area"):
    val boost = stage(permanents = List(Permanent(PermanentEffect.Power(Target.YourLeader, 1000), List(Condition.YourTurn))))
    val inHand = midGame(p1 = player(hand = List(boost, stage("OTHER"))))
    assertEquals(powerOf(inHand, P1, CardRef.Leader), Some(5000))
    val played = run(inHand, play())
    assertEquals(powerOf(played, P1, CardRef.Leader), Some(6000))
    assertEquals(powerOf(run(played, Action.EndTurn), P1, CardRef.Leader), Some(5000)) // [Your Turn]
    assertEquals(powerOf(run(played, play("OTHER")), P1, CardRef.Leader), Some(5000))  // replaced

  test("[Activate: Main] \"rest this Stage\": rests it, then not again until the refresh sets it active (6-2-4)"):
    val st = stage(abilities = List(Ability(Timing.ActivateMain, Effect.Draw(1), Nil, List(Cost.RestThis))))
    val s0 = run(midGame(p1 = player(hand = List(st))), play())
    val act = Action.Activate(stageRef(s0), 0)
    assert(legalActions(s0).contains(act))
    val s1 = run(s0, act)
    assertEquals((stageOf(s1).map(_.rested), p1(s1).hand.size), (Some(true), 1))
    assert(!legalActions(s1).contains(act))
    val next = run(s1, Action.EndTurn, Action.EndTurn)
    assertEquals(stageOf(next).map(_.rested), Some(false))
    assert(legalActions(next).contains(act))

  test("[Once Per Turn] on a Stage starts over when a new Stage is played (10-2-13-4)"):
    val st = stage(abilities = List(Ability(Timing.ActivateMain, Effect.Draw(1), oncePerTurn = true)))
    val s0 = run(midGame(p1 = player(hand = List(st, st))), play())
    val used = run(s0, Action.Activate(stageRef(s0), 0))
    assert(!legalActions(used).contains(Action.Activate(stageRef(used), 0)))
    val fresh = run(used, play())
    assert(legalActions(fresh).contains(Action.Activate(stageRef(fresh), 0)))

  test("[End of Your Turn] and [On Your Opponent's Attack] on a Stage"):
    val st = stage(abilities = List(Ability(Timing.EndOfYourTurn, Effect.Draw(1)),
                                    Ability(Timing.OnOpponentsAttack, Effect.PowerMod(Target.YourLeader, 2000, Duration.ThisBattle))))
    val s0 = run(midGame(p1 = player(hand = List(st))), play())
    val theirTurn = run(s0, Action.EndTurn)
    assertEquals(p1(theirTurn).hand.size, 1)
    val attacked = run(theirTurn, Action.Attack(CardRef.Leader, CardRef.Leader))
    assertEquals(powerOf(attacked, P1, CardRef.Leader), Some(7000))

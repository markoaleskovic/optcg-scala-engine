package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}

// "your other Characters": every card but the one the effect comes from (Predicate.Other)
class OtherFilterTest extends EngineSuite:

  val yourOthers = CardFilter(Side.Yours, Set(Kind.Leader, Kind.Character), List(Predicate.Other))
  val yourOtherChars = yourOthers.copy(kinds = Set(Kind.Character))
  def helpOther = Effect.PowerMod(Target.Choose(yourOthers, 1, upTo = true), 1000, Duration.ThisTurn)

  def withAbility(a: Ability): Character = Character("HLP", "Helper", Set(Color.Red), cost = 1, power = 5000, abilities = List(a))
  def char(id: String) = CardRef.Char(InstanceId(id))
  def selectable(s: GameState): List[(PlayerId, CardRef)] = choices(s).collect { case Action.Select(o, ref) => (o, ref) }

  test("an attacker can't choose itself, but it can choose another copy of itself"):
    val helper = withAbility(Ability(Timing.WhenAttacking, helpOther))
    val s = run(midGame(p1 = player(board = List(inPlay("a", card = helper), inPlay("b", card = helper), inPlay("c")))),
                Action.Attack(char("a"), CardRef.Leader))
    assertEquals(selectable(s), List(P1 -> CardRef.Leader, P1 -> char("b"), P1 -> char("c")))
    val end = run(s, Action.Select(P1, char("b")))
    assertEquals((powerOf(end, P1, char("a")), powerOf(end, P1, char("b"))), (Some(5000), Some(6000)))
    assert(step(s, Action.Select(P1, char("a"))).isLeft)

  test("a Leader's effect leaves out that Leader, not the other player's"):
    val everyLeader = CardFilter(Side.Either, Set(Kind.Leader), List(Predicate.Other))
    assertEquals(matching(midGame(), P1, CardRef.Leader, everyLeader), List(Chosen(P2, CardRef.Leader)))
    assertEquals(matching(midGame(), P2, CardRef.Leader, everyLeader), List(Chosen(P1, CardRef.Leader)))

  test("with Not, only the card itself"):
    val s = midGame(p1 = player(board = List(inPlay("a"), inPlay("b"))))
    assertEquals(matching(s, P1, char("a"), yourOthers.copy(where = List(Predicate.Not(Predicate.Other)))), List(Chosen(P1, char("a"))))

  test("an Event isn't in play, so its effect leaves nothing out"):
    val event = Event("EV", "Cheer", Set(Color.Red), cost = 0, abilities = List(Ability(Timing.Main, helpOther)))
    val s = run(midGame(p1 = player(hand = List(event), board = List(inPlay("a")))), Action.ActivateEvent("EV"))
    assertEquals(selectable(s), List(P1 -> CardRef.Leader, P1 -> char("a")))

  test("a condition: \"if you have 2 or more other Characters\""):
    val drawer = withAbility(Ability(Timing.OnPlay, Effect.Draw(1), List(Condition.CountAtLeast(yourOtherChars, 2))))
    def handAfter(board: CardInPlay*) =
      run(midGame(p1 = player(hand = List(drawer), board = board.toList)), Action.PlayCharacter("HLP")).players(P1).hand.size
    assertEquals(handAfter(inPlay("a")), 0)                // itself and one other
    assertEquals(handAfter(inPlay("a"), inPlay("b")), 1)

  test("the same condition when the ability is activated, and inside an effect (Effect.If)"):
    val activated = withAbility(Ability(Timing.ActivateMain, Effect.Draw(1), List(Condition.CountAtLeast(yourOtherChars, 1))))
    val inside    = withAbility(Ability(Timing.ActivateMain, Effect.If(List(Condition.CountAtLeast(yourOtherChars, 1)), Effect.Draw(1))))
    def board(card: Character, more: CardInPlay*) = midGame(p1 = player(board = inPlay("a", card = card) :: more.toList))
    def abilities(s: GameState) = choices(s).collect { case a: Action.Activate => a }
    assertEquals(abilities(board(activated)), Nil)
    assertEquals(abilities(board(activated, inPlay("b"))).size, 1)
    for (others, drawn) <- List(Nil -> 0, List(inPlay("b")) -> 1) do
      val s = board(inside, others*)
      assertEquals(run(s, abilities(s).head).players(P1).hand.size, drawn)

  test("an [On K.O.] source is no longer in play, so every card left counts"):
    val dying = withAbility(Ability(Timing.OnKO, Effect.Draw(1), List(Condition.CountAtLeast(yourOtherChars, 1))))
    def hand(more: CardInPlay*) =
      val killer = Character("KO", "Killer", Set(Color.Red), cost = 0, power = 1000, abilities = List(Ability(Timing.OnPlay,
        Effect.KO(Target.AllMatching(CardFilter(Side.Opponents, Set(Kind.Character), List(Predicate.Named("Helper"))))))))
      run(midGame(p1 = player(hand = List(killer)), p2 = player(board = inPlay("a", card = dying) :: more.toList)),
          Action.PlayCharacter("KO")).players(P2).hand.size
    assertEquals((hand(), hand(inPlay("b"))), (0, 1))

  test("permanent effects: \"your other Characters gain +1000 power\", from each copy"):
    val aura = Character("AUR", "Aura", Set(Color.Red), cost = 1, power = 3000,
      permanents = List(Permanent(PermanentEffect.Power(Target.AllMatching(yourOtherChars), 1000))))
    val s = midGame(p1 = player(board = List(inPlay("a", card = aura), inPlay("b"))))
    assertEquals((powerOf(s, P1, char("a")), powerOf(s, P1, char("b"))), (Some(3000), Some(vanilla.power + 1000)))
    val two = midGame(p1 = player(board = List(inPlay("a", card = aura), inPlay("c", card = aura))))
    assertEquals((powerOf(two, P1, char("a")), powerOf(two, P1, char("c"))), (Some(4000), Some(4000)))

  test("counts: \"+1000 power for each of your other Characters\""):
    val crowd = Character("CRW", "Crowd", Set(Color.Red), cost = 1, power = 1000,
      permanents = List(Permanent(PermanentEffect.PowerPerCount(Target.This, Count.InPlay(yourOtherChars), 1000, 1))))
    assertEquals(powerOf(midGame(p1 = player(board = List(inPlay("a", card = crowd)))), P1, char("a")), Some(1000))
    assertEquals(powerOf(midGame(p1 = player(board = List(inPlay("a", card = crowd), inPlay("b")))), P1, char("a")), Some(2000))

  test("the condition of a permanent effect, and a count taken when an effect resolves"):
    val social = Character("SOC", "Social", Set(Color.Red), cost = 1, power = 1000,
      permanents = List(Permanent(PermanentEffect.Power(Target.This, 2000), List(Condition.CountAtLeast(yourOtherChars, 1)))))
    val counting = withAbility(Ability(Timing.OnPlay,
      Effect.PowerPerCount(Target.YourLeader, Count.InPlay(yourOtherChars), 1000, 1, Duration.ThisTurn)))
    for (others, n) <- List(Nil -> 0, List(inPlay("b")) -> 1) do
      assertEquals(powerOf(midGame(p1 = player(board = inPlay("a", card = social) :: others)), P1, char("a")), Some(1000 + 2000 * n))
      val s = run(midGame(p1 = player(hand = List(counting), board = others)), Action.PlayCharacter("HLP"))
      assertEquals(powerOf(s, P1, CardRef.Leader), Some(leader.power + 1000 * n))

  test("while the other player carries it out: \"your opponent rests 1 of your other Characters\""):
    val theirChoice = withAbility(Ability(Timing.OnPlay, Effect.By(Side.Opponents, Effect.Rest(
      Target.Choose(CardFilter(Side.Opponents, Set(Kind.Character), List(Predicate.Other)), 1, upTo = true)))))
    val s = run(midGame(p1 = player(hand = List(theirChoice), board = List(inPlay("a")))), Action.PlayCharacter("HLP"))
    assertEquals(actingPlayer(s), P2)
    assertEquals(selectable(s), List(P1 -> char("a"))) // not the card just played

  test("its text"):
    assertEquals(optcg.driver.showEffect(helpOther, "This Character"),
                 "Up to 1 of your other Leader or Character cards gains +1000 power during this turn.")
    assertEquals(optcg.driver.showFilter(yourOtherChars.copy(where = List(Predicate.HasType(CardType.Navy), Predicate.Other))),
                 "your other {Navy} type Characters")

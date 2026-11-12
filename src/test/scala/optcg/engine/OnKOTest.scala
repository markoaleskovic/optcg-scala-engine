package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import Duration.{ThisBattle, ThisTurn}
import GameEvent.CharacterKOd

// [On K.O.] (10-2-17-1): conditions checked on the field, then the card is trashed and the
// effect resolves from the trash. Only for K.O.s, not rule trashes (10-2-1-3).
class OnKOTest extends EngineSuite:

  def koCard(effect: Effect, conditions: List[Condition] = Nil, keywords: Set[Keyword] = Set.empty): Character =
    Character("KO", "On KO", Set(Color.Red), cost = 2, power = 3000, keywords = keywords,
              abilities = List(Ability(Timing.OnKO, effect, conditions)))

  // P1's leader with 1 DON!! (6000) attacks P2's rested character p2k (3000), which is K.O.'d
  def koBattle(card: Character, p2: Player => Player = identity, don: Int = 0): Outcome =
    val defender = p2(player(board = List(inPlay("p2k", card = card, rested = true, don = don))))
    val s0 = run(midGame(p1 = player(leaderDon = 1), p2 = defender), Action.Attack(CardRef.Leader, CardRef.Char("p2k")))
    stepWithEvents(s0, Action.NoCounter).fold(e => fail(e.toString), identity)

  test("[On K.O.] fires when the character is K.O.'d in battle, for its owner"):
    val s = koBattle(koCard(Effect.Draw(1))).state
    assertEquals(p2(s).board, Nil)
    assertEquals(p2(s).hand.size, 1)
    assertEquals(p1(s).hand.size, 0)

  test("the event carries the card as it was on the field, then the effect's events follow"):
    val o = koBattle(koCard(Effect.Draw(1)), don = 1)
    assertEquals(o.events, List(CharacterKOd(P2, inPlay("p2k", card = koCard(Effect.Draw(1)), rested = true, don = 1)),
                                GameEvent.CardsDrawn(P2, 1), GameEvent.BattleEnded(P1, CardRef.Leader, CardRef.Char("p2k"))))

  test("it resolves from the trash: the K.O.'d card itself gets no power"):
    val boost = Effect.PowerMod(Target.AllYourCharacters, 1000, ThisTurn)
    val s = koBattle(koCard(boost), p2 = p => p.copy(board = p.board :+ inPlay("p2x"))).state
    assertEquals(p2(s).trash.map(_.id), List("KO"))
    assertEquals(s.modifiers, List(Modifier(P2, CardRef.Char("p2x"), Change.Power(1000), Expiry.EndOfTurn(3))))

  test("a rule trash to make room isn't a K.O. (3-7-6-1-1, 10-2-1-3)"):
    val board = inPlay("p1k", card = koCard(Effect.Draw(1))) :: List.tabulate(4)(i => inPlay(s"p1$i"))
    val s = run(midGame(p1 = player(hand = List(vanilla), board = board)), Action.PlayCharacter("VAN", Some("p1k")))
    assertEquals(p1(s).trash.map(_.id), List("KO"))
    assertEquals(p1(s).hand, Nil)

  test("[DON!! xX] is checked on the field, with the DON!! the card had (10-2-17-1)"):
    val needsDon = koCard(Effect.Draw(1), List(Condition.DonAtLeast(1)))
    assertEquals(koBattle(needsDon, don = 1).state.players(P2).hand.size, 1)
    assertEquals(koBattle(needsDon, don = 0).state.players(P2).hand.size, 0)

  test("[Opponent's Turn] / [Your Turn] are checked at K.O. time"):
    // the K.O. happens in P1's turn, which is P2's opponent's turn
    assertEquals(koBattle(koCard(Effect.Draw(1), List(Condition.OpponentsTurn))).state.players(P2).hand.size, 1)
    assertEquals(koBattle(koCard(Effect.Draw(1), List(Condition.YourTurn))).state.players(P2).hand.size, 0)

  test("a Blocker that's K.O.'d after blocking triggers its [On K.O.]"):
    val blocker = koCard(Effect.Draw(1), keywords = Set(Keyword.Blocker))
    val s0 = run(midGame(p1 = player(leaderDon = 1), p2 = player(board = List(inPlay("p2b", card = blocker)))),
                 Action.Attack(CardRef.Leader, CardRef.Leader), Action.Block("p2b"))
    val s = run(s0, Action.NoCounter)
    assertEquals(p2(s).board, Nil)
    assertEquals(p2(s).hand.size, 1)
    assertEquals(p2(s).life.size, 5)

  test("after the Damage Step the battle waits in EndOfBattle until its auto effects resolve (7-1-4-1-2)"):
    val s0 = run(midGame(p1 = player(leaderDon = 1), p2 = player(board = List(inPlay("p2k", card = koCard(Effect.Draw(1)), rested = true)))),
                 Action.Attack(CardRef.Leader, CardRef.Char("p2k")))
    val damageStep = resolveBattle(s0, s0.battle.getOrElse(fail("no battle")))
    assertEquals(damageStep.state.battle.map(_.step), Some(BattleStep.EndOfBattle))
    assertEquals(damageStep.events.map(_.getClass.getSimpleName), List("CharacterKOd"))
    val done = runUntilDecision(damageStep)
    assertEquals(done.state.battle, None)
    assertEquals(p2(done.state).hand.size, 1)

  test("koCharacter takes an explicit owner (C5)"):
    val s = koCharacter(midGame(p1 = player(board = List(inPlay("p1a")))), P1, "p1a").state
    assertEquals(p1(s).board, Nil)
    assertEquals(p1(s).trash, List(vanilla))

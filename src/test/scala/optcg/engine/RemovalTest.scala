package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import Duration.{ThisBattle, ThisTurn}
import Predicate.*
import GameEvent.{CardRested, CharacterKOd, ReturnedToHand}

// K.O. (10-2-1-2), Rest (4-4-1-2) and Return to hand (3-1-6) by effect, on either side
class RemovalTest extends EngineSuite:

  def chars(side: Side, where: Predicate*) = CardFilter(side, Set(Kind.Character), where.toList)
  def upTo1(f: CardFilter) = Target.Choose(f, 1, upTo = true)
  def select(owner: PlayerId, id: String) = Action.Select(owner, CardRef.Char(id))

  def withOnPlay(effect: Effect, id: String = "EFF"): Character =
    Character(id, id, Set(Color.Red), cost = 1, power = 2000, abilities = List(Ability(Timing.OnPlay, effect)))

  // P1 plays a card with [On Play] `effect`
  def play(effect: Effect, p1: Player = player(), p2: Player = player()): GameState =
    run(midGame(p1 = p1.copy(hand = p1.hand :+ withOnPlay(effect)), p2 = p2), Action.PlayCharacter("EFF"))

  def events(s: GameState, a: Action): List[GameEvent] = stepWithEvents(s, a).fold(e => fail(e.toString), _.events)

  // --- K.O. ---

  test("K.O. up to 1 of your opponent's Characters: trashed, with the CharacterKOd event"):
    val defender = player(board = List(inPlay("p2a"), inPlay("p2b", card = big)))
    val s = play(Effect.KO(upTo1(chars(Side.Opponents, CostAtMost(2)))), p2 = defender)
    assertEquals(legalActions(s), List(select(P2, "p2a"), Action.DoneSelecting)) // BIG costs 5
    assertEquals(events(s, select(P2, "p2a")), List(CharacterKOd(P2, inPlay("p2a"))))
    val after = run(s, select(P2, "p2a"))
    assertEquals(p2(after).board.map(_.instanceId), List("p2b"))
    assertEquals(p2(after).trash, List(vanilla))

  test("an effect K.O. fires [On K.O.] for the card's owner, who then decides (10-2-1-1)"):
    val ko = Character("KOD", "On KO", Set(Color.Red), cost = 1, power = 1000,
                       abilities = List(Ability(Timing.OnKO, Effect.May(Effect.Draw(1)))))
    val s = run(play(Effect.KO(upTo1(chars(Side.Opponents))), p2 = player(board = List(inPlay("p2k", card = ko)))),
                select(P2, "p2k"))
    assertEquals(actingPlayer(s), P2)
    assertEquals(p2(run(s, Action.Yes)).hand.size, 1)

  test("you can K.O. your own Character (sacrifice-style)"):
    val s = play(Effect.KO(upTo1(chars(Side.Yours))), p1 = player(board = List(inPlay("p1a"))))
    val after = run(s, select(P1, "p1a"))
    assert(!p1(after).board.exists(_.instanceId == "p1a"))
    assertEquals(p1(after).board.map(_.card.id), List("EFF")) // only the card that was just played is left
    assertEquals(p1(after).trash, List(vanilla))

  test("a Leader can't be K.O.'d, even if an effect targets it"):
    val s = play(Effect.KO(Target.Choose(CardFilter(Side.Opponents, Set(Kind.Leader)), 1, upTo = false)))
    assertEquals((s.pending, s.result), (None, None))
    assertEquals(p2(s).life.size, 5)

  test("DON!! on a K.O.'d character goes back to the cost area rested (6-5-5-4)"):
    val defender = player(board = List(inPlay("p2a", don = 2)), don = 5, activeDon = 3)
    val s = run(play(Effect.KO(upTo1(chars(Side.Opponents))), p2 = defender), select(P2, "p2a"))
    assertEquals((p2(s).don, p2(s).activeDon), (5, 3))

  test("several cards K.O.'d by one effect go in the order chosen"):
    val defender = player(board = List(inPlay("p2a"), inPlay("p2b"), inPlay("p2c")))
    val s0 = play(Effect.KO(Target.Choose(chars(Side.Opponents), 2, upTo = true)), p2 = defender)
    val s1 = run(s0, select(P2, "p2c"))
    assertEquals(events(s1, select(P2, "p2a")).collect { case CharacterKOd(_, c) => c.instanceId }, List("p2c", "p2a"))

  // --- Rest ---

  test("rest up to 1 of your opponent's Leader or Characters"):
    val s = run(play(Effect.Rest(upTo1(CardFilter(Side.Opponents, Set(Kind.Leader, Kind.Character)))),
                     p2 = player(board = List(inPlay("p2a")))), Action.Select(P2, CardRef.Leader))
    assert(p2(s).leaderRested)
    assert(!char(p2(s), "p2a").rested)

  test("a rested Blocker can no longer block"):
    val blocker = Character("BLK", "Blocker", Set(Color.Red), cost = 2, power = 3000, keywords = Set(Keyword.Blocker))
    val s = run(play(Effect.Rest(upTo1(chars(Side.Opponents))), p1 = player(leaderDon = 1),
                     p2 = player(board = List(inPlay("p2b", card = blocker)))), select(P2, "p2b"))
    val attacked = run(s, Action.Attack(CardRef.Leader, CardRef.Leader))
    assertEquals(attacked.battle.map(_.step), Some(BattleStep.Counter)) // no Block step

  test("resting a card that is already rested changes nothing and reports nothing"):
    val s0 = play(Effect.Rest(Target.AllMatching(chars(Side.Opponents))),
                  p2 = player(board = List(inPlay("p2a", rested = true), inPlay("p2b"))))
    assert(p2(s0).board.forall(_.rested))
    val s = midGame(p1 = player(hand = List(withOnPlay(Effect.Rest(Target.AllMatching(chars(Side.Opponents)))))),
                    p2 = player(board = List(inPlay("p2a", rested = true), inPlay("p2b"))))
    assertEquals(events(s, Action.PlayCharacter("EFF")).collect { case e: CardRested => e },
                 List(CardRested(P2, CardRef.Char("p2b"))))

  // --- Return to hand ---

  test("return a Character to its owner's hand: off the board, into the hand, event reported"):
    val s0 = play(Effect.ReturnToHand(upTo1(chars(Side.Opponents))), p2 = player(board = List(inPlay("p2a"))))
    assertEquals(events(s0, select(P2, "p2a")), List(ReturnedToHand(P2, inPlay("p2a"))))
    val s = run(s0, select(P2, "p2a"))
    assertEquals(p2(s).board, Nil)
    assertEquals(p2(s).hand, List(vanilla))

  test("a returned card loses its modifiers and its DON!! (3-1-6, 6-5-5-4)"):
    val defender = player(board = List(inPlay("p2a", don = 1)), don = 4, activeDon = 3)
    val s0 = play(Effect.ReturnToHand(upTo1(chars(Side.Opponents))), p2 = defender)
      .copy(modifiers = List(Modifier(P2, CardRef.Char("p2a"), 1000, ThisTurn)))
    val s = run(s0, select(P2, "p2a"))
    assertEquals(s.modifiers, Nil)
    assertEquals((p2(s).don, p2(s).activeDon), (4, 3))

  test("a returned card is a new card: played again, it gets a new id and its [On Play] fires again"):
    val drawer = Character("DRW", "Drawer", Set(Color.Red), cost = 1, power = 1000, abilities = List(Ability(Timing.OnPlay, Effect.Draw(1))))
    val s0 = play(Effect.ReturnToHand(upTo1(chars(Side.Yours, Named("Drawer")))), p1 = player(board = List(inPlay("p1d", card = drawer))))
    val returned = run(s0, select(P1, "p1d"))
    val replayed = run(returned, Action.PlayCharacter("DRW"))
    assert(!p1(replayed).board.exists(_.instanceId == "p1d"))
    assertEquals(p1(replayed).hand.size, 1) // drew 1 from the new [On Play]

  // --- Removing the attacker mid-battle ---

  def defenderWith(effect: Effect): Character =
    Character("DEF", "Defender", Set(Color.Red), cost = 2, power = 3000, abilities = List(Ability(Timing.OnOpponentsAttack, effect)))

  test("returning the attacker in the Attack step ends the battle without damage (7-1-1-4)"):
    val s0 = run(midGame(p1 = player(board = List(inPlay("p1a", card = big))),
                         p2 = player(board = List(inPlay("p2d", card = defenderWith(Effect.ReturnToHand(upTo1(chars(Side.Opponents)))))))),
                 Action.Attack(CardRef.Char("p1a"), CardRef.Leader))
    val s = run(s0, select(P1, "p1a"))
    assertEquals(s.battle, None)
    assertEquals(p2(s).life.size, 5)
    assertEquals(p1(s).hand, List(big))

  test("K.O.ing the attacker in the Attack step also ends the battle without damage"):
    val s0 = run(midGame(p1 = player(board = List(inPlay("p1a", card = big))),
                         p2 = player(board = List(inPlay("p2d", card = defenderWith(Effect.KO(upTo1(chars(Side.Opponents)))))))),
                 Action.Attack(CardRef.Char("p1a"), CardRef.Leader))
    val s = run(s0, select(P1, "p1a"))
    assertEquals((s.battle, p2(s).life.size), (None, 5))
    assertEquals(p1(s).trash, List(big))

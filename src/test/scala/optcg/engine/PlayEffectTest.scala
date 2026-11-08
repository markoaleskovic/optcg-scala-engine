package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import Predicate.*
import GameEvent.{CardsDrawn, CharacterPlayed, CardsMoved}

// Playing a Character card by effect: "Play up to 1 Character card with a cost of 3 or less from
// your hand / trash". No cost is paid; [On Play] fires (10-2-6-1); on a full board the player
// trashes one first (3-7-6-1), which is not a K.O. (3-7-6-1-1).
class PlayEffectTest extends EngineSuite:

  def c(name: String, cost: Int = 2, abilities: List[Ability] = Nil): Character =
    Character(name, name, Set(Color.Red), cost = cost, power = 3000, abilities = abilities)
  val (cheap, pricey) = (c("Cheap"), c("Pricey", cost = 5))
  val drawer = c("Drawer", abilities = List(Ability(Timing.OnPlay, Effect.Draw(1))))
  val ev = Event("EV", "Event", Set(Color.Red), cost = 1)

  def playEffect(from: Zone = Zone.Hand, count: Int = 1, rested: Boolean = false, where: List[Predicate] = List(CostAtMost(3))) =
    Effect.Move(from, Destination.Field(rested), count, upTo = true, where)

  // P1 plays a card whose [On Play] is `effect`
  def play(effect: Effect, p1: Player = player()): GameState =
    val card = Character("EFF", "Effect", Set(Color.Red), cost = 1, power = 2000, abilities = List(Ability(Timing.OnPlay, effect)))
    run(midGame(p1 = p1.copy(hand = card :: p1.hand)), Action.PlayCharacter("EFF"))

  def events(s: GameState, actions: Action*): List[GameEvent] =
    actions.foldLeft((s, List.empty[GameEvent])) { case ((st, acc), a) =>
      stepWithEvents(st, a).fold(e => fail(s"$a was rejected: $e"), o => (o.state, acc ++ o.events))
    }._2

  def played(s: GameState, name: String): CardInPlay =
    p1(s).board.find(_.card.name == name).getOrElse(fail(s"$name is not on the board"))

  // --- From hand / trash ---

  test("play from hand: only matching Characters are offered, and no cost is paid"):
    val s = play(playEffect(), p1 = player(hand = List(cheap, pricey, ev), activeDon = 9))
    assertEquals(legalActions(s), List(Action.Pick(0), Action.DoneSelecting)) // not the cost-5 card, not the Event
    val after = run(s, Action.Pick(0))
    assertEquals(played(after, "Cheap").playedThisTurn, true)
    assertEquals(played(after, "Cheap").rested, false)
    assertEquals(p1(after).activeDon, 8) // only the first card's cost was paid
    assertEquals(p1(after).hand.map(_.name), List("Pricey", "Event"))

  test("the played card's [On Play] fires"):
    val s = run(play(playEffect(), p1 = player(hand = List(drawer), deck = 5)), Action.Pick(0))
    assertEquals(p1(s).hand.size, 1)

  test("play from your trash, rested"):
    val s = run(play(playEffect(from = Zone.Trash, rested = true), p1 = player().copy(trash = List(pricey, cheap))), Action.Pick(1))
    assert(played(s, "Cheap").rested)
    assertEquals(p1(s).trash.map(_.name), List("Pricey"))

  test("a character played this turn can't attack yet"):
    val s = run(play(playEffect(), p1 = player(hand = List(cheap))), Action.Pick(0))
    val id = played(s, "Cheap").instanceId
    assertEquals(rejected(s, Action.Attack(CardRef.Char(id), CardRef.Leader)), GameError.IllegalAttacker(CardRef.Char(id)))

  test("choosing from a hand by a property: none is allowed (8-4-4-2)"):
    val s = play(playEffect(), p1 = player(hand = List(cheap)))
    assertEquals(legalActions(s), List(Action.Pick(0), Action.DoneSelecting))
    assertEquals(p1(run(s, Action.DoneSelecting)).hand.map(_.name), List("Cheap"))

  // --- Full board (3-7-6-1) ---

  def fullBoard(extra: List[CardInPlay] = Nil): List[CardInPlay] = List.tabulate(4)(i => inPlay(s"p1$i")) ++ extra

  test("on a full board the player first chooses a Character to trash; the card waits in hand meanwhile"):
    // the [On Play] card itself makes the 5th character, so the board is full when the effect resolves
    val s0 = run(play(playEffect(), p1 = player(hand = List(cheap), board = fullBoard())), Action.Pick(0))
    assertEquals(s0.pending.map(_.getClass.getSimpleName), Some("ChooseTrashToPlay"))
    assertEquals(p1(s0).hand.map(_.name), List("Cheap")) // still in hand during the question
    assertEquals(legalActions(s0).size, 5)
    val s = run(s0, Action.Select(P1, CardRef.Char("p12")))
    assert(!p1(s).board.exists(_.instanceId == "p12"))
    assertEquals(p1(s).board.size, 5)
    assertEquals(p1(s).trash, List(vanilla))
    played(s, "Cheap")

  test("that trash is rule processing, not a K.O.: [On K.O.] doesn't fire (3-7-6-1-1)"):
    val koCard = c("KO", abilities = List(Ability(Timing.OnKO, Effect.Draw(1))))
    val s0 = run(play(playEffect(), p1 = player(hand = List(cheap), board = fullBoard().init :+ inPlay("p1k", card = koCard))), Action.Pick(0))
    val s = run(s0, Action.Select(P1, CardRef.Char("p1k")))
    assertEquals(p1(s).hand, Nil)

  test("\"up to 2\": the board can fill up partway, then the second card asks"):
    val board3 = List.tabulate(3)(i => inPlay(s"p1$i")) // + the effect card = 4
    val s0 = play(playEffect(count = 2), p1 = player(hand = List(cheap, drawer), board = board3))
    val s1 = run(s0, Action.Pick(0), Action.Pick(1))
    assertEquals(s1.pending.map(_.getClass.getSimpleName), Some("ChooseTrashToPlay"))
    played(s1, "Cheap")
    val s2 = run(s1, Action.Select(P1, CardRef.Char("p10")))
    played(s2, "Drawer")
    assertEquals(p1(s2).board.size, 5)

  test("only your own Characters can be trashed to make room"):
    val s0 = run(play(playEffect(), p1 = player(hand = List(cheap), board = fullBoard())), Action.Pick(0))
    assertEquals(rejected(s0, Action.Select(P2, CardRef.Leader)), GameError.IllegalSelection(P2, CardRef.Leader))
    assertEquals(rejected(s0, Action.Select(P1, CardRef.Leader)), GameError.IllegalSelection(P1, CardRef.Leader))
    assertEquals(rejected(s0, Action.Pick(0)), GameError.NoDecision)

  // --- Order ---

  test("the played card's [On Play] waits until the rest of the effect is done (8-6-3)"):
    val effect = Effect.All(List(playEffect(), Effect.Draw(2)))
    val s0 = play(effect, p1 = player(hand = List(drawer)))
    val order = events(s0, Action.Pick(0)).collect {
      case CardsMoved(_, _, _, Destination.Field(_)) => "moved to field"
      case CharacterPlayed(_, _)                     => "played"
      case CardsDrawn(_, n)                          => s"draw $n"
    }
    assertEquals(order, List("moved to field", "played", "draw 2", "draw 1"))

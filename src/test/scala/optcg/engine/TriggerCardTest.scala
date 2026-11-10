package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import GameEvent.{CardsDrawn, EventActivated, TriggerCardTrashed}

// [Trigger] effects that use the card itself: "Play this card" and "Activate this card's [Main]"
// (10-1-5-3 "unless otherwise specified", 10-2-3-1-1)
class TriggerCardTest extends EngineSuite:

  // P1 attacks P2's Leader; P2's life is `life`, top first. Answers "no counter" and then Yes.
  def hit(life: List[Card], doubleAttack: Boolean = false, p2: Player = player()): GameState =
    val atk = Character("ATK", "Attacker", Set(Color.Red), cost = 4, power = 6000,
                        keywords = if doubleAttack then Set(Keyword.DoubleAttack) else Set.empty)
    run(midGame(p1 = player(board = List(inPlay("p1a", card = atk))), p2 = p2.copy(life = life)),
        Action.Attack(CardRef.Char("p1a"), CardRef.Leader), Action.NoCounter)
  def events(s: GameState, a: Action): List[GameEvent] = stepWithEvents(s, a).fold(e => fail(e.toString), _.events)

  val onPlayDraw = Ability(Timing.OnPlay, Effect.Draw(1))
  val playMe = Character("PM", "Play Me", Set(Color.Red), cost = 4, power = 5000, abilities = List(onPlayDraw),
                         trigger = Some(Effect.PlayThis))

  // --- Play this card ---

  test("\"Play this card\": the Character goes to the field without paying, and isn't trashed"):
    val s = run(hit(List(playMe), p2 = player(activeDon = 3)), Action.Yes)
    assertEquals(p2(s).board.map(_.card), List(playMe))
    assertEquals(p2(s).board.map(_.rested), List(false)) // active, as the card doesn't say otherwise (3-7-5)
    assertEquals((p2(s).trash, p2(s).resolving, p2(s).activeDon), (Nil, None, 3))
    assert(!events(hit(List(playMe)), Action.Yes).exists(_.isInstanceOf[TriggerCardTrashed]))

  test("its [On Play] fires, but only after all damage is done (8-6-2)"):
    val s0 = run(hit(List(playMe, playMe), doubleAttack = true), Action.Yes)
    assert(s0.pending.exists(_.isInstanceOf[Pending.LifeTrigger])) // the second life card first
    assertEquals(p2(s0).hand, Nil)                                 // no draw yet
    val s = run(s0, Action.No)
    assertEquals(p2(s).hand.size, 2)                               // the second card, then the draw

  test("on a full board it asks which Character to trash first (3-7-6-1); the card waits in no area"):
    val full = player(board = List.tabulate(5)(i => inPlay(s"p2$i")))
    val s0 = run(hit(List(playMe), p2 = full), Action.Yes)
    assert(s0.pending.exists(_.isInstanceOf[Pending.ChooseTrashToPlay]))
    assertEquals(p2(s0).resolving, Some(playMe))
    val s = run(s0, Action.Select(P2, CardRef.Char("p20")))
    assertEquals((p2(s).board.size, p2(s).board.last.card, p2(s).trash, p2(s).resolving), (5, playMe, List(vanilla), None))

  test("a Stage's \"Play this card\" puts it in the Stage area, trashing the one there"):
    val old = Stage("OLD", "Old Stage", Set(Color.Red), cost = 1)
    val ship = Stage("SHIP", "Ship", Set(Color.Red), cost = 3, trigger = Some(Effect.PlayThis))
    val s = run(hit(List(ship), p2 = player(stage = Some(StageInPlay("st0", old)))), Action.Yes)
    assertEquals((p2(s).stage.map(_.card), p2(s).trash, p2(s).resolving), (Some(ship), List(old), None))

  // --- Activate this card's [Main] ---

  val drawEvent = Event("EV", "Draw Event", Set(Color.Red), cost = 2,
    abilities = List(Ability(Timing.Main, Effect.Draw(2))), trigger = Some(Effect.ActivateThisMain))

  test("\"Activate this card's [Main]\": its [Main] resolves without paying, then the Event is trashed (10-2-3-1-1)"):
    val s0 = hit(List(drawEvent), p2 = player(activeDon = 1))
    val es = events(s0, Action.Yes)
    assert(es.contains(CardsDrawn(P2, 2)))
    assert(!es.exists(_.isInstanceOf[EventActivated])) // using an Event from the hand is card activation (8-5-2); this isn't
    val s = run(s0, Action.Yes)
    assertEquals((p2(s).hand.size, p2(s).trash, p2(s).activeDon), (2, List(drawEvent), 1))

  test("its [Main]'s own \"You may [cost]:\" still asks"):
    val costly = drawEvent.copy(abilities = List(Ability(Timing.Main, Effect.Draw(2), Nil, List(Cost.TrashFromHand(1)))))
    val s0 = run(hit(List(costly), p2 = player(hand = List(vanilla))), Action.Yes)
    assertEquals(s0.pending.map(_.decider), Some(P2))
    assertEquals(p2(s0).resolving, Some(costly))
    val s = run(s0, Action.Yes)
    assertEquals((p2(s).hand.size, p2(s).trash.toSet, p2(s).resolving), (2, Set(vanilla, costly), None))

  // --- When there's nothing to do ---

  test("on the wrong kind of card these do nothing, and the card is trashed as usual"):
    val eventPlay = Event("EP", "Unplayable", Set(Color.Red), cost = 1, trigger = Some(Effect.PlayThis))
    val charMain  = Character("CM", "No Main", Set(Color.Red), cost = 1, power = 1000, trigger = Some(Effect.ActivateThisMain))
    val noMain    = Event("NM", "Counter Only", Set(Color.Red), cost = 1,
      abilities = List(Ability(Timing.Counter, Effect.Draw(1))), trigger = Some(Effect.ActivateThisMain))
    for card <- List(eventPlay, charMain, noMain) do
      val s = run(hit(List(card)), Action.Yes)
      assertEquals((p2(s).trash, p2(s).board, p2(s).hand, p2(s).resolving), (List(card), Nil, Nil, None), card.id)

  test("outside a [Trigger] (nothing in no area) they do nothing"):
    val odd = Character("ODD", "Odd", Set(Color.Red), cost = 1, power = 1000,
                        abilities = List(Ability(Timing.OnPlay, Effect.All(List(Effect.PlayThis, Effect.ActivateThisMain)))))
    val s = run(midGame(p1 = player(hand = List(odd))), Action.PlayCharacter("ODD"))
    assertEquals((p1(s).board.size, p1(s).hand, s.pending), (1, Nil, None))

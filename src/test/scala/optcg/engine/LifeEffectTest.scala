package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import GameEvent.*

// Damage dealt by effects (4-6-1), moving cards in and out of Life, face-up Life cards (3-10-2-1) and
// looking at Life (3-10-3)
class LifeEffectTest extends EngineSuite:

  def onPlay(effect: Effect): Character =
    Character("EFF", "Effect", Set(Color.Red), cost = 1, power = 2000, abilities = List(Ability(Timing.OnPlay, effect)))
  def played(effect: Effect, p1: Player = player(), p2: Player = player()): GameState =
    run(midGame(p1 = p1.copy(hand = onPlay(effect) :: p1.hand), p2 = p2), Action.PlayCharacter("EFF"))
  val drawTrig = Character("TR", "Lucky", Set(Color.Red), cost = 1, power = 1000, trigger = Some(Effect.Draw(1)))

  // --- Damage dealt by an effect (4-6-1, 4-6-2, 4-6-3) ---

  test("\"deal 1 damage to your opponent's Leader\": the same Life-card question as in battle"):
    val s0 = played(Effect.DealDamage(Side.Opponents, 1), p2 = player().withLife(List(drawTrig, vanilla)))
    assertEquals(s0.pending.map(p => (p.decider, p.question)), Some((P2, Question.LifeCard(drawTrig, 0))))
    assertEquals(events(s0, TakeLife), List(LeaderDamaged(P2, 1, banished = false)))
    val triggered = run(s0, Action.Yes) // its [Trigger] instead of taking it (4-6-3)
    assertEquals((p2(triggered).trash, p2(triggered).hand.size), (List(drawTrig), 1))

  test("damage to a Leader at 0 Life: that player loses (9-2-1-1)"):
    val s = played(Effect.DealDamage(Side.Opponents, 1), p2 = player(life = 0))
    assertEquals(s.result, Some(GameResult.Winner(P1)))

  test("the rest of the effect stays its controller's after the damaged player answers"):
    // "Deal 1 damage to your opponent's Leader. Then, draw 1 card.": P1 draws, not P2
    val s0 = played(Effect.All(List(Effect.DealDamage(Side.Opponents, 1), Effect.Draw(1))))
    val s = run(s0, TakeLife)
    assertEquals((p1(s).hand.size, p2(s).hand.size), (1, 1)) // P1's draw, P2's Life card

  // --- Moving cards in and out of Life ---

  test("add the top Life card to your hand: no [Trigger], and the card is revealed (11-2-1)"):
    val s0 = midGame(p1 = player(hand = List(onPlay(Effect.Move(Zone.Life, Destination.Hand, 1, upTo = false)))).withLife(List(drawTrig, vanilla)))
    val o = stepWithEvents(s0, Action.PlayCharacter("EFF")).fold(e => fail(e.toString), identity)
    assertEquals(o.state.pending, None)
    assert(o.events.contains(CardsMoved(P1, List(drawTrig), Zone.Life, Destination.Hand)))
    assertEquals((p1(o.state).hand, p1(o.state).lifeCards), (List(drawTrig), List(vanilla)))

  test("trash up to 1 card from the top of your opponent's Life cards: a \"you may\""):
    val s0 = played(Effect.Move(Zone.Life, Destination.Trash, 1, upTo = true, whose = Side.Opponents))
    assertEquals(choices(s0), List(Action.Yes, Action.No))
    assertEquals((p2(run(s0, Action.Yes)).life.size, p2(run(s0, Action.Yes)).trash.size), (4, 1))
    assertEquals(p2(run(s0, Action.No)).life.size, 5)

  test("the top card of your deck to the top of your Life, face-up: open to both (3-10-2-1)"):
    val s = played(Effect.Move(Zone.DeckTop, Destination.LifeTop(faceUp = true), 1, upTo = false), p1 = player().copy(deck = List(big, vanilla)))
    assertEquals(p1(s).life.head, InLife(big, faceUp = true))
    for viewer <- PlayerId.values do
      assertEquals(viewFor(s, viewer).players(P1).life.take(2), List(Some(big), None))

  test("a card from your hand onto your Life, face-down"):
    val s0 = played(Effect.Move(Zone.Hand, Destination.LifeTop(faceUp = false), 1, upTo = false), p1 = player(hand = List(big)))
    val s = run(s0, Action.Pick(0))
    assertEquals((p1(s).life.head, p1(s).life.size, p1(s).hand), (InLife(big), 6, Nil))
    assertEquals(viewFor(s, P2).players(P1).life.head, None)

  test("damage takes a face-up Life card like any other"):
    val s0 = played(Effect.DealDamage(Side.Opponents, 1), p2 = player().copy(life = List(InLife(big, faceUp = true), InLife(vanilla))))
    assertEquals(p2(run(s0, TakeLife)).hand, List(big))

  // --- Looking at Life (3-10-3, 11-3-1) ---

  val look2 = Effect.LookAtLife(Side.Opponents, 2)

  test("look at the top 2 of your opponent's Life cards and place them: only you see which"):
    val life = List(InLife(drawTrig), InLife(big, faceUp = true), InLife(vanilla))
    val s0 = played(look2, p2 = player().copy(life = life))
    assertEquals(s0.pending.map(_.decider), Some(P1))
    assertEquals(viewFor(s0, P2).pending, Some(PendingView.Secret(P1, SecretQuestion.ArrangeLife(P2, 2))))
    assertEquals(p2(s0).life, life) // they stay in the Life area while looked at (11-3-2)
    assertEquals(choices(s0), List(Action.PlaceLife(0, true), Action.PlaceLife(0, false), Action.PlaceLife(1, true), Action.PlaceLife(1, false)))
    // the trigger card to the bottom, then the face-up one on top
    val o = stepWithEvents(run(s0, Action.PlaceLife(0, false)), Action.PlaceLife(0, true)).fold(e => fail(e.toString), identity)
    assertEquals(p2(o.state).life, List(InLife(big, faceUp = true), InLife(vanilla), InLife(drawTrig))) // sides kept (3-10-3)
    assertEquals(o.events, List(LifeArranged(P2, 1, 1)))

  test("several on top: the last placed ends on top"):
    val s0 = played(Effect.LookAtLife(Side.Yours, 2), p1 = player().withLife(List(drawTrig, big, vanilla)))
    val s = run(s0, Action.PlaceLife(0, true), Action.PlaceLife(0, true)) // drawTrig, then big
    assertEquals(p1(s).lifeCards, List(big, drawTrig, vanilla))

  test("looking at an empty Life asks nothing"):
    assertEquals(played(look2, p2 = player(life = 0)).pending, None)

  test("card text"):
    def text(e: Effect) = optcg.driver.showEffect(e, "This Character")
    assertEquals(text(Effect.DealDamage(Side.Opponents, 1)), "Deal 1 damage to your opponent's Leader.")
    assertEquals(text(Effect.Move(Zone.Life, Destination.Hand, 1, upTo = false)), "Add 1 card from the top of your Life cards to your hand.")
    assertEquals(text(Effect.Move(Zone.DeckTop, Destination.LifeTop(faceUp = true), 1, upTo = true)),
                 "Add up to 1 card from the top of your deck to the top of your Life cards face-up.")

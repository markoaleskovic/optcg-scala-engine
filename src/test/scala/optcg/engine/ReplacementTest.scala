package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import GameEvent.*

// Replacement effects (8-1-3-4): "if <a card> would be K.O.'d / removed from the field, <...> instead"
class ReplacementTest extends EngineSuite:

  def replacing(id: String, r: Replacement, power: Int = 3000): Character =
    Character(id, id, Set(Color.Red), cost = 2, power = power, permanents = List(Permanent(PermanentEffect.Replace(r))))
  val trashInstead = Replacement(Situation.KOd(Target.This, KOCause.Any), Instead.Pay(List(Cost.TrashFromHand(1))))
  val koDraw = Ability(Timing.OnKO, Effect.Draw(1))

  // P1's Leader (with 1 DON!!: 6000) attacks P2's rested `card` at "p2x"; P2 passes on counters
  def battleKO(card: Character, p2: Player => Player = identity): GameState =
    val defender = p2(player(board = List(inPlay("p2x", card = card, rested = true))))
    run(midGame(p1 = player(leaderDon = 1), p2 = defender), Action.Attack(CardRef.Leader, CardRef.Char("p2x")), Action.NoCounter)
  val p2x = CardRef.Char("p2x")

  test("\"if this would be K.O.'d, you may trash 1 card from your hand instead\": its owner chooses"):
    val s0 = battleKO(replacing("RP", trashInstead), _.copy(hand = List(vanilla)))
    assertEquals((s0.pending.map(_.decider), choices(s0)), (Some(P2), List(Action.ChooseOption(0), Action.ChooseOption(1))))
    val kept = run(s0, Action.ChooseOption(0), Action.Pick(0))
    assertEquals((p2(kept).board.map(_.instanceId.text), p2(kept).trash), (List("p2x"), List(vanilla)))
    val declined = run(s0, Action.ChooseOption(1)) // 8-1-3-4-1
    assertEquals((p2(declined).board, p2(declined).hand), (Nil, List(vanilla)))

  test("a replacement that can't be carried out isn't offered (8-1-3-4-5)"):
    val s = battleKO(replacing("RP", trashInstead)) // an empty hand
    assertEquals((s.pending, p2(s).board), (None, Nil))

  test("a cost only the hand's owner can check: the question comes either way, so it doesn't give the hand away (C10)"):
    val trashEvent = Instead.Pay(List(Cost.TrashFromHand(1, List(Predicate.OfCategory(Category.Event)))))
    val card = replacing("RH", Replacement(Situation.KOd(Target.This, KOCause.Any), trashEvent))
    val ev = Event("EV1", "An Event", Set(Color.Red), cost = 1)
    val has  = battleKO(card, _.copy(hand = List(ev)))
    val lacks = battleKO(card, _.copy(hand = List(vanilla)))
    assertEquals(viewFor(has, P1).pending, viewFor(lacks, P1).pending) // P1 sees the same question
    assertEquals(choices(has), List(Action.ChooseOption(0), Action.ChooseOption(1)))
    assertEquals(choices(lacks), List(Action.ChooseOption(1)))        // only "don't replace it"
    assertEquals(rejected(lacks, Action.ChooseOption(0)), GameError.CantPayCost)
    assertEquals(p2(run(lacks, Action.ChooseOption(1))).board, Nil)
    assertEquals(battleKO(card).pending, None) // an empty hand: both players can see it can't be paid (8-1-3-4-5)

  test("a mandatory one replaces without asking; K.O.'d into the deck, [On K.O.] doesn't activate (8-4-5)"):
    val toDeck = Replacement(Situation.KOd(Target.This, KOCause.Any), Instead.SendTo(Destination.DeckBottom), optional = false)
    val card = replacing("RD", toDeck).copy(abilities = List(koDraw))
    val o = stepWithEvents(run(midGame(p1 = player(leaderDon = 1), p2 = player(board = List(inPlay("p2x", card = card, rested = true)))),
                               Action.Attack(CardRef.Leader, p2x)), Action.NoCounter).fold(e => fail(e.toString), identity)
    assertEquals((p2(o.state).board, p2(o.state).deck.last, p2(o.state).hand), (Nil, card, Nil)) // no draw from [On K.O.]
    assert(o.events.exists { case MovedFromField(P2, c, Destination.DeckBottom, true) => c.card == card; case _ => false })

  test("a K.O. sent to the trash anyway is a K.O., and [On K.O.] activates"):
    val toTrash = Replacement(Situation.KOd(Target.This, KOCause.Any), Instead.SendTo(Destination.Trash), optional = false)
    val s = battleKO(replacing("RT", toTrash).copy(abilities = List(koDraw)))
    assertEquals(p2(s).hand.size, 1)

  test("the cause matters: \"in battle\" doesn't replace an effect's K.O., \"by your opponent's effect\" only theirs"):
    val inBattle = replacing("RB", trashInstead.copy(when = Situation.KOd(Target.This, KOCause.Battle)))
    val byEffect = Effect.KO(Target.AllMatching(CardFilter(Side.Opponents, Set(Kind.Character))))
    def koByEffect(card: Character) =
      run(midGame(p1 = player(hand = List(Character("EFF", "Effect", Set(Color.Red), cost = 1, power = 1000,
            abilities = List(Ability(Timing.OnPlay, byEffect))))), p2 = player(hand = List(vanilla), board = List(inPlay("p2x", card = card)))),
          Action.PlayCharacter("EFF"))
    assertEquals(koByEffect(inBattle).pending, None)
    val byOpponent = replacing("RO", trashInstead.copy(when = Situation.KOd(Target.This, KOCause.OpponentsEffect)))
    assertEquals(koByEffect(byOpponent).pending.map(_.decider), Some(P2))
    assertEquals(battleKO(byOpponent, _.copy(hand = List(vanilla))).pending, None)

  test("\"if this would be removed from the field by your opponent's effect, you may rest it instead\": a return too"):
    val stays = replacing("RS", Replacement(Situation.RemovedByOpponent(Target.This), Instead.Pay(List(Cost.RestThis))))
    val bounce = Character("EFF", "Effect", Set(Color.Red), cost = 1, power = 1000, abilities = List(Ability(Timing.OnPlay,
      Effect.ReturnToHand(Target.AllMatching(CardFilter(Side.Opponents, Set(Kind.Character)))))))
    val s0 = run(midGame(p1 = player(hand = List(bounce)), p2 = player(board = List(inPlay("p2x", card = stays)))), Action.PlayCharacter("EFF"))
    val s = run(s0, Action.ChooseOption(0))
    assertEquals((p2(s).board.map(c => (c.instanceId.text, c.rested)), p2(s).hand), (List(("p2x", true)), Nil)) // the rest is P2's (8-1-3-4-7)

  test("several: the card's own first, then the turn player's, then the other's; none twice (8-1-3-4-2, 8-1-3-4-3)"):
    // P2's Character has its own; P1 (the turn player) has one for P2's Characters; P2's Leader has one too
    val theirs = Target.AllMatching(CardFilter(Side.Opponents, Set(Kind.Character)))
    val mine   = Target.AllMatching(CardFilter(Side.Yours, Set(Kind.Character)))
    val p1Repl = replacing("P1R", Replacement(Situation.KOd(theirs, KOCause.Any), Instead.SendTo(Destination.DeckBottom)))
    val p2Leader = leader.copy(permanents = List(Permanent(PermanentEffect.Replace(trashInstead.copy(when = Situation.KOd(mine, KOCause.Any))))))
    val s0 = run(midGame(p1 = player(leaderDon = 1, board = List(inPlay("p1r", card = p1Repl))),
                         p2 = player(hand = List(vanilla, vanilla), board = List(inPlay("p2x", card = replacing("OWN", trashInstead), rested = true)))
                                .withLeader(p2Leader)),
                 Action.Attack(CardRef.Leader, p2x), Action.NoCounter)
    def asked(s: GameState) = s.pending.map(p => (p.decider, p.rest.source))
    assertEquals(asked(s0), Some((P2, p2x)))                       // its own
    val s1 = run(s0, Action.ChooseOption(1))
    assertEquals(asked(s1), Some((P1, CardRef.Char("p1r"))))       // then the turn player's
    val s2 = run(s1, Action.ChooseOption(1))
    assertEquals(asked(s2), Some((P2, CardRef.Leader)))            // then the other player's
    val s3 = run(s2, Action.ChooseOption(1))
    assertEquals((s3.pending, p2(s3).board), (None, Nil))          // all declined: K.O.'d, nothing offered twice

  test("several mandatory ones of one player: they choose which, but can't decline"):
    val mine = Target.AllMatching(CardFilter(Side.Yours, Set(Kind.Character)))
    def toBottom(id: String) = replacing(id, Replacement(Situation.KOd(mine, KOCause.Any), Instead.SendTo(Destination.DeckBottom), optional = false))
    val s = battleKO(vanilla, p => p.copy(board = p.board ++ List(inPlay("p2a", card = toBottom("MA")), inPlay("p2b", card = toBottom("MB")))))
    assertEquals(choices(s), List(Action.ChooseOption(0), Action.ChooseOption(1)))

  test("what replaces it is the replacement's card's effect: \"rest this card instead\" rests that card (8-1-3-4-7)"):
    val mine = Target.AllMatching(CardFilter(Side.Yours, Set(Kind.Character)))
    def guard(id: String) = replacing(id, Replacement(Situation.KOd(mine, KOCause.Any), Instead.Pay(List(Cost.RestThis))))
    val s0 = battleKO(vanilla, p => p.copy(board = p.board ++ List(inPlay("p2a", card = guard("GA")), inPlay("p2b", card = guard("GB")))))
    val s = run(s0, Action.ChooseOption(1)) // GB's
    assertEquals(p2(s).board.map(c => (c.instanceId.text, c.rested)), List(("p2x", true), ("p2a", false), ("p2b", true)))

  test("\"removed by your opponent's effect\" doesn't cover your own effects"):
    val stays = replacing("RS", Replacement(Situation.RemovedByOpponent(Target.This), Instead.Pay(List(Cost.RestThis))))
    val bounceMine = Character("EFF", "Effect", Set(Color.Red), cost = 1, power = 1000, abilities = List(Ability(Timing.OnPlay,
      Effect.ReturnToHand(Target.AllMatching(CardFilter(Side.Yours, Set(Kind.Character)))))))
    val s = run(midGame(p1 = player(hand = List(bounceMine), board = List(inPlay("p1s", card = stays)))), Action.PlayCharacter("EFF"))
    assertEquals((s.pending, p1(s).board, p1(s).hand.toSet), (None, Nil, Set[Card](stays, bounceMine)))

  test("\"can't be K.O.'d\" is checked first: no replacement is needed"):
    val s0 = midGame(p1 = player(leaderDon = 1), p2 = player(hand = List(vanilla), board = List(inPlay("p2x", card = replacing("RP", trashInstead), rested = true))))
      .copy(modifiers = List(Modifier(P2, p2x, Change.Cant(Restriction.BeKOdInBattle), Expiry.EndOfTurn(3))))
    val s = run(s0, Action.Attack(CardRef.Leader, p2x), Action.NoCounter)
    assertEquals((s.pending, p2(s).board.size), (None, 1))

  test("card text"):
    assertEquals(optcg.driver.showPermanent(Permanent(PermanentEffect.Replace(trashInstead.copy(when = Situation.KOd(Target.This, KOCause.OpponentsEffect)))), "This Character"),
                 "If this Character would be K.O.'d by your opponent's effect, you may trash 1 card from your hand instead.")
    assertEquals(optcg.driver.showReplacement(Replacement(Situation.RemovedByOpponent(Target.This), Instead.SendTo(Destination.DeckBottom), optional = false), "This Character"),
                 "If this Character would be removed from the field by your opponent's effect, place it at the bottom of its owner's deck instead.")

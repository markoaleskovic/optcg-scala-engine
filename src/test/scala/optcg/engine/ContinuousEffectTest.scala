package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}

// Continuous effects other than power (8-1-4-2): keywords gained for a while, "can't" effects on cards
// (1-3-3) and on players (4-7-2), and how long they last (6-2-1, 6-6-1-3, 7-1-5-3)
class ContinuousEffectTest extends EngineSuite:

  def onPlay(effect: Effect): Character =
    Character("EFF", "Effect", Set(Color.Red), cost = 1, power = 2000, abilities = List(Ability(Timing.OnPlay, effect)))
  val newChar = Target.Choose(CardFilter(Side.Yours, Set(Kind.Character)), 1, upTo = false)
  val theirChar = Target.Choose(CardFilter(Side.Opponents, Set(Kind.Character)), 1, upTo = false)
  def effRef(s: GameState): CardRef = CardRef.Char(p1(s).board.find(_.card.id == "EFF").get.instanceId)

  // P1 plays a card whose [On Play] is `effect` in turn 3; P2 has one active Character "p2a"
  def played(effect: Effect, p1: Player = player(), p2: Player = player(board = List(inPlay("p2a")))): GameState =
    run(midGame(p1 = p1.copy(hand = onPlay(effect) :: p1.hand), p2 = p2), Action.PlayCharacter("EFF"))

  // --- Keywords gained for a while ---

  test("gaining [Rush] for this turn lets the new Character attack, and it ends in the End Phase"):
    val s = played(Effect.Gain(Target.This, Keyword.Rush, Duration.ThisTurn))
    assert(hasKeyword(s, P1, effRef(s), Keyword.Rush))
    assert(attacks(s).exists(_.attacker == effRef(s)))
    val later = run(s, Action.EndTurn)
    assert(!hasKeyword(later, P1, effRef(s), Keyword.Rush))

  test("a gained [Blocker] can block; the view shows the keyword"):
    val s0 = played(Effect.Gain(Target.This, Keyword.Blocker, Duration.ThroughOpponentsNextTurn))
    val s = run(s0, Action.EndTurn, Action.Attack(CardRef.Leader, CardRef.Leader)) // P2 attacks in turn 4
    assert(choices(s).contains(Action.Block(effRef(s0) match { case CardRef.Char(id) => id; case _ => "" })))
    assert(viewFor(s, P2).players(P1).keywords(effRef(s0)).contains(Keyword.Blocker))

  // --- Durations: fixed when applied (6-2-1) ---

  test("\"until the start of your next turn\" lasts through the opponent's turn and ends in the Refresh Phase (6-2-1)"):
    val s = played(Effect.Forbid(theirChar, Restriction.Attack, Duration.UntilYourNextTurn))
    assertEquals(s.modifiers.map(_.until), List(Expiry.StartOfTurn(5)))
    val theirTurn = run(s, Action.EndTurn)
    assert(!attacks(theirTurn).exists(_.attacker == CardRef.Char("p2a")))
    val myTurn = run(theirTurn, Action.EndTurn)
    assertEquals(myTurn.modifiers, Nil)

  test("\"until the end of your opponent's next turn\" ends in that turn's End Phase"):
    val s = played(Effect.Forbid(theirChar, Restriction.Attack, Duration.ThroughOpponentsNextTurn))
    assertEquals(s.modifiers.map(_.until), List(Expiry.EndOfTurn(4)))
    assertEquals(run(s, Action.EndTurn).modifiers.size, 1)
    assertEquals(run(s, Action.EndTurn, Action.EndTurn).modifiers, Nil)

  test("\"next turn\" never means the current one: the same effect from the other player, in the turn player's turn"):
    // in turn 3 (P1's), P1's next turn is 5 and P2's is 4
    val s = midGame()
    assertEquals((nextTurnOf(s, P1), nextTurnOf(s, P2)), (5, 4))
    assertEquals(expiryOf(s, P2, Duration.ThroughOpponentsNextTurn), Some(Expiry.EndOfTurn(5)))
    assertEquals(expiryOf(s, P2, Duration.UntilYourNextTurn), Some(Expiry.StartOfTurn(4)))

  test("\"during this battle\" outside a battle means nothing, so nothing is chosen"):
    val s = played(Effect.Gain(newChar, Keyword.Blocker, Duration.ThisBattle))
    assertEquals((s.pending, s.modifiers), (None, Nil))

  // --- "Can't" on cards (1-3-3) ---

  test("can't be K.O.'d in battle: it loses the battle and stays"):
    val s0 = midGame(p2 = player(board = List(inPlay("p2a", rested = true))))
      .copy(modifiers = List(Modifier(P2, CardRef.Char("p2a"), Change.Cant(Restriction.BeKOdInBattle), Expiry.EndOfTurn(3))))
    val s = run(s0, Action.Attack(CardRef.Leader, CardRef.Char("p2a")), Action.NoCounter)
    assertEquals(p2(s).board.map(_.instanceId.text), List("p2a"))

  test("can't be K.O.'d by effects: a K.O. effect leaves it, but a battle still K.O.s it"):
    val guarded = Modifier(P2, CardRef.Char("p2a"), Change.Cant(Restriction.BeKOdByEffects), Expiry.EndOfTurn(3))
    val ko = run(midGame(p1 = player(hand = List(onPlay(Effect.KO(theirChar)))), p2 = player(board = List(inPlay("p2a"))))
                   .copy(modifiers = List(guarded)), Action.PlayCharacter("EFF"))
    assertEquals(p2(ko).board.map(_.instanceId.text), List("p2a"))
    val battle = run(midGame(p2 = player(board = List(inPlay("p2a", rested = true)))).copy(modifiers = List(guarded)),
                     Action.Attack(CardRef.Leader, CardRef.Char("p2a")), Action.NoCounter)
    assertEquals(p2(battle).board, Nil)

  test("a Leader can be forbidden to attack too"):
    val s = midGame().copy(modifiers = List(Modifier(P1, CardRef.Leader, Change.Cant(Restriction.Attack), Expiry.EndOfTurn(3))))
    assertEquals(rejected(s, Action.Attack(CardRef.Leader, CardRef.Leader)), GameError.IllegalAttacker(CardRef.Leader))

  // --- Permanent keywords and "can't" ---

  test("a permanent effect can give a keyword or a \"can't\", while its conditions hold"):
    val rushWithDon = Character("PR", "Permanent", Set(Color.Red), cost = 1, power = 2000, permanents = List(
      Permanent(PermanentEffect.Gains(Target.This, Keyword.Rush), List(Condition.DonAtLeast(1))),
      Permanent(PermanentEffect.Cant(Target.This, Restriction.BeKOdByEffects))))
    val s = midGame(p1 = player(board = List(inPlay("p1a", card = rushWithDon))))
    assert(!hasKeyword(s, P1, CardRef.Char("p1a"), Keyword.Rush))
    val withDon = run(s, Action.AttachDon(CardRef.Char("p1a")))
    assert(hasKeyword(withDon, P1, CardRef.Char("p1a"), Keyword.Rush))
    assert(cant(s, P1, CardRef.Char("p1a"), Restriction.BeKOdByEffects))

  // --- "Can't play" on a player (4-7-2) ---

  val cheapCharacters = PlayerCant.PlayCards(List(Predicate.OfCategory(Category.Character), Predicate.CostAtMost(2)))
  val noCheapPlays = Effect.ForbidPlayer(Side.Opponents, cheapCharacters, Duration.ThroughOpponentsNextTurn)

  test("\"your opponent can't play Characters with a cost of 2 or less\": not from the hand, until it ends (4-7-2)"):
    val s0 = played(noCheapPlays, p2 = player(hand = List(vanilla, big)))
    assertEquals(s0.restrictions, List(PlayerRestriction(P2, cheapCharacters, Expiry.EndOfTurn(4))))
    val theirTurn = run(s0, Action.EndTurn)
    assertEquals(rejected(theirTurn, Action.PlayCharacter("VAN")), GameError.CantBePlayed("VAN"))
    assert(!choices(theirTurn).contains(Action.PlayCharacter("VAN")))
    assert(choices(theirTurn).contains(Action.PlayCharacter("BIG"))) // cost 5: allowed
    val over = run(theirTurn, Action.EndTurn, Action.EndTurn)
    assertEquals(over.restrictions, Nil)

  test("it's in both players' views"):
    val s = played(noCheapPlays)
    assertEquals(viewFor(s, P2).restrictions, s.restrictions)

  // --- Card text ---

  test("card text for gained keywords, \"can't\" and the durations"):
    assertEquals(optcg.driver.showEffect(Effect.Gain(Target.This, Keyword.Blocker, Duration.ThroughOpponentsNextTurn), "This Character"),
                 "This Character gains [Blocker] until the end of your opponent's next turn.")
    assertEquals(optcg.driver.showEffect(Effect.Forbid(Target.Choose(CardFilter(Side.Opponents, Set(Kind.Character)), 1, upTo = true), Restriction.Attack, Duration.UntilYourNextTurn), "This Character"),
                 "Up to 1 of your opponent's Characters can't attack until the start of your next turn.")
    assertEquals(optcg.driver.showEffect(noCheapPlays, "This Character"),
                 "Your opponent can't play Character cards with a cost of 2 or less until the end of your opponent's next turn.")
    assertEquals(optcg.driver.showPermanent(Permanent(PermanentEffect.Cant(Target.This, Restriction.BeKOdInBattle)), "This Character"),
                 "This Character can't be K.O.'d in battle.")

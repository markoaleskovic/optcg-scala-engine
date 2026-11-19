package optcg.driver

import optcg.model.*
import optcg.engine.*

// How the driver presents pending decisions
class RenderTest extends EngineSuite:

  // What the driver shows (Main.screenFor, from a Game): the acting player's view. Tests build states
  // by hand, which can't become a Game, so this takes the view the same way.
  def seen(s: GameState): PlayerView = viewFor(s, actingPlayer(s))

  test("\"you may\" card text"):
    assertEquals(showEffect(Effect.May(Effect.Draw(1)), "This Character"), "You may: Draw 1 card.")

  test("a pending question names its card and the effect behind Yes"):
    val card = Character("MAY", "Lookout", Set(Color.Red), cost = 1, power = 1000,
      abilities = List(Ability(Timing.OnPlay, Effect.May(Effect.Draw(1)))))
    val s = run(midGame(p1 = player(hand = List(card))), Action.PlayCharacter("MAY"))
    val id = p1(s).board.head.instanceId
    assertEquals(describe(seen(s), Action.Yes), "Yes: Draw 1 card.")
    assertEquals(describe(seen(s), Action.No), "No")
    assert(render(seen(s)).contains(s"DECISION for P1: an effect of Lookout [$id] asks \"you may\""))

  test("chosen-target card text"):
    val f = CardFilter(Side.Opponents, Set(Kind.Character), List(Predicate.HasType(CardType.Navy), Predicate.CostAtMost(3)))
    assertEquals(showEffect(Effect.PowerMod(Target.Choose(f, 1, upTo = true), -2000, Duration.ThisTurn), "This Character"),
      "Up to 1 of your opponent's {Navy} type Characters with a cost of 3 or less gains -2000 power during this turn.")
    assertEquals(showEffect(Effect.PowerMod(Target.AllMatching(CardFilter(Side.Yours)), 1000, Duration.ThisTurn), "This Character"),
      "All of your Characters gain +1000 power during this turn.")

  test("K.O. / Rest / Return to hand card text"):
    val opp = CardFilter(Side.Opponents, Set(Kind.Character), List(Predicate.CostAtMost(3)))
    assertEquals(showEffect(Effect.KO(Target.Choose(opp, 1, upTo = true)), "This Character"),
      "K.O. up to 1 of your opponent's Characters with a cost of 3 or less.")
    assertEquals(showEffect(Effect.Rest(Target.YourLeader), "This Character"), "Rest your Leader.")
    assertEquals(showEffect(Effect.ReturnToHand(Target.Choose(CardFilter(Side.Either), 1, upTo = false)), "This Character"),
      "Return 1 Character to the owner's hand.")
    assertEquals(showEffect(Effect.KO(Target.Choose(CardFilter(Side.Either, Set(Kind.Character), List(Predicate.Rested)), 2, upTo = true)), "This Character"),
      "K.O. up to 2 rested Characters.")

  test("conditions read as brackets in front, or as an \"If ...,\" clause"):
    val navyLeader = Condition.LeaderMatches(List(Predicate.HasType(CardType.Navy)))
    val a = Ability(Timing.OnPlay, Effect.Draw(1), List(Condition.DonAtLeast(1), navyLeader))
    assertEquals(showAbility(a, "This Character"), "[DON!! x1] [On Play] If your Leader has the {Navy} type, draw 1 card.")
    val twoNavy = Condition.CountAtLeast(CardFilter(Side.Yours, Set(Kind.Character), List(Predicate.HasType(CardType.Navy))), 2)
    assertEquals(showEffect(Effect.All(List(Effect.Draw(1), Effect.If(List(twoNavy), Effect.Draw(1)))), "This Character"),
      "Draw 1 card. Then, if you have 2 or more {Navy} type Characters, draw 1 card.")
    assertEquals(showCondition(Condition.LeaderMatches(List(Predicate.Named("Nami")))), "your Leader is [Nami]")

  test("ordering options name the card and the ability"):
    val two = Character("TWO", "Twin", Set(Color.Red), cost = 1, power = 1000,
      abilities = List(Ability(Timing.OnPlay, Effect.Draw(1)), Ability(Timing.OnPlay, Effect.Draw(2))))
    val s = run(midGame(p1 = player(hand = List(two))), Action.PlayCharacter("TWO"))
    val id = p1(s).board.head.instanceId
    assertEquals(describe(seen(s), Action.ResolveFirst(1)), s"Resolve first: Twin [$id]: [On Play] Draw 2 cards.")

  test("search and trash-from-top card text"):
    val search = Effect.LookAtTop(5, Take(1, List(Predicate.HasType(CardType.Navy), Predicate.OfCategory(Category.Character),
      Predicate.Not(Predicate.Named("Nami")))), Placement.Bottom)
    assertEquals(showEffect(search, "This Character"),
      "Look at 5 cards from the top of your deck; reveal up to 1 {Navy} type Character card other than [Nami] and add it to your hand. Then, place the rest at the bottom of your deck in any order.")
    assertEquals(showEffect(Effect.LookAtTop(3, Take(0), Placement.Top), "This Character"),
      "Look at 3 cards from the top of your deck. Then, place the rest at the top of your deck in any order.")
    assertEquals(showEffect(Effect.TrashFromTop(2), "This Character"), "Trash 2 cards from the top of your deck.")

  test("hand and trash card text"):
    assertEquals(showEffect(Effect.Move(Zone.Hand, Destination.Trash, 1, upTo = false), "This Character"), "Trash 1 card from your hand.")
    assertEquals(showEffect(Effect.Move(Zone.Hand, Destination.Trash, 1, upTo = false, whose = Side.Opponents), "This Character"),
      "Your opponent trashes 1 card from their hand.")
    assertEquals(showEffect(Effect.Move(Zone.Trash, Destination.Hand, 1, upTo = true, List(Predicate.HasType(CardType.Navy))), "This Character"),
      "Add up to 1 {Navy} type card from your trash to your hand.")
    assertEquals(showEffect(Effect.Move(Zone.Hand, Destination.DeckBottom, 2, upTo = false), "This Character"),
      "Place 2 cards from your hand at the bottom of your deck.")

  test("play-by-effect card text"):
    val e = Effect.Move(Zone.Hand, Destination.Field(rested = false), 1, upTo = true, List(Predicate.CostAtMost(3)))
    assertEquals(showEffect(e, "This Character"), "Play up to 1 Character card with a cost of 3 or less from your hand.")
    val t = Effect.Move(Zone.Trash, Destination.Field(rested = true), 1, upTo = true, List(Predicate.HasType(CardType.Navy)))
    assertEquals(showEffect(t, "This Character"), "Play up to 1 {Navy} type Character card from your trash rested.")

  test("cost card text"):
    val a = Ability(Timing.OnPlay, Effect.Draw(2), Nil, List(Cost.TrashFromHand(1), Cost.RestThis))
    assertEquals(showAbility(a, "This Character"), "[On Play] You may trash 1 card from your hand and rest this Character: Draw 2 cards.")
    assertEquals(showAbility(Ability(Timing.WhenAttacking, Effect.Draw(1), Nil, List(Cost.RestDon(2))), "This Leader"),
      "[When Attacking] You may ②: Draw 1 card.")
    assertEquals(showCost(Cost.DonMinus(1), "This Character"), "DON!! −1")

  test("[Once Per Turn] card text"):
    val a = Ability(Timing.OnOpponentsAttack, Effect.Draw(1), Nil, List(Cost.RestDon(1)), oncePerTurn = true)
    assertEquals(showAbility(a, "This Character"), "[On Your Opponent's Attack] [Once Per Turn] You may ①: Draw 1 card.")

  test("[Activate: Main] card text and action"):
    val a = Ability(Timing.ActivateMain, Effect.Draw(1), Nil, List(Cost.RestDon(1)), oncePerTurn = true)
    assertEquals(showAbility(a, "This Leader"), "[Activate: Main] [Once Per Turn] ①: Draw 1 card.")
    val s = midGame(p1 = player().withLeader(leader.copy(abilities = List(a))))
    assertEquals(describe(seen(s), Action.Activate(CardRef.Leader, 0)), "Activate Leader Test Leader: [Activate: Main] [Once Per Turn] ①: Draw 1 card.")

  test("[Main] Event and add-DON!! text, the action and the log"):
    val ev = Event("EV", "Big Event", Set(Color.Red), cost = 2, abilities = List(Ability(Timing.Main,
      Effect.All(List(Effect.Draw(1), Effect.AddDon(1, rested = true))), Nil, List(Cost.TrashFromHand(1)))))
    assertEquals(cardText(ev), List(
      "[Main] You may trash 1 card from your hand: Draw 1 card. Then, add up to 1 DON!! card from your DON!! deck and rest it."))
    assertEquals(showEffect(Effect.AddDon(2, rested = false, upTo = false), "This Character"),
                 "Add 2 DON!! cards from your DON!! deck and set them as active.")
    assertEquals(showCard(ev), "Big Event [EV] Event, cost 2")
    val s = midGame(p1 = player(hand = List(ev)))
    assert(describe(seen(s), Action.ActivateEvent("EV")).startsWith("Activate the Event Big Event: [Main] You may trash"))
    assertEquals(describeEvent(seen(s), GameEvent.EventActivated(PlayerId.P1, ev)), "P1 activates the Event Big Event")
    assertEquals(describeEvent(seen(s), GameEvent.DonAdded(PlayerId.P1, 1, rested = true)), "P1 adds 1 DON!!, rested")

  test("[Counter] Event text, and the action shows the defender's Event"):
    val ev = Event("CE", "Guard Up", Set(Color.Red), cost = 1, abilities = List(Ability(Timing.Counter,
      Effect.PowerMod(Target.YourLeader, 2000, Duration.ThisBattle))))
    assertEquals(cardText(ev), List("[Counter] Your Leader gains +2000 power during this battle."))
    val s = run(midGame(p2 = player(hand = List(ev))), Action.Attack(CardRef.Leader, CardRef.Leader))
    assertEquals(describe(seen(s), Action.ActivateEvent("CE")),
                 "Activate the Event Guard Up: [Counter] Your Leader gains +2000 power during this battle.")

  test("Stage text, the play action, the board line and the log"):
    val st = Stage("ST", "Big Ship", Set(Color.Red), cost = 1,
      abilities = List(Ability(Timing.ActivateMain, Effect.Draw(1), Nil, List(Cost.RestThis))),
      permanents = List(Permanent(PermanentEffect.Power(Target.YourLeader, 1000), List(Condition.YourTurn))))
    assertEquals(cardText(st), List("[Activate: Main] Rest this Stage: Draw 1 card.", "[Your Turn] Your Leader gains +1000 power."))
    assertEquals(showCard(st), "Big Ship [ST] Stage, cost 1")
    val s0 = midGame(p1 = player(hand = List(st, st)))
    assertEquals(describe(seen(s0), Action.PlayStage("ST")), "Play the Stage Big Ship")
    val s = run(s0, Action.PlayStage("ST"))
    assertEquals(describe(seen(s), Action.PlayStage("ST")), "Play the Stage Big Ship, trashing Big Ship")
    assert(render(seen(s)).contains("Stage [c100] Big Ship"))
    assertEquals(describeEvent(seen(s), GameEvent.StagePlayed(PlayerId.P1, "c100", None)), "P1 plays Stage Big Ship [c100]")

  test("[Trigger] card text, the question and its answers"):
    val tr = Character("TR", "Lucky", Set(Color.Red), cost = 1, power = 1000, trigger = Some(Effect.Draw(1)))
    assertEquals(cardText(tr), List("[Trigger] Draw 1 card."))
    val atk = Character("ATK", "Attacker", Set(Color.Red), cost = 4, power = 6000)
    val s = run(midGame(p1 = player(board = List(inPlay("p1a", card = atk))), p2 = player().withLife(List(tr))),
                Action.Attack(CardRef.Char("p1a"), CardRef.Leader), Action.NoCounter)
    assert(render(seen(s)).contains("DECISION for P2: your life card Lucky has [Trigger] Draw 1 card."))
    assertEquals(describe(seen(s), Action.Yes), "Yes: reveal Lucky and activate its [Trigger]: Draw 1 card.")
    assertEquals(describe(seen(s), Action.No), "No: add Lucky to your hand")
    assertEquals(describeEvent(seen(s), GameEvent.TriggerRevealed(PlayerId.P2, tr)), "P2 reveals Lucky from their life and activates its [Trigger]")

  test("a life card without [Trigger]: the question and its one answer"):
    val atk = Character("ATK", "Attacker", Set(Color.Red), cost = 4, power = 6000, keywords = Set(Keyword.DoubleAttack))
    val s = run(midGame(p1 = player(board = List(inPlay("p1a", card = atk))), p2 = player().withLife(List(vanilla, vanilla))),
                Action.Attack(CardRef.Char("p1a"), CardRef.Leader), Action.NoCounter)
    assert(render(seen(s)).contains(s"DECISION for P2: your life card ${vanilla.name} goes to your hand (1 more damage after this)"))
    assert(render(seen(s)).contains("BATTLE (Damage Step)"))
    assertEquals(describe(seen(s), Action.No), s"Add ${vanilla.name} to your hand")

  test("[Trigger] card-effect text"):
    val c = Character("PM", "Play Me", Set(Color.Red), cost = 4, power = 5000, trigger = Some(Effect.PlayThis))
    val e = Event("EV", "Draw Event", Set(Color.Red), cost = 2,
      abilities = List(Ability(Timing.Main, Effect.Draw(2))), trigger = Some(Effect.ActivateThisMain))
    assertEquals(cardText(c), List("[Trigger] Play this card."))
    assertEquals(cardText(e), List("[Main] Draw 2 cards.", "[Trigger] Activate this card's [Main] effect."))

  test("the battle header names the step as the rules do"):
    val tr = Character("TR", "Lucky", Set(Color.Red), cost = 1, power = 1000, trigger = Some(Effect.Draw(1)))
    val atk = Character("ATK", "Attacker", Set(Color.Red), cost = 4, power = 6000)
    val s0 = run(midGame(p1 = player(board = List(inPlay("p1a", card = atk))), p2 = player().withLife(List(tr))),
                 Action.Attack(CardRef.Char("p1a"), CardRef.Leader))
    assert(render(seen(s0)).contains("BATTLE (Counter Step)"))
    assert(render(seen(run(s0, Action.NoCounter))).contains("BATTLE (Damage Step)")) // the [Trigger] question

  test("deck-construction text"):
    assertEquals(showDeckRule(DeckRule.CopyLimit(None)), "Under the rules of this game, you may have any number of this card in your deck.")
    assertEquals(showDeckRule(DeckRule.CopyLimit(Some(2))), "Under the rules of this game, you may have up to 2 copies of this card in your deck.")
    assertEquals(showDeckRule(DeckRule.CantInclude(List(Predicate.OfCategory(Category.Event), Predicate.Not(Predicate.CostAtMost(1))))),
                 "Under the rules of this game, your deck can't include Events that aren't cards with a cost of 1 or less.")

  test("[Rush: Character] keyword text"):
    assertEquals(showKeywords(Set(Keyword.RushCharacter, Keyword.Rush)), " [Rush] [Rush: Character]")

  // --- Views (C10): the screen is one player's view ---

  test("the screen shows only the viewer's hand; the opponent's is a count"):
    val s = midGame(p1 = player(hand = List(big)), p2 = player(hand = List(counter2k, counter2k)))
    val forP1 = render(viewFor(s, PlayerId.P1))
    assert(forP1.contains("P1 hand:\n " + showCard(big)))
    assert(!forP1.contains(counter2k.name))
    assert(forP1.contains("Hand 2 Trash"))
    val forP2 = render(viewFor(s, PlayerId.P2))
    assert(forP2.contains("P2 hand:\n " + showCard(counter2k)) && !forP2.contains(big.name))

  test("a secret question reads as who is doing what, without the cards"):
    val looker = Character("LK", "Looker", Set(Color.Red), cost = 1, power = 1000,
                           abilities = List(Ability(Timing.OnPlay, Effect.LookAtTop(3, Take(1), Placement.Bottom))))
    val s = run(midGame(p1 = player(hand = List(looker)).copy(deck = List(big, counter1k, counter2k, vanilla))), Action.PlayCharacter("LK"))
    val other = render(viewFor(s, PlayerId.P2))
    assert(other.contains("WAITING: P1 is looking at the top 3 cards of their deck"))
    assert(!other.contains(counter1k.name))
    assert(render(viewFor(s, PlayerId.P1)).contains("DECISION for P1: top of your deck: 1. Big"))

  test("the attacker sees the defender taking a life card, in the Damage Step"):
    val s = run(midGame(p1 = player(leaderDon = 1)), Action.Attack(CardRef.Leader, CardRef.Leader), Action.NoCounter)
    val attacker = render(viewFor(s, PlayerId.P1))
    assert(attacker.contains("BATTLE (Damage Step)"))
    assert(attacker.contains("WAITING: P2 is taking a life card"))

  test("the hot-seat pass screen scrolls the last screen away"):
    val screen = passScreen(PlayerId.P2)
    assert(screen.startsWith("\n" * 50))
    assert(screen.endsWith("--- Pass to P2, then press Enter (q to quit) ---"))

  test("the screen is the acting player's view: the defender's in their Counter Step"):
    val s = run(midGame(p2 = player(hand = List(counter2k))), Action.Attack(CardRef.Leader, CardRef.Leader))
    assertEquals(seen(s).viewer, PlayerId.P2)
    val g = optcg.api.Game.start(valid(mixedDeck), valid(mixedDeck), 42L)
    assertEquals(screenFor(g), g.view(g.acting))
    assertEquals(describe(seen(s), Action.Counter("K2", CardRef.Leader)), "Counter with Counter 2000 on Leader Test Leader")
    val after = run(s, Action.Counter("K2", CardRef.Leader))
    assertEquals(describeEvent(seen(after), GameEvent.CounterUsed(PlayerId.P2, counter2k, CardRef.Leader, 2000)),
                 "P2 counters with Counter 2000: +2000 power to Leader Test Leader")

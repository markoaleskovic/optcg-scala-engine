# OPTCG Engine

## Note: this "readme" is more just development notes, architecture and overview, this will not be the final readme.

A headless, deterministic rules engine for the One Piece Card Game, written in Scala 3.

The engine is a **pure state transition function**:

```scala
def step(state: GameState, action: Action): Either[GameError, GameState]
```

Nothing happens until a player submits an action. The engine has no game loop, no I/O and no hidden randomness. Any loop (the text driver, the tests, a bot or a UI) lives *outside* it, and clients reach it through the API (`optcg.api`). The same seed and the same actions always produce the same final state.

| | |
|---|---|
| Language / build | Scala 3.9.0, scala-cli (pinned in `project.scala`) |
| Dependencies | jsoniter-scala 2.42.2 for the API's JSON (its runtime part has no dependencies; the macros are only needed to compile); munit 1.0.0 for tests |
| Size | about 5050 lines of engine, API, driver and catalog code, about 7100 lines of tests (726 tests), plus about 1300 lines for the rule list behind the README's rule tables (`optcg.docs`) |
| Status | **Phases 0–7 done.** The vanilla game (Phases 0–3); keywords, abilities, choices, costs, every card category, the card catalog and deck lists (Phase 4, 4a–4g); per-player views that show each player only what the rules let them see (Phase 5); and every rule of the Comprehensive Rules v1.2.1 with the card-effect families real cards need (Phase 6): every row of the [rule list](#all-rules) is ✅ or ➖; and the API that bots and other clients play through: a Scala facade, JSON, and a JSON-lines protocol over stdin/stdout (Phase 7, see [The API](#the-api)). In progress: Phase 8, real cards: the engine mechanics are done, the first set is next (see [Phase 8 plan](#phase-8-plan-real-cards)). |

```mermaid
flowchart LR
  P0["Phase 0<br/>Model + setup ✅"] --> P1["Phase 1<br/>Vanilla skeleton ✅"] --> P2["Phase 2<br/>Combat + counters ✅"] --> P3["Phase 3<br/>Tests + driver ✅"] --> P4["Phase 4<br/>Effects, cards, decks ✅<br/>4a–4g"] --> P5["Phase 5<br/>Per-player views ✅"] --> P6["Phase 6<br/>Every rule ✅"] --> P7["Phase 7<br/>API ✅"] --> P8["Phase 8<br/>Real cards (in progress)"]
```

---

## Contents

1. [Running it](#running-it)
2. [Design principles](#design-principles)
3. [Rule references](#rule-references)
4. [Architecture](#architecture)
5. [Data model](#data-model)
6. [How the engine works](#how-the-engine-works)
7. [What has been done, phase by phase](#what-has-been-done-phase-by-phase)
8. [Testing](#testing)
9. [Known problems and rule deviations](#known-problems-and-rule-deviations)
10. [Deck validation](#deck-validation)
11. [Phase 4 plan: effects](#phase-4-plan-effects)
12. [Phase 5 plan: per-player views](#phase-5-plan-per-player-views)
13. [Phase 6 plan: every rule](#phase-6-plan-every-rule)
14. [Phase 7 plan: the API](#phase-7-plan-the-api)
15. [Phase 8 plan: real cards](#phase-8-plan-real-cards)
16. [Critical constraints and risks](#critical-constraints-and-risks)
17. [Beyond Phase 7](#beyond-phase-7)
18. [All rules](#all-rules)

---

## Running it

```sh
scala-cli run .                                        # a hot-seat game: the sample deck for both, seed 11
scala-cli run . -- 7 decks/mine.txt                    # seed 7, both players use decks/mine.txt
scala-cli run . -- 7 decks/mine.txt decks/theirs.txt   # P1's deck, then P2's
scala-cli test .          # run the test suite
scala-cli run . --main-class optcg.docs.regenTables   # rewrite the README's rule tables from Rules.scala
scala-cli run . --main-class optcg.api.stdio          # the API: JSON lines on stdin and stdout (see The API)
scala-cli run . --main-class optcg.api.stdio < game.jsonl   # replay a session from its input lines
```

For many games in a row (bots, training), start them with `cacheValues` on (`Game.start(deck1, deck2, seed, cacheValues = true)`, or `"cacheValues":true` in the protocol's `Start`): about seven times faster, with the same results (see [Speed](#speed)).

The driver prints the board and a numbered list of every legal action. Type a number to choose an action, or `q` (or Ctrl-D) to quit. The game opens with setup: the coin-flip winner picks going first or second, then each player keeps or mulligans their hand. During setup the prompt is the deciding player's. During a battle, the prompt and the hand shown switch to the defender. Cards show their text under them (e.g. `[On Play] Draw 1 card.`), and after each action the driver prints a short log of what happened, built from the engine's events (`· P1 plays Navigator [c7]`, `· P1 draws 1 card`). When an effect needs a decision, a `DECISION for P…` line explains it and the numbered options are the answers: yes/no, which card to choose (from either side, with its owner), or which of your simultaneous effects resolves first. The prompt switches to whoever must decide. At the end, the driver prints the seed and the full action history, which together reproduce the game exactly.

---

## Design principles

These are deliberate choices, and the tests are there to lock them in.

1. **Functional core, imperative shell.** All game logic is made of pure functions over immutable `case class`es. Only the driver (`optcg.driver.Main`) does I/O.
2. **One entry point.** Every change to the game goes through `stepWithEvents(state, action)`, which returns the new state and the events that happened. `step` is the same thing without the events. `legalActions(state)` lists exactly the actions `step` will accept.
3. **Explicit randomness.** The only randomness is the `seed: Long` passed to `Setup.newGame` and stored in `GameState.seed`. The engine uses its own PRNG (`Rng`: SplitMix64 + Fisher–Yates), never an ambient or library RNG, and mid-game draws go through `withRng`, which writes the advanced seed back.
4. **Errors are values.** Illegal actions return `Left(GameError.…)`. The engine never throws for bad input.
5. **No effect libraries** (Cats Effect, ZIO, …) and no sbt. It uses plain Scala 3 with scala-cli.

---

## Rule references

Numbers like `7-1-2-1` in code comments, tests and this README are rule numbers from the official **ONE PIECE CARD GAME Comprehensive Rules**, published by Bandai.

| | |
|---|---|
| Version | **1.2.1**, last updated 8/28/2026 |
| Source | [official PDF](https://en.onepiece-cardgame.com/pdf/rule_comprehensive.pdf), also mirrored at [onepiece.gg](https://onepiece.gg/rules/comprehensive-rules/) |
| Checked | every one of the 481 numbered rules of v1.2.1 is in exactly one row of the rule list, and the 260 rule numbers cited in `src/` all have one. `RulesTest` checks both against `RuleBook.scala` (the rulebook's numbers); each rule was read and checked against the code on 2026-11-10. |
| Full list | **[All rules](#all-rules)** at the end: every rule the engine follows or plans to, what it means for the engine, and whether it's implemented. Every rule table in this README is generated from the list in `src/main/scala/optcg/docs/Rules.scala` by `scala-cli run . --main-class optcg.docs.regenTables`: edit the list, not the tables. `RulesTest` fails if a rule number cited in `src/` has no row, or if the tables are out of date. |

**Reading a number.** Each dash goes one level deeper, from chapter down to a single rule:

| Part | Meaning |
|---|---|
| `7` | chapter 7, Card Attacks and Battles |
| `7-1` | how a battle works |
| `7-1-2` | the Block Step |
| `7-1-2-1` | "[Blocker] … only once during that battle" |

**Chapters the engine cites:**

| # | Chapter | Used for |
|---|---|---|
| 1 | Game Overview | defeat by deck-out (`1-2-1-1-2`), negative power (`1-3-6-1`) |
| 2 | Card Information | names (`2-1`), categories (`2-2`), multicolor cards (`2-3-5`), types (`2-4`), attributes (`2-5`), power (`2-6`) |
| 3 | Game Areas | open and secret areas, card order (`3-1`, `3-2`), hand and trash (`3-4`, `3-5`), the 5-character board limit (`3-7-6-1`) |
| 4 | Basic Game Terms | active and rested (`4-4-1`), "if" and "then" clauses (`4-10`) |
| 5 | Game Setup | deck construction (`5-1-2-x`), turn order, mulligan, life (`5-2-1-x`) |
| 6 | Game Progression | the phases of a turn, DON!!, no attacks on turns 1–2 (`6-5-6-1`), the End Phase (`6-6`) |
| 7 | Card Attacks and Battles | battle steps, blocking, counters, damage (`7-1-x`) |
| 8 | Activating and Resolving Effects | auto and permanent effects, costs, conditions, choices, effect order (`8-x`) |
| 9 | Rule Processing | immediate rule processing (`9-1-2`), defeat (`9-2-1`) |
| 10 | Keyword Effects | Rush, Double Attack, Banish, Blocker, Unblockable (`10-1-x`), timings and [Once Per Turn] (`10-2-x`) |
| 11 | Other | revealing and looking at secret cards (`11-2`, `11-3`) |

**Rulings the text doesn't spell out**, confirmed and locked in by tests:
- **Double Attack against 1 life** takes the last card but doesn't win. The 0-life check (7-1-4-1-1-1) happens once, and only the card move repeats (7-1-4-1-1-3).
- **Rush can't attack on the first turn.** 6-5-6-1 still applies.

**When Bandai publishes a new version:**
1. Update the version above.
2. List every cited number with `grep -ohE "\b[0-9]{1,2}(-[0-9]+)+\b" -r src | sort -u`.
3. Check each one against the new PDF. Numbers can shift between versions.
4. Update `src/main/scala/optcg/docs/Rules.scala` to match and run `scala-cli run . --main-class optcg.docs.regenTables`. `RulesTest` lists any cited number without a row.

---

## Architecture

```mermaid
flowchart TB
  user(["Player at the terminal"])
  client(["Bot or other client<br/>(any language)"])

  subgraph api["optcg.api: the door to the engine"]
    stdio["Stdio.scala<br/>@main stdio, serve<br/>(stdin / stdout)"]
    protocol["Protocol.scala, Json.scala<br/>Request, Reply, handle;<br/>codecs (pure)"]
    game["Game.scala<br/>Game.start, submit, view<br/>(pure facade)"]
  end

  subgraph shell["optcg.driver: imperative shell"]
    main["Main.scala<br/>@main play, gameLoop, screenFor,<br/>pass screen, readChoice<br/>(stdin / stdout)"]
    render["Render.scala, CardText.scala<br/>render, describe, describeEvent,<br/>card text, all on a PlayerView<br/>(pure string building)"]
    decks["DeckFiles.scala<br/>command line, deck files<br/>through the catalog"]
  end

  subgraph core["Functional core: pure and deterministic"]
    engine["optcg.engine<br/>stepWithEvents, step, legalActions,<br/>viewFor (PlayerView),<br/>enterPhase, Triggers, Outcome,<br/>Setup.newGame, pregame, Rng,<br/>DeckRules, Action, GameError"]
    model["optcg.model<br/>GameState, Player, Card,<br/>InPlay, CardRef, Battle,<br/>Modifier, Pregame, Ability,<br/>GameEvent, enums"]
  end

  cards["optcg.cards<br/>Catalog, sets, DeckList<br/>(card data, compile-checked)"]
  files[("decks/*.txt<br/>simulator deck lists")]

  tests["src/test: munit suites<br/>(optcg.engine, optcg.api, optcg.driver)"]

  user <-->|"numbers in, board out"| main
  client <-->|"JSON lines"| stdio
  stdio --> protocol
  protocol --> game
  protocol --> cards
  game -->|"stepWithEvents, viewFor,<br/>legalActionsFor"| engine
  main --> render
  main --> decks
  decks --> files
  decks --> cards
  cards --> model
  main -->|"submit, view"| game
  render --> engine
  engine --> model
  tests --> engine
```

Dependencies point one way only: `driver → api → engine → model`. The model knows nothing about rules, and the engine knows nothing about terminals or JSON. Outside `optcg`, only `optcg.api`, the model and the view types are visible: every engine function is `private[optcg]` (C9, checked by `BoundaryTest`).

### File map

| Package | File | Contents |
|---|---|---|
| `optcg.model` | `Card.scala` | `Card` (sealed: `Leader`, `Character`, `Event`, `Stage`; every card has `abilities`, `permanents`, `trigger`, `keywords`, `attributes`, `deckRules`, `identityText`, empty for kinds without them), `DeckRule`, `IdentityText`, `Keyword`, `DeckCard` (union type), `Deck`, `InstanceId` (an opaque type: the identity of a card in play, so a card number can't be passed for one), `InPlay[C]` (a card in play; `CardInPlay` and `StageInPlay` are names for it), `CardRef` (`Leader`, `Char`, `Stage`) |
| | `Enums.scala` | `Color`, `Phase`, `PlayerId`, `GameResult` |
| | `GameState.scala` | `GameState`, `LoopStep` (one decision, for the loop rule), `Duration` and `Expiry`, `Modifier` and `Change` (continuous effects on a card), `Restriction`, `PlayerRestriction` and `PlayerCant`, `Battle`, `BattleStep`, `Pregame` |
| | `Filter.scala` | `CardFilter` (side, kinds, predicates), `Side`, `Kind`, `Predicate`, `Chosen` (a card in play with its owner) |
| | `Pending.scala` | `Pending(decider, question, rest)`, the `Question` enum (`YesNo`, `ChooseTargets`, `OrderTriggers`, `Search`, `PlaceCards`, `ChooseCards`, `ChooseTrashToPlay`, `ReturnDon`, `LifeCard`, `ArrangeLife`, `ChooseOption`), `Selection[A]` (choose between min and max), `Continuation` (the rest of an effect as data) |
| | `CardIdentity.scala` | `CardType` (closed enum with printed labels, `fromLabel`) and `Attribute` (the six of 2-5-2) |
| | `Ability.scala` | abilities as data: `Timing`, `Effect`, `TargetedEffect` (union type) with `targetOf` and `durationOf`, `Target`, `Zone`, `Destination`, `Placement`, `Take`, `Condition`, `Cost`, `Ability`, `OnceKey`, `PermanentEffect`, `Permanent`, `Count`, `ChoiceOption` and `Choose` (choices), `Moment` and `Delayed` (delayed effects), `Replacement`, `Situation`, `KOCause`, `Instead`, `Happening`, `ReplacementKey` (replacement effects), `Negation` and `EffectChanges` (effects on effects), `TriggerSource`, `Trigger`, `TriggerGroup` |
| | `GameEvent.scala` | `GameEvent`: what happened in a step, returned to the caller, never stored |
| | `Player.scala` | `Player`: the Leader as an `InPlay[Leader]`, zones, board, Stage, DON!! counts, the [Trigger] card in no area; `InLife` (a Life card, face-up or down); `CardsInPlay` (the Leader, board and Stage, shared with `SideView` so a card is looked up the same way in both) |
| | `Ids.scala` | `Ids[A]`: a value's instance ids and renaming them. The one hand-written instance is for `InstanceId`; every other type is derived from its shape (`Mirror`), so states can be compared as the same game (11-1-1-2) |
| `optcg.engine` | `Engine.scala` | the entry point and dispatch: `stepWithEvents` (with the loop rule), `playStep`, `step`, `runUntilDecision`, `proceed`, `applyAction`, `concede`, `mainStep`, `battleStep`, `pendingStep` / `pendingActions`, `actionKind` / `wrongMoment`, `legalActions` / `allActions` / `gameActions` / `legalActionsFor`, `actingPlayer`, `checkDefeat`, `isOver` |
| | `View.scala` | per-player views (C10): `Cards` (`Shown` / `Hidden`), `SideView`, `PlayerView`, `PendingView`, `SecretQuestion`; `viewFor`, `sightFor` (the view without `legal`), `pendingFor`, `secretPart` |
| | `Battle.scala` | battles (7-1): `attackWith`, `attackers`, `targetsFor`, `endAttackStep`, `blockers` / `block`, `cantActivateBlocker`, `counterActions` / `playCounter`, `resolveBattle`, `damageLeader`, `koCharacter`, `endBattle` |
| | `Play.scala` | Main Phase plays: `payFromHand` (shared by Characters, Stages and Events), `playCharacter` / `placeCharacter` / `playActions`, giving DON!! (`attachDon`, `donActions`) |
| | `Power.scala` | `powerOf`, `permanentsOn`, `keywordsOf` / `hasKeyword`, `cant`; modifiers (`addModifier`, `changesOn`, `modifierTotal`, `expire`, `dropStaleModifiers`) and durations (`expiryOf`, `nextTurnOf`) |
| | `Values.scala` | changeable values in one place: `Facts`, `holds` / `cardHolds` / `handCardHolds`, `Lookup` (power, cost, their base and keywords), `permanentsApplied` (the 8-1-3-3-5 order), `counted`, `current` (kept for the last state when `GameState.cacheValues` is on), `handCostOf`, `counterOf`, `lifeValueOf`, `countOf` / `perCount` |
| | `State.scala` | reading and changing the state: `updatePlayer` / `updateActive` / `updateOpponent`, `opponent`, the one card-in-play lookup and update (`findInPlay`, `updateInPlay`, `allInPlay`, `cardAt`, `isRested`, `rest`), `ownCards`, `mintInstanceId`, `removeFirst` |
| | `Phases.scala` | `enterPhase` (turn structure), `finishTurn` (rest of the End Phase), `isFirstTurn` |
| | `Setup.scala` | `shuffle`, `flip`, `draw`, `Setup.newGame` |
| | `Outcome.scala` | `Outcome(state, events)` (Writer pattern: `map`, `flatMap`, `emit`) |
| | `Triggers.scala` | auto effects: `collectTriggers`, `triggersOn`, `abilitiesOf` / `abilitiesIn`, `enqueue`, `resolveTriggers`, `activate`, `withCost`, `canSayYes`; resolving: `ask`, `resolveList`, `resolve`, `withTargets`, `fixedTargets`, `applyTo`, `conditionMet` |
| | `PregameSteps.scala` | `pregameStep`, `pregameActions`, turn-order choice, mulligan, life placement, `startGame` |
| | `Filters.scala` | `matching` / `matchingWith`: the cards a filter matches, in a fixed order, seen from the effect's controller and source (`isSourceCard`); `sidesFor`, `kindOf`, `allHold`; card facts: `printedPower`, `costOf`, `categoryOf` |
| | `DeckEffects.scala` | searching the deck and trashing from the top: `startSearch`, `finishSearch`, `placeRemaining`, `placeNext`, `trashFromTop` |
| | `ZoneEffects.scala` | choosing cards in a hand or trash and moving them, or playing them: `startMove`, `isSecret`, `finishMove`, `playCards`, `playOne` |
| | `LifeTriggers.scala` | damage one life card at a time and [Trigger]: `takeLife`, `activateLifeTrigger`, `declineLifeTrigger`, `trashTriggerCard`, `playTriggerCard`, `activateTriggerEvent` ("activate this card's [Main] / [Counter]") |
| | `Replacements.scala` | replacement effects (8-1-3-4): `happen` (every K.O. and return goes through it), `replacementsFor`, `covers`, `possible`, `applied`, `sendFromField` |
| | `EffectsOnEffects.scala` | effects on effects (8-2, 8-3): `effectChanges` (read once), `abilityNow` / `abilityOn` (applied once), `AbilityNow`, `negates` / `allNegated`, `payWith` |
| | `Loops.scala` | infinite loops (11-1): `positionOf`, `loopChoices` / `loopAllowed` (`LoopChoices`: what's allowed, and whether it's forced), `glance`, `recordDecision`, `endlessLoop` |
| | `StageCards.scala` | Stage cards: `stageActions`, `playStage`, `placeStage` |
| | `EventCards.scala` | Event cards: `eventAbility`, `eventActions`, `payEvent`, `activateEvent` |
| | `Activate.scala` | [Activate: Main]: `activatable`, `usableNow`, `activateAbility`, `activateActions` |
| | `Costs.scala` | activation costs and DON!! bookkeeping: `canPay` (`canPayByCounts`, which both players can check, and `enoughInHand`, which only the owner can), `payCost`, `restedInCost`, `donSources`, `returnDon`, `returnOneDon`, `donDeck`, `addDonFromDeck` |
| | `Identity.scala` | how card text refers to cards: `hasName`, `nameContains`, `hasType`, `typeContains`, `attributesOf`, `hasAttribute`, `matchesAnyType` |
| | `DeckRules.scala` | `DeckError`, `deckErrors`, `ValidDeck` (deck construction, 5-1-2) |
| | `Rng.scala` | `Rng` (SplitMix64: `nextLong`, `nextBoolean`, `nextInt`, Fisher–Yates `shuffle`), `withRng` |
| | `Action.scala` | `Action` enum: `EndTurn`, `PlayCharacter(cardId, replacing)`, `PlayStage(cardId)`, `Attack`, `AttachDon`, `Activate(ref, index)`, `ActivateEvent(cardId)`, `Counter(cardId, target)`, `Block(instanceId)`, `NoBlock`, `NoCounter`, `Yes`, `No`, `Select(owner, ref)`, `DoneSelecting`, `ResolveFirst(index)`, `Pick(index)`, `PlaceNext(index)`, `ReturnDon(from)`, `GoFirst`, `GoSecond`, `Mulligan`, `KeepHand` |
| | `GameError.scala` | `GameError` enum; `NotLegal` is `step` refusing what `legalActions` doesn't list |
| `optcg.api` | `Game.scala` | the facade every client goes through: `Game` (only from `Game.start`; `submit(player, action, seq)`, `view`, `acting`, `result`), `Accepted`, `Rejected` (`Stale`, `NotLegal`, `Broken`) |
| | `Json.scala` | the JSON codecs (jsoniter-scala): `PlainEnum` (an enum with only plain cases as a string), `CardRefCodec`, the `Action` and `Request` readers, `Definitions` (cards in full), `GameJson` (views, events, errors and replies, with cards as their number) |
| | `Protocol.scala` | the stdio protocol: `Request`, `Reply`, `Session`, `Protocol.handle` (pure: a session and a line in, the next session and a reply line out) |
| | `Stdio.scala` | `@main stdio` and `serve`: the read, handle, print loop |
| `optcg.driver` | `Main.scala`, `DeckFiles.scala`, `Render.scala`, `CardText.scala` | text driver with an event log and card text built from ability data, everything rendered from a `PlayerView` (`screenFor`: the acting player's), playing through `Game` like any client, with a pass screen between players in hot seat; `DeckFiles`: the command line (`[seed] [deck] [deck]`) and reading deck files through the catalog |
| `optcg.cards` | `Catalog.scala`, `ExampleSet.scala`, `Sets.scala`, `DeckList.scala` | the card catalog (4g): `CardSet`, `Catalog` (built only through `Catalog.from`, which reports malformed and duplicate card numbers; `find` by card number), the example set (the sample deck's original cards), and `Sets.all`, the sets the catalog is built from; `DeckList`: `parse` (simulator text through the catalog), `load` (then `ValidDeck`), `write`; a readable message for every deck, deck-list and catalog problem (`describeDeckProblem`, `describeCatalogProblem`) |
| `decks/` | `sample-red.txt` | deck lists in the simulator's format |
| `src/test/golden/` | `actions.json`, `views.json`, `events.json` | the exact JSON clients rely on (`JsonTest`); rewritten with `UPDATE_GOLDEN=1` |
| `optcg.docs` | `Rules.scala`, `RuleBook.scala`, `RegenTables.scala` | the rule list behind every rule table in this README (`Rule` rows with a `Status` and `Phase` enum: what each rule says, what it means for the engine, whether and how it's implemented) `ruleBook` (every rule number of the Comprehensive Rules, so `RulesTest` can check each is covered exactly once) and `regenTables`, which rewrites those tables from it. Not part of the engine; `project.scala` pins the driver as the main class so `scala-cli run .` still plays |

---

## Data model

```mermaid
classDiagram
  class GameState {
    players: Map~PlayerId, Player~
    turn: PlayerId
    phase: Phase
    turnCount: Int
    nextInstanceId: Int
    result: Option~GameResult~
    seed: Long
    battle: Option~Battle~
    pregame: Option~Pregame~
    modifiers: List~Modifier~
    queue: List~TriggerGroup~
    pending: Option~Pending~
    usedOnce: Set~OnceKey~
    restrictions: List~PlayerRestriction~
    delayed: List~Delayed~
    loops: List~LoopStep~
    cacheValues: Boolean
  }
  class LoopStep {
    from: GameState
    to: GameState
    forced: Boolean
  }
  class Player {
    leader: InPlay~Leader~
    hand: List~Card~
    deck: List~Card~
    life: List~InLife~
    board: List~CardInPlay~
    trash: List~Card~
    don: Int
    activeDon: Int
    stage: Option~StageInPlay~
    resolving: Option~Card~
  }
  class Battle {
    attacker: CardRef
    target: CardRef
    step: BattleStep
  }
  class BattleStep {
    <<enum>>
    Attack
    Block
    EndOfBlock
    Counter
    EndOfBattle
    Ended
  }
  class Modifier {
    owner: PlayerId
    target: CardRef
    change: Change
    until: Expiry
  }
  class Change {
    <<enum>>
    Power(amount)
    Cost(amount)
    SetBasePower(value)
    SetBaseCost(value)
    Gains(keyword)
    Cant(restriction)
    Negate(which)
  }
  class Expiry {
    <<enum>>
    EndOfBattle
    EndOfTurn(turn)
    StartOfTurn(turn)
  }
  class Pregame {
    <<enum>>
    ChooseOrder(chooser)
    StartOfGame(chooser, decks)
    Mulligan(decider)
  }
  class InPlay~C~ {
    instanceId: InstanceId
    card: C
    rested: Boolean
    playedThisTurn: Boolean
    attachedDon: Int
  }
  class Card {
    <<sealed trait>>
    id: String
    name: String
    colors: Set~Color~
    types: List~CardType~
  }
  class Leader {
    life: Int
    power: Int
    maxDon: Int
    keywords: Set~Keyword~
    abilities: List~Ability~
    permanents: List~Permanent~
    attributes: Set~Attribute~
  }
  class Character {
    cost: Int
    power: Int
    counter: Int
    keywords: Set~Keyword~
    abilities: List~Ability~
    permanents: List~Permanent~
    attributes: Set~Attribute~
  }
  class Ability {
    timing: Timing
    effect: Effect
    conditions: List~Condition~
    cost: List~Cost~
    oncePerTurn: Boolean
  }
  class Permanent {
    effect: PermanentEffect
    conditions: List~Condition~
  }
  class Pending {
    decider: PlayerId
    question: Question
    rest: Continuation
  }
  class Question {
    <<enum>>
    YesNo(effect, once)
    ChooseTargets(sel, effect)
    OrderTriggers(options)
    Search(looked, sel, restTo)
    PlaceCards(remaining, placed, to)
    ChooseCards(owner, from, cards, sel, to)
    ChooseTrashToPlay(card, from, rested, candidates, toPlay)
    ReturnDon(remaining, options)
    LifeCard(card, remaining)
    ArrangeLife(owner, remaining, top, bottom)
    ChooseOption(options)
  }
  class Selection~A~ {
    candidates: List~A~
    min: Int
    max: Int
    chosen: List~A~
  }
  class Continuation {
    controller: PlayerId
    source: CardRef
    remaining: List~Effect~
  }
  class Trigger {
    controller: PlayerId
    source: TriggerSource
    ability: Ability
    index: Int
  }
  class Keyword {
    <<enum>>
    Rush
    DoubleAttack
    Banish
    Blocker
    Unblockable
    RushCharacter
  }
  class Event {
    cost: Int
    abilities: List~Ability~
  }
  class Stage {
    cost: Int
    abilities: List~Ability~
    permanents: List~Permanent~
  }
  class CardRef {
    <<enum>>
    Leader
    Char(instanceId)
    Stage(instanceId)
  }

  GameState *-- "2" Player
  GameState o-- "0..1" Battle
  GameState o-- "0..1" Pregame
  GameState *-- "0..*" Modifier
  GameState *-- "0..*" Trigger
  GameState o-- "0..1" Pending
  GameState *-- "0..*" LoopStep
  Pending --> Continuation
  Pending --> Question
  Question --> Selection
  Trigger --> Ability
  Character --> Ability
  Character --> Permanent
  Modifier --> Duration
  Battle --> BattleStep
  Player *-- "1 Leader, 0..5 Characters, 0..1 Stage" InPlay
  Leader --> Keyword
  Character --> Keyword
  InPlay --> Card
  Battle --> CardRef
  Card <|-- Leader
  Card <|-- Character
  Card <|-- Event
  Card <|-- Stage
```

A player's view (in `optcg.engine`, since `legal` holds `Action`s), built from the state by `viewFor`:

```mermaid
classDiagram
  class CardsInPlay {
    <<trait>>
    leader: InPlay~Leader~
    board: List~CardInPlay~
    stage: Option~StageInPlay~
  }
  class PlayerView {
    viewer: PlayerId
    players: Map~PlayerId, SideView~
    turn, phase, turnCount, result
    pregame, battle, modifiers, queue, usedOnce
    restrictions, delayed
    acting: PlayerId
    pending: Option~PendingView~
    legal: List~Action~
  }
  class SideView {
    hand, deck: Cards
    life: List~Option~Card~~
    trash, don, activeDon, resolving
    power, keywords, cost: Map~CardRef, …~
    handCosts, handCounters
  }
  class Cards {
    <<enum>>
    Shown(cards)
    Hidden(count)
  }
  class PendingView {
    <<enum>>
    Open(decider, controller, source, question)
    Secret(decider, what)
  }
  class SecretQuestion {
    <<enum>>
    Search(looked)
    PlaceCards(remaining, to)
    ChooseCards(from, among, to)
    LifeCard(remaining)
    ChooseTrashToPlay(card, candidates, stillToPlay)
    ArrangeLife(owner, remaining)
  }
  CardsInPlay <|-- Player
  CardsInPlay <|-- SideView
  PlayerView *-- "2" SideView
  SideView --> Cards
  PlayerView o-- "0..1" PendingView
  PendingView --> Question
  PendingView --> SecretQuestion
```

Notes on the model:

- **DON!! is stored as counts, not cards.** `don` is how many DON!! the player has in play, and `activeDon` is how many are still unspent this turn. DON!! attached to cards is held in each card's `InPlay.attachedDon` (the Leader's included). The DON!! deck is implicit: `leader.card.maxDon - don`. Attached DON!! goes back automatically because Refresh sets `activeDon = don` and clears the attachments.
- **Only cards on the board have identity.** A card played from hand gets a unique `instanceId` (`c0`, `c1`, …; an `InstanceId`, its own type, so it can't be mixed up with a card number, which is a `String`) minted from `nextInstanceId`. Cards in hand, deck, life and trash are plain card definitions, and actions refer to them by card id (`PlayCharacter("SCOUT")`).
- **`CardRef`** refers to a card in play from a player's point of view: their `Leader`, or a `Char(instanceId)`. Which player is meant comes from context (the turn player or their opponent).
- **`turnCount`** counts both players' turns. Turn 1 is the first player's first turn, turn 2 is the second player's first turn, and attacks are allowed from turn 3. Either P1 or P2 can be the first player.
- **Life order:** `life.head` is the top life card, the one damage takes first. Life is dealt so that the top card of the deck ends up at the bottom (5-2-1-7).
- **Views:** `GameState` holds everything, hands and deck order included. What leaves the engine for a player is a `PlayerView` (see [Per-player views](#per-player-views)).
- **`loops`** holds this turn's decisions as positions: states with instance ids renamed by where they first appear (`positionOf`), so a loop shows as the same position coming back (11-1). Views never show it.
- **`cacheValues`** is about speed, not rules: when it's on, the engine keeps the card values it worked out for the last state (see [Speed](#speed)). Off by default; views never show it.
- **`pregame`** is `Some` until both mulligan decisions are made. `turnCount` is 0 and `turn` is a placeholder until the order is chosen.

---

## How the engine works

### `step`: action dispatch

```mermaid
flowchart TD
  A["step(state, action)"] --> B{"game over?"}
  B -->|yes| E1["Left(GameOver)"]
  B -->|no| CO{"Concede(player)?"}
  CO -->|yes| CN["concede: that player loses at once (1-2-3)"]
  CO -->|no| PG{"pregame?"}
  PG -->|"Some(pg)"| PS["pregameStep<br/>GoFirst / GoSecond / KeepHand / Mulligan<br/>anything else: Left(SetupPending)"]
  PG -->|None| PD{"decision pending?"}
  PD -->|"Some(p)"| PDS["pendingStep<br/>Yes / No: run or skip the effect,<br/>then the rest of it (Continuation)<br/>anything else: Left(DecisionPending)"]
  PD -->|None| C{"phase == Main?"}
  C -->|no| E2["Left(WrongPhase)"]
  C -->|yes| D{"battle open?"}

  D -->|None| MS["mainStep"]
  MS -->|EndTurn| P["enterPhase(End, state)"]
  MS -->|PlayCharacter| PC["playCharacter<br/>validate, pay cost, then placeCharacter<br/>(trashes the replaced char on a full board)"]
  MS -->|Attack| AW["attackWith<br/>rest attacker, open Battle in the Attack step,<br/>emit AttackDeclared; after its triggers,<br/>endAttackStep picks Block or Counter"]
  MS -->|AttachDon| AD["attachDon<br/>activeDon - 1, attach to Leader or Char"]
  MS -->|"Block / NoBlock / Counter / NoCounter"| E3["Left(NoBattle)"]
  MS -->|"pregame actions"| E5["Left(NotInSetup)"]

  D -->|"Some(battle)"| BS["battleStep<br/>(by battle.step)"]
  BS -->|"Block step: Block(id)"| BL["block<br/>rest the Blocker, it becomes the target,<br/>step = Counter"]
  BS -->|"Block step: NoBlock"| NB["step = Counter"]
  BS -->|"Counter step: Counter"| PCo["playCounter<br/>trash card, add a ThisBattle Modifier on target"]
  BS -->|"Counter step: NoCounter"| RB["resolveBattle"]
  BS -->|"battle action in the wrong step"| E6["Left(WrongBattleStep)"]
  BS -->|"anything else"| E4["Left(BattlePending)"]

  RB -->|"atk < dfn"| N["no effect"]
  RB -->|"attacker or target left the field"| N2["no damage (7-1-3-1-3)"]
  RB -->|"atk >= dfn, target Leader"| DL["damageLeader<br/>attacker wins if life is empty, else<br/>1 life card per damage (2 with Double Attack)<br/>to hand, or to trash with Banish"]
  RB -->|"atk >= dfn, target Char"| HP["happen(KO): replacement effects first (8-1-3-4)"]
  HP --> KO["koCharacter(owner, id)<br/>character to trash,<br/>emits CharacterKOd (snapshot)"]

  PS & PDS & MS & BS --> RU["runUntilDecision: rule processing,<br/>auto effects, rules steps that need no input"]
  RU --> LR{"restarts a loop from<br/>the same position? (11-1-1-2)"}
  LR -->|yes| E7["Left(RestartsLoop)"]
  LR -->|no| RD["recordDecision: kept for the loop rule;<br/>a loop no one can stop is a draw (11-1-1-1)"]
```

Each handler validates with a `for` comprehension over `Either`. The first failing `Either.cond(...)` short-circuits and becomes the returned `GameError`.

Every successful action is followed by **rule processing** (`playStep`): `checkDefeat` ends the game as soon as a deck reaches 0 cards (1-2-1-1-2), whoever's turn it is, then `runUntilDecision` resolves the auto effects and takes the rules steps that need no input, until a player has to act. If both decks are empty at once, the result is `GameResult.Draw`. Last comes the loop rule (`Loops.scala`): a choice that would restart a loop from the same position is rejected, and the decision is kept, so a loop no player can stop ends in a draw (11-1).

### Turn structure

```mermaid
stateDiagram-v2
  [*] --> Setup: Setup.newGame (turnCount 0)
  Setup --> Refresh: order chosen, both mulligan decisions made, life placed
  Refresh --> Draw: turnCount + 1, un-rest everything, return DON
  Draw --> Don: draw 1 card (turn 1 skips the draw)
  Draw --> GameOver: deck reaches 0 (checked after every action)
  Don --> Main: add 1 DON on turn 1, 2 after, capped at maxDon
  Main --> Main: PlayCharacter, AttachDon, Attack and battle
  Main --> GameOver: leader hit with no life left
  Main --> End: EndTurn (emits EndPhase)
  End --> End: [End of Your Turn], then [End of Your Opponent's Turn] resolve (6-6-1-1)
  End --> GameOver: deck-out from an End Phase effect
  End --> Refresh: finishTurn: "this turn" effects end (6-6-1-3), turn passes to the opponent
  GameOver --> [*]
```

`enterPhase` is a recursive function. Refresh → Draw → Don → Main runs **in a single call**, and only Main stops and waits for input. `EndTurn` enters the End phase. Its auto effects resolve in `runUntilDecision`, then `proceed` calls `finishTurn`, so one `step` still ends in the opponent's Main phase.

### Battle: block and counter steps

```mermaid
sequenceDiagram
  actor A as Attacker (turn player)
  participant E as Engine
  actor D as Defender

  A->>E: Attack(attacker, target)
  E->>E: check turn > 2, attacker active and not new, target is Leader or a rested Char
  E->>E: rest attacker, open the battle (Attack step), AttackDeclared
  E->>E: resolve [When Attacking], then [On Your Opponent's Attack] (7-1-1-3, 10-2-16-1)
  E->>E: endAttackStep: battle ends if a card left the field (7-1-1-4), else Block or Counter
  opt the defender has an active Blocker (not CantBlock, not the attacked card) and the attacker isn't Unblockable
    E-->>D: legalActions = Block(id) per usable Blocker, plus NoBlock
    D->>E: Block(id) or NoBlock
    E->>E: Block rests the Blocker and makes it the new target (once per battle, 7-1-2-1), then [On Block] resolves
  end
  loop zero or more counters
    E-->>D: legalActions = Counter(id, target) per distinct counter card × own Leader/Char (attacked card first), plus NoCounter
    D->>E: Counter(cardId, target)
    E->>E: trash the card, add Modifier(defender, target, card.counter, ThisBattle)
  end
  D->>E: NoCounter
  E->>E: compare powerOf(attacker) with powerOf(target) (modifiers included), then the battle ends and ThisBattle modifiers expire
  alt attacker wins and target is the Leader
    E->>E: attacker wins the game if life is empty, else 1 life card per damage (2 with Double Attack) to hand (to trash with Banish)
  else attacker wins and target is a Character
    E->>E: KO the character into the trash, then its [On K.O.] resolves from the trash
  else defender wins
    E->>E: nothing happens
  else attacker or target left the field (7-1-3-1-3)
    E->>E: no Damage Step, the battle just ends
  end
  E-->>A: back in Main, the attacker acts again
```

Power is calculated by `powerOf`: base power + 1000 per attached DON!!, with the DON!! bonus applying **only during the owner's turn**, plus every `Modifier` on that card (`modifierTotal`), plus permanent effects (`permanentPower`, 8-1-3-3). Those are calculated each time from **both players'** cards in play whose conditions hold right now ("your opponent's Characters −1000" is a permanent effect too), and never stored. A permanent effect's own filter reads power *before* permanent effects (`powerBeforePermanents`), so power can never depend on itself. That's a simplification of the processing order in 8-1-3-3-5. Power can go negative (1-3-6-1). A counter is a `ThisBattle` modifier (7-1-3-1-1). `resolveBattle` computes power *before* ending the battle, because ending it removes `ThisBattle` modifiers (7-1-5). The **Block Step** pauses only when the defender has a usable Blocker. The board is public, so skipping it reveals nothing. The **Counter Step** always pauses, because skipping it would tell the attacker the defender holds no counters. Ties go to the attacker. `powerOf` returns `Option[Int]`: `None` means the card isn't in play, never a made-up 0. If the attacker or target has left the field by the time the battle resolves, there is no Damage Step (7-1-3-1-3). Only effects can cause that, so in vanilla play it shows up only in hand-built tests. `actingPlayer(state)` is the defender while a battle is open, and the turn player otherwise.

### Events and triggered abilities

```mermaid
flowchart LR
  act["applyAction"] -->|"Outcome(state, events)"| cd["checkDefeat"]
  cd --> rt
  subgraph loop["runUntilDecision"]
    rt["resolveTriggers<br/>(only this round's new events)"] --> pr{"proceed:<br/>does the game move on<br/>by itself?"}
    pr -->|"yes, e.g. end of the Attack step"| nx["next rules step,<br/>its new events"] --> rt
  end
  pr -->|"no, a player must act,<br/>or the game is over"| out["stepWithEvents returns<br/>Outcome(state, all events)"]
```

Inside `resolveTriggers`:
1. `collectTriggers` finds the abilities that match the events. `enqueue` adds them to the back of `state.queue` as **one group per player**, the turn player's first.
2. The queue is taken one trigger at a time, from the front group. If that group holds two or more different triggers, its controller first chooses which resolves next (`Question.OrderTriggers`, answered with `ResolveFirst`); the rest of the group stays at the front. A trigger activates only if its source is still in play and all its conditions hold. It then resolves, with defeat checked after each part.
3. New events from resolving add new triggers at the back of the queue.

- **Rule functions return an `Outcome(state, events)`** when they emit events: `placeCharacter` (`CharacterPlayed`), `attackWith` (`AttackDeclared`), `block` (`Blocked`), `koCharacter` (`CharacterKOd`), `damageLeader` (`LeaderDamaged`), `drawCards` (`CardsDrawn`, also for the Draw phase), the phases (`TurnStarted`, `DonAdded`, `EndPhase`), `playCounter` (`CounterUsed`), and `activateEvent` (`EventActivated`). Handlers that emit nothing yet are lifted with `.noEvents`. `Outcome` is the Writer pattern: `map` changes the state and keeps the events, `flatMap` chains a step and joins the event lists in order. That's enough for `for`-comprehensions.
- **Events are returned, never stored.** `stepWithEvents` gives them to the caller (GUI, network, AI), and `step` drops them. They're **complete** for card counts: a property test checks that after setup every change to deck size, life and DON!! matches the events. Setup itself (hands, mulligans, life) isn't reported yet. They carry no hidden information: `CardsDrawn` says how many cards, not which.
- **Run until a decision.** Some rules must happen *after* auto effects resolve. So the engine has points it moves past by itself, and `proceed` handles them:
  - `BattleStep.Attack`: after [When Attacking] (7-1-1-3), `endAttackStep` picks the Block or Counter step
  - `BattleStep.EndOfBattle`: after the Damage Step's [On K.O.] (7-1-4-1-2), `endBattle`
  - `Phase.End`: after the End Phase's auto effects (6-6-1-1), `finishTurn`

  `runUntilDecision` resolves triggers, then calls `proceed`, and repeats until a player has to act, either because the game is waiting in Main / Block / Counter, or because an effect asked a question (see below). Each round scans only its own new events, so no trigger fires twice. None of these points is ever seen between steps. If the game ends, the loop stops and closes any open battle.
- **The trigger queue is part of `GameState`**, so resolution can pause for a decision and go on in the next step.
- **Order (8-6):** each batch of triggers becomes one group per player, the turn player's first. That puts the attacker's [When Attacking] before the defender's [On Your Opponent's Attack], as 10-2-16-1 requires. **Within a group, its controller chooses the order** (6-6-1-1-3, 6-6-1-1-4, 8-6-1-1): the turn player for their [End of Your Turn] effects, the other player for theirs, and the owner for several [On K.O.] effects from one K.O. effect, even on the opponent's turn. Identical copies resolve without a question. The queue is first in, first out: triggers caused while resolving go to the back, behind the rest of the current group and behind the other player's waiting group. That matches 8-6-1 and 8-6-1-1.
- **Activation (8-4-1):** a trigger whose source card has left the field doesn't activate (8-1-3-1-3). All its conditions must hold (8-3-2-1): [DON!! xX] counts DON!! given to the source card, and [Your Turn] / [Opponent's Turn] are checked against the controller. `LeaderMatches(where)` checks the controller's own Leader ("if your Leader is [X]" / "has the {X} type"), and `CountAtLeast(filter, n)` counts matching cards on either side ("if you have 2 or more {Navy} type Characters"). Inside a permanent effect, conditions read power before permanent effects, as filters do.
- **[On K.O.] (10-2-17-1):** `koCharacter(state, owner, id)` emits `CharacterKOd` with a snapshot of the card as it was on the field. Conditions are checked at K.O. time against that snapshot, including its DON!!. The trigger's source is `TriggerSource.KOd(snapshot)`, so it resolves from the trash without the "still in play" check. A rule trash (3-7-6-1-1) doesn't go through `koCharacter`, so it never fires [On K.O.] (10-2-1-3).
- **Decisions (4d):** an effect that needs a player's answer stores a `Pending` in the state, together with a `Continuation`, which holds the rest of the effect (who controls it, its source, the effects still to run). The queue drain and `runUntilDecision` stop there. So a battle can wait in its Attack step or at its end, and the End Phase can wait (C1). The next step goes to `pendingStep`, which applies the answer, runs the continuation and calls `runUntilDecision` again. The chooser can be the non-turn player. While a decision is pending, only answers are legal.
- **Chosen targets (8-4-4):** `Target.Choose(filter, count, upTo)` asks the controller to pick, **one card at a time**, with `Select(owner, ref)`, in the order picked. Reaching the maximum applies the effect at once, and `DoneSelecting` finishes early once the minimum is chosen. 8-4-4-1 sets the limits: `max = min(count, candidates)`, and `min` is 0 with "up to", otherwise `max`. A `CardFilter` picks the candidates: a side relative to the controller (`Yours` / `Opponents` / `Either`, so friendly targets work), Leader and/or Character, and predicates for cost, current power, rested/active, type, name, color and attribute. **Forced choices are made automatically** (`canAutoPick`): nothing can react to a card being chosen (8-1-3-1-1), restrictions are already in the candidate list, and reactions to the result still happen. No candidates means no question.
- **Deck effects (4e):** `LookAtTop(n, take, rest)` looks at the top `n` cards. They **stay in the deck** while the player decides (11-3-2), so every card is always in exactly one zone. The player may take up to `take.count` cards matching `take.where`, or none, even if one matches (8-4-4-2). Taken cards are revealed into the hand (11-2-1, `RevealedToHand`). The rest go to the bottom or top in **the order the owner chooses**, one card at a time with `PlaceNext` (3-1-7, 3-2-3): the last one placed ends at the very bottom (or on top). The other player only learns how many (3-1-8). They can also go to the trash. There's no question when the order can't matter (one card, or identical cards). `TrashFromTop(n)` mills. Filters on cards outside play (`cardHolds`) use printed values, plus `OfCategory` ("a Character card") and `Not` ("other than [X]").
- **Hand and trash effects (4e):** `Move(from, to, count, upTo, where, whose)` chooses cards in a hand or trash and moves them to the hand, the trash or the bottom of the deck: "Trash 1 card from your hand", "Your opponent trashes 1 card from their hand", "Add up to 1 {Navy} type card from your trash to your hand", "Place 1 card from your hand at the bottom of your deck". The hand is secret, so its **owner** chooses; the trash is open, so the effect's player chooses. As many as possible up to N (8-4-4-1), but choosing from a hand *by a property* allows none, since the opponent can't check it (8-4-4-2). Cards go to the bottom in the order chosen, the last one deepest (3-1-7). There's no question when there's no real choice (one card, or identical copies). `CardsMoved` shows the cards.
- **Playing by effect (4e):** a `Move` to `Destination.Field(rested)` plays the chosen Character cards ("Play up to 1 Character card with a cost of 3 or less from your hand / trash"). Only Character cards are offered, and no cost is paid. Each goes through `placeCharacter`, so it counts as played this turn and its [On Play] fires (10-2-6-1), after the rest of the effect (8-6-3). On a full board the player first trashes one of their Characters (`Question.ChooseTrashToPlay`, answered with `Select`, 3-7-6-1). That trash is rule processing, not a K.O. (3-7-6-1-1). The card being played **stays in its zone during that question**, so the 50-card count holds at every step.
- **Activation costs (4e, 8-3-1):** `Ability.cost` lists `RestThis`, `RestDon(n)` (①, 8-3-1-5: rest n active DON!!), `DonMinus(n)` (DON!! −X, 8-3-1-6) and `TrashFromHand(n, where)`. If any part can't be paid, the ability doesn't activate and nobody is asked (8-3-1-3; `canPay` counts shared resources together). Otherwise an auto ability asks "you may [cost]:" (8-3-1-4) and on Yes runs `May(All(costs.map(Pay) :+ effect))`: the costs in order (8-3-1-1), then the effect. Once a player chooses to pay, they pay in full (exactly n cards for a hand cost). DON!! −X asks one DON!! at a time where it comes from: active or rested in the cost area, or given to a card (`Question.ReturnDon`). There's no question when only one place has DON!! or all must go.
- **[Once Per Turn] (4e, 10-2-13):** `OnceKey(owner, card instance, ability position)` goes into `GameState.usedOnce`, which is cleared at the end of every turn. Two copies of a card each get their own use (10-2-13-2), and a card that leaves and comes back is new (10-2-13-4). An ability counts as used when it's actually activated: immediately if it asks nothing, or on **Yes** if it asks ("you may", or a cost). "No" means it wasn't activated (8-1-2); Yes counts even if paying then fails (10-2-13-5). A used ability isn't queued at all, so nobody is asked to order effects that can't happen. It's also checked again at activation, for a copy queued earlier. Comparing triggers for an order question ignores the ability's position, so identical abilities on one card never ask.
- **[Activate: Main] (4e, 6-5-4-1, 10-2-2-1):** `Timing.ActivateMain` abilities aren't triggered: the turn player uses them with `Action.Activate(ref, index)` in the Main phase, never during a battle or while a decision is pending. `usableNow` checks the conditions, the [Once Per Turn] use and the cost (8-3-1-3); `legalActions` and `step` share it, so they can't disagree. There's no "you may" question, because choosing to activate is choosing to pay: the ability is marked as used, the cost is paid in order and the effect resolves (8-3-1-1). Card text has no "You may" either ("[Activate: Main] [Once Per Turn] ①: Draw 1 card."). A Character played this turn can use it at once; only attacking waits.
- **[Main] Events (4f, 2-7-3, 8-4-2, 10-2-3-1):** `ActivateEvent(cardId)` in the Main Phase, outside a battle. The Event's DON!! cost is rested, the card goes to the trash, `EventActivated` is emitted (card activation, 8-5), then its [Main] ability goes through `withCost` like an auto ability: an own "You may [cost]:" asks, and an unpayable one means the card is used but the effect doesn't happen (8-3-1-3). The effect's source is a fresh instance id that no board holds, like a K.O.'d card's.
- **[Counter] Events (4f, 7-1-3-1-2, 10-2-4-1):** the same `ActivateEvent(cardId)`, used by the defender in the Counter Step and paid with their active DON!! (those they didn't use in their own turn). During a battle the action always means the defender's [Counter]; the Block Step rejects it. Its effect resolves with the battle still open, so "during this battle" ends with the battle, and removing the attacker means no damage (7-1-3-1-3). One `activateEvent(state, player, cardId, timing)` serves both kinds, and an Event with both timings uses the one for the moment.
- **Life [Trigger] (4f, 10-1-5, 4-6-3, 8-6-2):** `damageLeader` decides the 0-life win once, then `takeLife` moves life cards one at a time. Every life card pauses the damage with `Question.LifeCard` for the damaged player, with a `trigger` or not (Characters, Events and Stages can have one), so the pause doesn't give the card away (C10); `Yes` is only legal for a card with one. The card stays on top of life until the answer. No: it goes to the hand unrevealed (10-1-5-2). Yes: `TriggerRevealed`, the card moves to `Player.resolving` (no area, 10-1-5-3), its [Trigger] resolves for its owner and may ask questions of its own, `TrashTriggerCard` trashes it, then `ContinueDamage(n)` carries on with the rest (8-6-2-1). Those two are internal effects in the [Trigger]'s continuation, like `Pay` for costs. [Banish] trashes without asking (10-1-3-1). Auto effects that become due meanwhile wait in the queue until all damage is done (8-6-2). `LeaderDamaged` is one event per life card. Two [Trigger] effects use the card itself while it's in no area (`Zone.NoArea`): `PlayThis` ("Play this card": a Character through `playCards`, so it enters active, asks on a full board and fires [On Play] after all damage; a Stage replaces the old one) and `ActivateThisMain` (an Event's [Main] without paying its cost, 10-2-3-1-1; not card activation, so no `EventActivated`). Either way the card isn't trashed afterwards, because no area is empty by then ("unless otherwise specified", 10-1-5-3).
- **Stages (4f, 2-7-4, 3-8, 2-8-2):** `PlayStage(cardId)` rests DON!! for the cost and puts the Stage in `Player.stage`, active (3-8-4). A new Stage first trashes the old one (3-8-5-1): rule processing, not a K.O. Each Stage gets an instance id and `CardRef.Stage(id)`, so a new one is a new card (3-1-6) and its [Once Per Turn] starts over. Its text only works there (2-8-2): `cardsInPlay` (abilities, permanent effects, triggers) includes the Stage, while `ownCards` stays the cards with power (DON!!, counters, attacks). A Stage has no power (2-6-2), is never given DON!! (6-5-5-1), and can't attack or be attacked. Refresh sets it active (6-2-4). `StagePlayed` drives its [On Play].
- **Adding DON!! (4f):** `Effect.AddDon(count, rested, upTo)` adds from the DON!! deck (`maxDon − don`), as many as it holds; rested ones become usable at the next refresh. "Up to" asks once per DON!!, so the player can stop at any number. The DON!! Phase uses the same `addDonFromDeck`, and `DonAdded` says whether they were rested.
- **Effects:** `Draw(n)` draws as many as possible. `May(effect)` asks its controller yes or no (8-1-2). `PowerMod(target, amount, until)` adds modifiers to `This`, `YourLeader`, `AllYourCharacters`, `AllMatching(filter)` or `Choose(filter, count, upTo)` targets, each modifier belonging to its target's owner; a `ThisBattle` one outside a battle does nothing, and modifiers are never made for cards that aren't in play. `KO(target)` K.O.s Characters through `koCharacter`, so [On K.O.] fires for each card's owner (10-2-1); Leaders can't be K.O.'d. `Rest(target)` rests Leaders or Characters (4-4). `ReturnToHand(target)` puts Characters into their owner's hand as new cards (3-1-6). Their DON!! go back to the cost area rested (6-5-5-4), and their modifiers are dropped. Several targets are processed in the order chosen, skipping any that have left the field. `If(conditions, effect)` is an "if" clause in the middle of an effect. It's checked when the effect reaches it; a failed "if" skips its clause (4-10-1), but what comes after still happens (4-10-2). `All(effects)` runs them in order.
- **Rule processing is immediate (9-1-2):** defeat is checked after every part of an effect. Once the game is over, nothing else resolves and the queue is cleared.

### Effects added in Phase 6

Each of these lives in one place, which every rule that needs it goes through:

- **Continuous effects and durations** (`Power.scala`): an effect that lasts is a `Modifier` on a card (power, cost, base values, a keyword, "can't", a negation) or a `PlayerRestriction` on a player, with an `Expiry` fixed when it's applied ("until the end of your opponent's next turn" means the same turn whoever's turn it is later). Keywords and "can't" are only read through `keywordsOf` and `cant`.
- **Changed values** (`Values.scala`): power, cost and their base, counters, hand costs and the Life value are read through one `Lookup`, built by `permanentsApplied`, which applies permanent effects in the order of 8-1-3-3-5 and repeats until nothing changes. Every filter, condition, battle and view reads values from it.
- **New timings and delayed effects** (`Triggers.scala`): the start of a turn or Main Phase, the end of a battle, the start of the game; `Effect.Later` waits in `GameState.delayed` for its moment.
- **Choices** (`Effect.ChooseOne`, `Choose`): "choose one", "your opponent chooses", a number, a player; `Effect.By` carries an effect out as each player, the turn player first (1-3-10).
- **Effect damage and Life** (`LifeTriggers.scala`): damage by an effect goes through the same Life-card questions as in battle; Life cards can be face-up, looked at and arranged.
- **Replacement effects** (`Replacements.scala`): every K.O. and every return to hand by an effect goes through `happen`, which offers the replacements that could replace it first, in the order of 8-1-3-4-2.
- **Effects on effects** (`EffectsOnEffects.scala`): `effectChanges` reads what other effects do to a card's own effects (negated, costs or conditions added, a cost paid another way) and `abilityNow` applies it to an ability; every activation goes through it, [On K.O.] with what was true on the field.
- **Infinite loops** (`Loops.scala`, `model/Ids.scala`): see [`step`](#step-action-dispatch). Positions are states with instance ids renamed in order (`positionOf`), compared as the deciding player sees them for the restart rule.

### Legal actions

`legalActions(state)` builds the full list of actions `step` accepts. The acting player can always concede too (`Action.Concede`, 1-2-3), and the other player can only concede. Last, the loop rule leaves out a choice that would restart a loop from the same position, unless every choice would (11-1-1-2):

- **Decision pending:** only the answers, for the player who must decide: `Yes` / `No` for "you may" (`Yes` only when the hand can pay the costs it starts with, `canSayYes`); `Yes` (only for a card with a [Trigger]) / `No` for a life card; for a target choice, `Select` for each candidate not chosen yet (while below the maximum) and `DoneSelecting` once the minimum is reached; for simultaneous triggers, one `ResolveFirst(index)` per option; for a search, `Pick` for each matching card not taken yet, and `DoneSelecting` at any time (asked even when none match); for placing cards, one `PlaceNext(index)` per remaining card; for a hand or trash choice, `Pick` for each candidate not chosen yet (while below the maximum) and `DoneSelecting` once the minimum is reached; for a full board while playing by effect, one `Select` per own Character; for DON!! −X, one `ReturnDon(from)` per place that has DON!!.
- **Setup:** `GoFirst`/`GoSecond` for the coin-flip winner, then `KeepHand`/`Mulligan` for each player in turn.
- **No battle open:** `playActions` (affordable characters in hand, deduplicated; on a full board, one `PlayCharacter(id, Some(instanceId))` per character that could be trashed) ++ `stageActions` (one `PlayStage` per affordable Stage in hand) ++ `eventActions` (one `ActivateEvent` per affordable [Main] Event in hand, deduplicated) ++ `donActions` (attach to Leader or any own character, if `activeDon > 0`) ++ `activateActions` (one `Activate(ref, index)` per [Activate: Main] ability whose conditions hold, whose [Once Per Turn] use is free and whose cost can be paid) ++ `attackActions` (every attacker × target pair, from turn 3; characters played this turn only with Rush) ++ `EndTurn`.
- **Battle open, Block step:** `blockActions`, which is one `Block(id)` per usable Blocker (see `blockers`), plus `NoBlock`.
- **Battle open, Counter step:** `counterActions`, which is one `Counter(id, target)` per distinct character in the defender's hand with counter > 0 and per own Leader/Character, with the attacked card first, then one `ActivateEvent` per affordable [Counter] Event in the defender's hand, plus `NoCounter`.
- **Game over:** `Nil`.

### Speed

Most of a step's time goes into working out card values: every power, keyword and cost in the legal actions and the views asks for them, and each answer applies all permanent effects (8-1-3-3-5) again. `GameState.cacheValues`, chosen at `Setup.newGame`, lets the engine keep the values of the last state it was asked about and give them again for the very same state object. A state is never changed, so the same object always has the same values.

| | Random games, steps per second |
|---|---:|
| `cacheValues = false` (default) | about 1,500 |
| `cacheValues = true` | about 10,000 |

Off, the engine keeps nothing anywhere. On, that one slot is the only thing in the engine that isn't a plain value; it's read and written whole, so several threads can share it (they'd only overwrite each other's slot). `CacheTest` plays whole games both ways and compares every action, state, legal-action list and view.

### Setup and the seed

```mermaid
flowchart LR
  v["two ValidDecks"] --> sh
  s0["seed (from caller)"] --> sh["shuffle P1 deck,<br/>then P2 deck"] --> fl["flip: who chooses"] --> gs["GameState.seed<br/>pregame = ChooseOrder"]
  gs --> ord["GoFirst / GoSecond<br/>both draw 5"] --> mul["first player, then second:<br/>KeepHand or Mulligan<br/>(reshuffle via withRng)"] --> life["place life<br/>top of deck at the bottom"] --> ref["enterPhase(Refresh)<br/>turn 1"]
```

`Setup.newGame` only accepts `ValidDeck`s (see [Deck validation](#deck-validation)), so a game can't start with an illegal deck. Setup follows 5-2-1-4 to 5-2-1-7. Hands are drawn only after the turn order is chosen, so the chooser can't look at their hand first. Life is placed only after both mulligan decisions.

All randomness comes from `Rng`, the engine's own SplitMix64 generator. Every function in it is pure: `seed => (value, nextSeed)`. `scala.util.Random` isn't used, because its algorithm isn't guaranteed to stay the same across Scala/JDK versions, and that would break old replays. `RngTest` pins the exact output: the reference SplitMix64 values plus one shuffle.

During a game, randomness must go through `withRng(state)(draw)`. It reads `state.seed`, runs the draw and stores the advanced seed in one call, so no caller can forget the write-back:

```scala
val (reshuffled, seeded) = withRng(state)(shuffle(p.hand ++ p.deck, _))
```

### Per-player views

`GameState` holds everything, hands and deck order included. What a player may see is `viewFor(state, player): PlayerView` (C10). The API ([below](#the-api)) sends views to GUIs, AIs and other clients, and steps the real state with the actions they send back:

```scala
val v = game.view(P2)               // all a bot or client ever gets
val a = bot(v)                      // picks from v.legal
game.submit(P2, a, game.seq)        // the API keeps the real state and steps it
```

- **Zones:** open areas (Leader, Characters, Stage, trash, DON!!) are in full, for both players. A hand is `Cards.Shown` to its owner and `Cards.Hidden(count)` to the opponent; decks and life are `Hidden` for both (3-1-4, 3-1-5, 3-2-2, 3-4-2, 3-4-3, 3-10-2). The seed isn't in a view: it would predict every later shuffle. `SideView.power` is each card's power as the engine calculates it.
- **`legal`:** the viewer's legal actions, empty when it isn't their move. `acting` says whose move it is.
- **Questions:** `PendingView.Open(decider, controller, source, question)` for the player answering it (the question and the card its effect comes from, not the rest of the effect: that's the engine's work), and for the other one when it holds nothing secret (target choices, "you may", trigger order, DON!! −X, the trash). `Secret(decider, what)` otherwise: a search, placing cards, choosing from a hand, a life card, a full-board play from the hand. `SecretQuestion` has only counts, not even a minimum or maximum, since those depend on how many hidden cards match. One exhaustive match (`secretPart`) decides this, so a new `Question` doesn't compile until someone decides whether it hides anything.
- **No skips on secret cards:** whether a question is asked at all is visible to both, so the engine never decides it from cards the other player can't see. Every life card asks; a search, placing cards and choosing from a hand are asked whenever the area has cards, even with nothing to choose ("Done" only) and never decided for the player; a "you may [cost]" is only skipped when public counts rule it out, otherwise asked with `Yes` offered only if the hand can pay.
- **New fields must be decided on:** `viewFor` takes `GameState` and `Player` apart field by field, so a field added to either doesn't compile until it's decided whether players may see it.
- **What guards it:** `ViewScrambleTest` scrambles, in every state of 50 random games and for both players, everything that player can't see (the opponent's hand, deck and life, their own deck and life, the seed, the secret cards in the opponent's questions), and the view, `legal` included, must stay the same.
- **A view is what you can see now,** not what you remember: a card revealed into the opponent's hand earlier is only counted afterwards. Remembering it is the client's job, from the events (which carry nothing secret).
- **Leaks that stay:** that a decision is pending, and who makes it, is visible to both (as at a table). A choice among cards in play with only one answer is still made automatically: those cards are open.

### The API

Clients play through `optcg.api` (Phase 7, [plan and decisions](#phase-7-plan-the-api)). Three layers, each a thin shell around the next:

- **`Game`**, the facade. `Game.start(deck1, deck2, seed)` is the only way to get one; `submit(player, action, seq)` the only way to change one. An action counts only if it's in that player's `legal` now, and only with the `seq` (actions accepted so far) the client last saw: anything else is `Rejected.Stale(current)` or `Rejected.NotLegal`, with no reason that could depend on the other player's hidden cards. Both players get the same events; each gets their own view.
- **JSON** (`Json.scala`, jsoniter-scala), derived from the model's own types. A case with fields is an object with a `"type"`; an enum with only plain cases is a string (`"P1"`); a `CardRef` is `"leader"`, `"char:c3"` or `"stage:c7"`; a card is its card number, and only the `Cards` reply has cards in full; every field is written. Reading is strict: an `Action` or request with an unknown field is refused (a case without fields ignores what follows its `"type"`).
- **The stdio protocol** (`Protocol.scala`, `Stdio.scala`): `scala-cli run . --main-class optcg.api.stdio`. One JSON object per line in, one reply line out for each. One client speaks for both players, so every `Act` names its player and every `Update` has both views; a new `Start` replaces the game.

| In | Out |
|---|---|
| `{"type":"Cards"}` | `{"type":"Cards","cards":[…]}`: every card of the catalog, in full |
| `{"type":"Start","seed":7,"p1":"…","p2":"…"}` (deck lists as text; optional `"cacheValues":true`) | `Update` with `seq` 0, or `Invalid` with every problem in both deck lists |
| `{"type":"Act","player":"P1","seq":4,"action":{…}}` | `Update`, or `{"type":"Refused","reason":{"type":"Stale","seq":5}}` / `{"type":"NotLegal"}` |
| `{"type":"Show"}` | the current `Update` again, without events |
| anything else, or `Act` / `Show` before a `Start` | `{"type":"Invalid","problems":[…]}` |

`Update` is `{"type":"Update","seq":5,"events":[…],"views":{"P1":{…},"P2":{…}}}`. A bug in the engine is answered with `{"type":"Error","message":…}`, and the session goes on from before that line. A client takes an action from the acting player's `legal` and sends it back unchanged (see the [Python loop](#phase-7-plan-the-api)). The engine is deterministic and `Start` carries the seed and both deck lists, so a session's input lines are its replay (C11).

### The driver loop

```mermaid
flowchart TD
  start["play(args)<br/>parseArgs: [seed] [deck] [deck]"] --> rd{"readDecks<br/>through the catalog"}
  rd -->|"Left(problems)"| bad["print every problem"]
  rd -->|"Right(decks)"| ng["Setup.newGame(deck1, deck2, seed)"] --> loop
  loop["gameLoop(state, history, replay,<br/>shownTo, lastEvents)"] --> sv["v = screenFor(state):<br/>the acting player's view"] --> ch{"another player than<br/>the last screen?"}
  ch -->|yes| pass["pass screen: scroll away,<br/>wait for Enter,<br/>then the last events again"] --> r
  pass -->|"q or EOF"| quit
  ch -->|no| r["println(render(v))"] --> over{"state.result?"}
  over -->|"Some(Winner / Draw)"| fin["print result and replay info"]
  over -->|None| menu["print numbered v.legal<br/>(describe)"] --> rc["readChoice"]
  rc -->|"invalid input"| rc
  rc -->|"q or EOF"| quit["Quit."]
  rc -->|"index i"| st["stepWithEvents(state, v.legal(i))"]
  st -->|"Right(next)"| log["print next.events<br/>(describeEvent)"] --> loop
  st -->|"Left(err): a bug"| loop
```

`gameLoop` and `readChoice` are `@annotation.tailrec`. The compiler turns them into loops, so this needs no `var` and won't overflow the stack.

---

## What has been done, phase by phase

### Phase 0: Foundation (in `efd7115`)
**What:** an immutable data model and game setup.
**How:** every type is a `case class` or `enum`, so you get structural equality, `copy` and pattern matching for free. Zones are `List`s, with the top of the deck or life at the head. `Setup.newGame` threads the seed through both shuffles, deals 5 cards plus life, and enters Refresh.

### Phase 1: Playable vanilla skeleton (`efd7115`)
**What:** `Action`, `GameError`, the phase progression, `step`, `legalActions` and the win/loss check.
**How:**
- `enterPhase` encodes the turn rules: the first player doesn't draw on turn 1, DON!! goes +1 then +2 up to the cap, and drawing from an empty deck loses.
- `step` returns `Either`. Small helpers (`updatePlayer`, `updateActive`, `updateOpponent`, `updateChar`) keep the nested `copy` calls readable.
- `playCharacter` mints instance ids from a counter stored in the state, so the ids are deterministic too.

### Phase 2: Combat (`6da5451`, `8dbd6f2`)
**What:** attack declaration, power comparison, life damage, KO, and the counter step.
**How:** an attack doesn't resolve immediately. It **opens a `Battle`** stored in `GameState.battle` and returns. This was the engine's first *pending decision*: while the battle is open, `step` sends actions to `battleStep`, and `legalActions` offers only the defender's counter choices. `NoCounter` closes the battle and calls `resolveBattle`. Counter cards are trashed, and their value was added to the battle (later per-card `Boost`s, and since 4c step 1 `ThisBattle` modifiers).

### Phase 3: Driver and tests (`70efbe7`, `3ea6a3c`)
**What:** 48 munit tests and the hot-seat text driver.
**How:**
- The tests share an `EngineSuite` base class with fixtures. `newGame` gives a real game, while `player`, `inPlay` and `midGame` build exact mid-game positions by hand. The `run` and `rejected` helpers apply actions.
- `DeterminismTest` plays whole random games driven by a *test-side* seeded RNG and checks the invariants after every step.
- The driver separates pure rendering (`Render.scala`) from I/O (`Main.scala`).
- This phase also moved the code into packages (`optcg.model` / `optcg.engine` / `optcg.driver`), pinned Scala 3.9.0, removed unused errors, and deduplicated `PlayCharacter` in `legalActions`.

### Vanilla rule fixes and own RNG (`7502ea9`)
**What:** rule deviations R1, R2, R3, R5 and R6 fixed against the official Comprehensive Rules, the life order fixed, and C2/C3 fixed with the engine's own PRNG. 75 tests.
**How:**
- **Setup (R1, R5):** a `Pregame` state (`ChooseOrder` → `Mulligan` × 2) is handled by `pregameStep` before turn 1. The coin flip uses the seed, and the mulligan reshuffle goes through `withRng`.
- **Deck-out (R3):** `checkDefeat` runs after every successful `step`.
- **Full board (R2):** `PlayCharacter(cardId, replacing)`. The action handler validates the request (`BoardFull`, `BoardNotFull`, `IllegalTarget`) and pays the cost. Then it calls `placeCharacter(state, owner, card, replacing)`, a primitive with no checks that effects can reuse later. The replaced character is trashed, not K.O.'d (3-7-6-1-1).
- **Counter target (R6):** `Counter(cardId, target)` adds a `Boost` to the `Battle`, and `powerOf` reads it.
- **RNG (C2, C3):** `Rng` (SplitMix64 + Fisher–Yates) and `withRng`, pinned by golden tests.

### Deck validation (`d816d83`)
**What:** R4, deck construction rules 5-1-2 to 5-1-2-3. 86 tests.
**How:**
- `DeckCard` union type: a Leader in a deck no longer compiles.
- `deckErrors` reports every broken rule at once. `ValidDeck` has a private constructor and is the only deck type `Setup.newGame` accepts.
- `DeckTest` was written first and failed on the old fixture, which broke the 4-copy rule.
- Both `mixedDeck` (tests) and `SampleDecks.red` (driver) became legal decks with 13 card numbers. The new card ids invalidate replays recorded before this commit.

### Illegal-action test (`267bb31`)
**What:** C8 closed. `legalActions` and `step` are now checked to agree in both directions. 87 tests.
**How:**
- `candidateActions(state)` builds every action shape from the ids that exist in the state (both players, every zone), plus a `"ghost"` id that never exists.
- At every state of 10 random games, every candidate that `legalActions` doesn't list must be rejected by `step`. That's about 291,000 actions in about 0.2 s, and they hit every reachable `GameError`.
- Planting a bug (removing the `BoardNotFull` check) makes the test fail on the first game, naming the exact action, seed and turn.

### No silent fallbacks (`64f9c84`)
**What:** C6 closed. 91 tests.
**How:**
- `powerOf` returns `Option[Int]`, which is `None` for a card that isn't in play.
- `resolveBattle` handles three outcomes: attacker wins, defender wins, or a card is missing. A missing card ends the battle with no damage (7-1-3-1-3).
- The driver shows `<missing …>` instead of a raw id or a plausible-looking power.
- One test covers a missing attacker against a 0-power target. Under the old "missing = 0" fallback the attacker would win the tie and K.O. the target. Planting that fallback back in makes the test fail.

### Rules in the vanilla game (Phases 0–3 and the fixes)

| Rule | Says | What it means for the engine |
|---|---|---|
| 1-1, 1-1-1 | two players, head to head | — |
| 1-2 to 1-2-2-2 | the game ends when a player loses: their Leader takes damage at 0 life, or their deck has 0 cards; they lose at the next rule processing | both are checked by rule processing, after every action and while effects resolve |
| 1-3, 1-3-1 | card text takes precedence over the rules | — |
| 1-3-2 to 1-3-2-2 | an impossible action isn't carried out, and as much as possible of the rest is; a card already in a state stays so; doing something 0 or fewer times does nothing | — |
| 2-7, 2-7-1, 2-7-5 | the cost to play a card from the hand; only Characters, Events and Stages have one | — |
| 2-7-2 | Character: reveal it, rest active DON!! equal to its cost, then play it | `PlayCharacter` pays with active DON!!; Characters, Stages and Events are paid the same way |
| 2-9, 2-9-1, 2-9-3 | the Life value; only Leaders have one | — |
| 2-9-2, 2-9-2-1 | at the start, Life cards come face-down from the top of the deck, so the deck's top card ends at the bottom of life | — |
| 2-10 to 2-10-2 | the counter value: power added in the Counter Step; only Characters have one | — |
| 3-1, 3-1-1, 3-1-3 | the areas: deck, DON!! deck, hand, trash, Leader, Character, Stage, cost and Life areas, one of each per player | — |
| 3-2, 3-2-1 | each player's deck goes in their deck area at the start | — |
| 3-3 to 3-3-3 | the DON!! deck: open to both players; several DON!! move one at a time | — |
| 3-4, 3-4-1 | drawn cards go to the hand | — |
| 3-6 to 3-6-3 | the Leader area: each player's Leader, face-up, for the whole game; no effect or rule moves it | the Leader, Characters and the Stage are all a card in play of the same shape (`InPlay`): rested, DON!! given; effects on it with a duration are `Modifier`s |
| 3-7 to 3-7-3 | the Character area: open, face-up; putting a Character there is "playing" it | — |
| 3-7-4 | a played card can't attack the turn it's played, unless its text says otherwise | `playedThisTurn` keeps a new Character from attacking; [Rush] and [Rush: Character] are the exceptions |
| 3-7-5 | a card placed in the Character area enters active unless the effect says otherwise | played Characters are active, by action or by effect (including a [Trigger]) |
| 3-7-6, 3-7-6-1 | at most 5 Characters; to play a 6th, trash one of yours first | `PlayCharacter(id, replacing)`; playing by effect asks which to trash |
| 3-7-6-1-1 | that trash is rule processing, so no effect applies | it isn't a K.O.: no [On K.O.] |
| 3-9 to 3-9-3 | the cost area holds DON!!: open; the player chooses which DON!! pay a cost; new DON!! come in active unless an effect says otherwise | — |
| 4-3 to 4-3-2 | the turn player and the non-turn player | — |
| 4-5 to 4-5-3 | drawing: the top card of the deck to the hand, unrevealed, X times; 0 does nothing | — |
| 4-7, 4-7-1 | playing a card: paying its cost and activating or playing it from the hand | — |
| 5-2 to 5-2-1-3 | present a legal deck, shuffle it, place the Leader face-up | — |
| 5-2-1-4, 5-2-1-4-1, 5-2-1-5 | someone is picked to choose going first or second | a seeded coin flip, then `GoFirst` / `GoSecond` |
| 5-2-1-6, 5-2-1-6-1 | draw 5; first player first, each may redraw once (return, reshuffle, draw 5) | `Mulligan` / `KeepHand`; the shuffle goes through the seed |
| 5-2-1-7 | life = top cards of the deck, so the deck's top card ends at the bottom of life | life order matters for which card is taken first |
| 5-2-1-8 | the first player starts their turn | — |
| 6-1 to 6-1-2 | Refresh → Draw → DON!! → Main → End | one `step` runs from Refresh to Main; the End Phase resolves, then the turn passes |
| 6-2, 6-2-3, 6-2-4 | given DON!! go back to the cost area; everything rested becomes active | refresh resets DON!! and rested flags, the Stage's too |
| 6-3, 6-3-1 | draw 1; the first player skips it on their first turn | — |
| 6-4, 6-4-1 to 6-4-3 | add 2 DON!! (1 on the first player's first turn), fewer if the DON!! deck runs out | capped at the Leader's `maxDon`; effects that add DON!! use the same rule |
| 6-5, 6-5-2, 6-5-2-1 | in the Main Phase, play cards, activate effects, give DON!! and battle, in any order, as often as wanted; then the End Phase | — |
| 6-5-3, 6-5-3-1 | in Main: play Characters and Stages, activate [Main] Events | one action per kind of card |
| 6-5-5, 6-5-5-1 to 6-5-5-3 | give an active DON!! to your Leader or a Character: +1000 power during your turn, as often as you like | `AttachDon(target)`; never to a Stage |
| 6-5-6 to 6-5-6-2 | neither player battles on their first turn | no attacks on turns 1 and 2, Rush included |
| 6-6-1-4 | the turn passes to the other player | also clears [Once Per Turn] uses |
| 7-1, 7-1-1, 7-1-1-1, 7-1-1-2 | rest an active Leader or Character to attack the opponent's Leader or a rested Character | `Attack(attacker, target)` |
| 7-1-3 to 7-1-3-1-1 | Counter Step: trash Characters with a counter value for power this battle | `Counter(cardId, target)`, any number of times |
| 7-1-3-1-3 | attacker or target moved by the end of the Counter Step: no Damage Step | — |
| 7-1-4 to 7-1-4-1-1 | Damage Step: the attacker wins on equal or higher power; a Leader takes 1 damage | — |
| 7-1-4-1-1-1 | 0 life when damage is determined: the attacker wins | checked once, before any card moves |
| 7-1-4-1-1-2 | otherwise the top life card goes to the hand, or its [Trigger] is activated | one life card at a time, so a [Trigger] can pause the damage |
| 7-1-4-1-2 | a Character that loses is K.O.'d | the battle waits while [On K.O.] resolves |
| 7-1-4-2 | a weaker attacker loses and nothing happens | — |
| 9-2 to 9-2-1-2 | defeat: damage at 0 life, or 0 cards in the deck; everyone who meets one loses | both decks empty at once is a draw |

The deck rules are in [Deck validation](#deck-validation).

### Phase 4a: keywords (`bf12fea`)
**What:** Rush, Double Attack and Banish. 106 tests.
**How:**
- `enum Keyword`, with `keywords: Set[Keyword] = Set.empty` on `Character` and `Leader`. A Leader can have Double Attack or Banish too. `keywordsOf` returns `None` for a missing card, like `powerOf`.
- **Rush (10-1-1-1):** `attackers` allows a character played this turn if it has Rush. The first-turn rule (6-5-6-1) still applies, so Rush can't attack on turn 1 or 2. That's the confirmed ruling.
- **Double Attack (10-1-2-1)** and **Banish (10-1-3-1)** go through `damageLeader(state, damage, banish)`, which follows 7-1-4-1-1:
  - The 0-life win check happens once, when damage is determined.
  - Each point of damage then moves the top life card, to the hand or, with Banish, to the trash (so no [Trigger]).
  - So Double Attack against 1 life takes that card but **doesn't win**. That's the confirmed ruling: only the card move is repeated (7-1-4-1-1-3).
- The sample deck has a Rush Scout, a Banish Raider and a Double Attack Captain. The random-playout deck has one card of each keyword, so the property tests cover keywords too.
- Four planted bugs (Rush ignored, Double Attack dealing 1, the second point winning at 0 life, Banish ignored) are each caught by the new suites.

**Rules in 4a:**

| Rule | Says | What it means for the engine |
|---|---|---|
| 3-7-4 | a played card can't attack the turn it's played, unless its text says otherwise | `playedThisTurn` keeps a new Character from attacking; [Rush] and [Rush: Character] are the exceptions |
| 4-1 to 4-1-2 | effects are card text; keyword effects are effects too | — |
| 7-1-4-1-1-3 | 2 or more damage repeats the life card move | Double Attack against 1 life takes it but doesn't win |
| 10-1-1, 10-1-1-1 | [Rush]: can attack the turn it's played | — |
| 10-1-2, 10-1-2-1 | [Double Attack]: 2 damage to the Leader | — |
| 10-1-3, 10-1-3-1 | [Banish]: the life card is trashed, and its [Trigger] doesn't activate | — |
| 10-1-6, 10-1-6-1 | [Rush: Character]: can attack the opponent's Characters the turn it's played | a Character played this turn may attack, but only rested Characters, never the Leader; [Rush] on the same card wins |

### Phase 4b: Blocker and battle steps (`035c6e8`)
**What:** [Blocker] (10-1-4-1), [Unblockable] (10-1-7-1) and a Block Step before the Counter Step (7-1-2). 120 tests.
**How:**
- `Battle.step: BattleStep` (`Block` or `Counter`). `battleStep` dispatches on the step, and a battle action in the wrong step is `WrongBattleStep`.
- `blockers(state, battle)` lists the defender's characters that have [Blocker], are active, aren't `CantBlock` and aren't the attacked card, unless the attacker is [Unblockable]. `Block(id)` rests one and makes it the new target, then moves to the Counter step, so there's only one block per battle (7-1-2-1).
- The Block step is skipped when `blockers` is empty, so `Battle.step` defaults to `Counter`.
- The sample deck has two Blockers and an Unblockable card. The random-playout deck has the same, and `candidateActions` generates `Block`/`NoBlock`.
- Seven planted bugs (rested or `CantBlock` blockers allowed, Unblockable ignored, target not changed, Blocker not rested, repeated blocks, Block step never skipped) are all caught. Removing `Block` from `candidateActions` is caught by the coverage check.
- Not done yet: [Rush: Character] (10-1-6-1; done later, `db2f204`). Also, the "card left the field" checks at the end of the Attack and Block steps (7-1-1-4, 7-1-2-3) are only handled at the Damage step. That's enough until effects can remove cards. (7-1-1-4 was done later, in 4d; 7-1-2-3 is still open, see R8.)

**Rules in 4b:**

| Rule | Says | What it means for the engine |
|---|---|---|
| 1-3-3 | when an effect prohibits an action, the prohibition wins over an effect requiring it | — |
| 7-1-2, 7-1-2-1 | Block Step: one [Blocker] per battle | blocking moves straight on to the Counter Step |
| 7-1-2-3 | attacker or target moved in the Block Step: go to the End of the Battle | checked once the [On Block] effects have resolved; no Counter Step then |
| 10-1-4, 10-1-4-1 | [Blocker]: rest it in the Block Step to become the target | — |
| 10-1-7, 10-1-7-1 | [Unblockable]: the opponent can't block it | — |

### Phase 4c step 1: modifiers (`f9ea842`)
**What:** continuous power changes with a duration. 128 tests.
**How:**
- `Modifier(owner, target, amount, until)` in `GameState.modifiers` replaces `Battle.boosts`, and counters are now `ThisBattle` modifiers.
- `powerOf` adds modifiers up, and power can go negative (1-3-6-1).
- `endBattle` expires `ThisBattle` modifiers (7-1-5), and the End Phase expires `ThisTurn` ones (6-6-1-3).
- `dropStaleModifiers` removes modifiers on cards that left the field (3-1-6).
- All 120 earlier tests passed unchanged. Five planted bugs were caught.

### Phase 4c step 2: trigger machinery and [On Play] Draw (`100a79c`)
**What:** abilities as data, events, the trigger queue and `stepWithEvents`. 145 tests.
**How:**
- `Ability(timing, effect, condition)` lives on `Character` and `Leader`, and `GameEvent` describes what happened.
- `Outcome(state, events)` is threaded through the action handlers, and `GameState.queue` holds pending triggers. `resolveTriggers` follows 8-6, 8-1-3-1-3 and 9-1-2 (see [Events and triggered abilities](#events-and-triggered-abilities)).
- The random-playout deck has an [On Play] Draw card, and every state must have an empty queue.
- Six of seven planted bugs were caught. The seventh (`All` continuing after a deck-out) can't be detected while Draw is the only effect, since drawing from an empty deck does nothing. A Draw-then-PowerMod test in step 3 covers it.

### Phase 4c step 3: attack triggers, PowerMod and conditions (`a1c8e73`)
**What:** [When Attacking], [On Your Opponent's Attack], [On Block], `PowerMod`, and the [DON!! xX] / [Your Turn] / [Opponent's Turn] conditions. 166 tests.
**How:**
- `AttackDeclared` and `Blocked` events trigger the new timings (see [Events and triggered abilities](#events-and-triggered-abilities)).
- `runUntilDecision` and `proceed` replace the single trigger pass, so the Block/Counter decision happens after the Attack step's triggers. `endAttackStep` also follows 7-1-1-4.
- `Ability.conditions` is a list, and all must hold.
- Twelve planted bugs were caught, including rescanning old events (double firing) and the step-2 leftover (`All` after a deck-out).

### Phase 4c step 4: [On K.O.] (`7720a28`)
**What:** [On K.O.] with conditions checked on the field and resolution from the trash (10-2-17-1). 177 tests.
**How:**
- `CharacterKOd` carries a snapshot of the card, `TriggerSource` tells in-play sources from K.O.'d ones, and `koCharacter` takes an explicit owner (part of C5).
- The internal `EndOfBattle` step lets [On K.O.] resolve before the battle ends (7-1-4-1-2).
- Found along the way: a game won in battle left the battle open in the final state. The new invariant caught it in the random games, and the loop now closes the battle on game over.
- Eight planted bugs were caught. "PowerMod on cards not in play" can't be seen through `step`, because the end-of-step cleanup hides it, so it's tested directly on `resolve`.

### Phase 4c step 5: End of turn (`a62be7e`)
**What:** [End of Your Turn] and [End of Your Opponent's Turn] in the End Phase (6-6). 186 tests.
**How:**
- `EndTurn` enters the End phase and emits `EndPhase(player)`. Its triggers resolve with the turn player's first (6-6-1-1-2), and `proceed` then calls `finishTurn`: "this turn" effects end (6-6-1-3), and the turn passes (6-6-1-4).
- `GameState.phase` is now really `End` during a step. That's the first part of C1, and it's still never seen between steps.
- Six planted bugs were caught. "This-turn effects end before the End-of-turn triggers" gave the same final state, because no End Phase effect reads power yet, so the order is tested directly on `enterPhase(End)` and `finishTurn`.
- Gap: the Draw phase's draw and the DON!! phase's DON!! still emit no events. Nothing listens for them yet, but a GUI would want them. Closed in step 7.

### Phase 4c step 6: permanent power effects (`650824f`)
**What:** permanent effects such as "[DON!! x1] [Your Turn] This Character gains +1000 power" (8-1-3-3). 198 tests.
**How:**
- `permanents: List[Permanent]` on cards, kept apart from triggered `abilities` because a permanent effect has no timing. For now there's one kind, `PermanentEffect.Power(target, amount)`.
- `permanentPower` in `powerOf` adds the effects of every card the owner has in play whose conditions hold right now (8-1-3-3-2). Nothing is stored, so effects follow the turn, DON!! and cards entering or leaving the field automatically.
- `targetRefs` is shared with the triggered `PowerMod`. Permanent effects are read with an explicit `match`, so adding a new kind gives a compiler warning instead of a runtime error.
- Five planted bugs were caught.

### Phase 4c step 7: turn events, card text and the sample deck (`110ea4e`)
**What:** events for the whole turn, card text and an event log in the driver, and ability cards in the sample deck. 209 tests. **This completes 4c.**
**How:**
- `enterPhase`, `finishTurn`, setup and `damageLeader` return `Outcome`, with new `TurnStarted`, `DonAdded` and `LeaderDamaged` events. The Draw phase uses `drawCards`.
- A property test over the random games checks that every change to deck, life and DON!! after setup matches the events.
- `CardText.scala` builds card text from ability data. Every enum is matched in full, so a new timing or effect is flagged by the compiler until it has text. `Main` prints an event log through `describeEvent`.
- The sample deck has a card for every timing, a Brawler and a leader with permanent effects. Old replays don't reproduce.
- Four planted bugs in the new events were caught.

### Card identity: types and attributes (`a636ecc`)
**What:** cards carry types and attributes, and the engine can match names, types and attributes the way card text refers to them (chapter 2). 223 tests. Done before 4d because 4d's effect filters are built on it.
**How:**
- `enum CardType(label)` is a **closed list**, so a typo in a card definition is a compile error. Each case carries its exact printed label ("Straw Hat Crew"). `CardType.fromLabel` is the only way to turn text into a type, and it returns `None` for unknown labels, so a future card loader fails loudly. It starts with 6 real types and grows as cards are added, with labels copied from the [official card list](https://en.onepiece-cardgame.com/cardlist/).
- `enum Attribute(label)` holds the six attributes of 2-5-2.
- Card names stay `String`s: there are thousands, and many cards share one. Effects should refer to a card definition's `name` instead of retyping it.
- `Identity.scala` has one function per rule, exact and case-sensitive like printed text: [Name] (2-1-2), "part of a name" (2-1-2-1), {Type} with any of several types counting (2-4-2, 2-4-3), "part of a type" on the label (2-4-3-1), and `<Attribute>` (2-5-4). Attributes only exist on Leaders and Characters (2-5-5).
- The driver prints the type line (`Straw Hat Crew/Supernovas <Strike>`), and the sample deck has types and attributes.
- Four planted bugs were caught, after adding a missing case-sensitivity test for partial names.

**Rules for card identity:**

| Rule | Says | What it means for the engine |
|---|---|---|
| 2-1, 2-1-1, 2-1-2 | `[Name]` in text means a card with exactly that name | names stay plain strings; matching is exact and case-sensitive |
| 2-1-2-1 | a name part in quotes means a name containing it | substring match, case-sensitive |
| 2-4 to 2-4-3 | a card can have several types, split by "/"; `{Type}` in text means a card with that type | types are a closed `CardType` enum, so a typo can't compile |
| 2-4-3-1 | a type part in quotes means a type containing it | substring match on the printed type label |
| 2-5 to 2-5-6 | six attributes; a card can have several and counts as all of them; only Leaders and Characters have them; `<Attribute>` in text | `Attribute` enum, `attributes` only on `Leader` and `Character` |

### Phase 4d step 1: pausing for a decision and "you may" (`44da979`)
**What:** an effect can stop, wait for a player's yes/no answer and continue on the next step (8-1-2, 8-4-4). 237 tests.
**How:**
- `GameState.pending` holds the question and a `Continuation` with the rest of the effect. When an effect inside `All` pauses, the effects after it go into the continuation (`resolveList`).
- The queue drain and `runUntilDecision` stop at a question, which makes the End phase and battle steps pausable (C1). `pendingStep` answers it and continues.
- `applyAction`, `legalActions` and `actingPlayer` check the pending decision first, before phases and battles.
- The random games pause 216 times: in the Main phase, the Attack step, the Counter step, at the end of a battle and in the End Phase, for both the turn player and the non-turn player. The invariants about empty queues and internal steps now apply only when nothing is pending, and a pending decision always belongs to the acting player.
- Six planted bugs were caught. "A finished game keeps its question" can't happen in normal play, so that guard is tested directly.

### Phase 4d step 2: card filters and chosen targets (`a29ed2c`)
**What:** effects can target cards a player chooses, or every matching card, on either side. 262 tests.
**How:**
- `CardFilter` / `Predicate` (`Filter.scala`) are matched by `Filters.scala`, which is built on the card identity functions.
- `Target.Choose` creates a `Pending.ChooseTargets`, answered one card at a time. `Target.AllMatching` applies to every match. 8-4-4-1 gives the minimum and maximum, and `canAutoPick` makes forced choices automatically.
- `fixedTargets` replaces `targetRefs` and returns targets with their owners, so a modifier now belongs to the target's owner. `permanentPower` covers both players and uses `powerBeforePermanents` for its own filters. `Target.Choose` in a permanent effect means nothing, because choices only happen while an effect resolves.
- The random games make 189 target choices, 26 of them caught halfway through a multi-pick. Nine planted bugs were caught.

### Phase 4d step 3: K.O., Rest and Return to hand by effect (`b35f91d`)
**What:** removal effects on either side. 277 tests.
**How:**
- `Effect.KO` / `Rest` / `ReturnToHand` go through the same `withTargets` / `applyTo` as `PowerMod`, so they work with chosen targets, `AllMatching` and the fixed targets.
- An effect K.O. is a real K.O., so the owner's [On K.O.] fires and the owner answers any question it asks. A rule trash (3-7-6-1-1) still isn't a K.O.
- New events `CardRested` (only when the card was active) and `ReturnedToHand` (with a snapshot).
- Removing the attacker during the Attack step ends the battle without damage (7-1-1-4). `endAttackStep` already handled it; now real effects reach it, 15 times in the random games.
- Card text for side-less targets now reads "1 Character" instead of "1 of Characters". The first test had accepted the awkward wording and was corrected.
- Seven planted bugs were caught.

### Phase 4d step 4: Leader and count conditions, "if" clauses (`d40d9b6`)
**What:** conditions on the controller's Leader and on card counts, usable on abilities, permanent effects and inside effects. 289 tests.
**How:**
- `Condition.LeaderMatches(where)` and `Condition.CountAtLeast(filter, n)` are built on the filter predicates.
- `Effect.If(conditions, effect)` is checked when reached (8-3-3, 4-10).
- `conditionMet` takes a power lookup, so conditions in permanent effects read power before permanent effects and can't loop.
- Card text puts bracket conditions in front and the others in an "If ...," clause, and continues in lower case after "Then,". An older test had locked in the capital and was corrected.
- Four planted bugs were caught. Recursion through permanent conditions isn't planted, because it would crash the test runner; dedicated tests cover it.

### Phase 4d step 5: choosing the order of simultaneous triggers (`7b4be4b`)
**What:** each player orders their own simultaneous triggers. This removes the fixed-order deviation from 4c. 297 tests.
**How:**
- The queue holds `TriggerGroup`s, one per player per batch, the turn player's first.
- When the front group has different triggers, its controller answers `Pending.OrderTriggers` with `ResolveFirst(index)`. The rest of the group stays at the front (8-6-1-1), ahead of newer triggers and the other player's group (8-6-1). Identical copies don't ask.
- The random games ask 271 times, 113 of them to the non-turn player, with up to 6 options.
- Five planted bugs were caught. "Rest of the group sent to the back" only failed once a test had the other player's group waiting, so that test was added.

### Phase 4d step 6: 4d cards in the sample deck (`1cf1ed5`)
**What:** the driver's sample deck uses every 4d feature, so choices can be played by hand. 299 tests. **This completes 4d.**
**How:**
- New card text: Lookout (count condition), Gunner (a second [When Attacking] with a chosen target, so an order question comes up), Swordsman (K.O.), Raider (Rest), First Mate (may on [On K.O.], answered by the owner), Captain (Leader condition on [On K.O.]), Admiral (Return to hand, either side).
- `SampleDeckTest`: the deck is legal, and 15 random games with it finish, accept every listed action, keep all 50 cards and reach all three kinds of decision.
- A scripted driver session played a full game, including a player returning their own character.

### Rule tables from Scala (`ea3fac7`)
**What:** the rule list and its table generator are Scala now (`optcg.docs`), checked by a test. 442 tests.
**Why:** a Python script was the only non-Scala code in the project, needed a second toolchain, and its statuses were unchecked strings.
**How:**
- `Rules.scala` holds the rows as typed data: `Rule(numbers, says, means, status, how, phases*)` with `Status` (✅ ⚠️ ⏳ ❌) and `Phase` enums, so a typo in a status or phase doesn't compile. `RegenTables.scala` has a pure `regenerate(readme): Either[String, String]` and the `regenTables` main that reads and writes the file.
- `RulesTest` checks that every rule number cited in `src/` has a row, that the README's tables match the list, that rows are well-formed, how a row's "a to b" range covers numbers, and the README markup check that used to be run by hand (no raw `<Tag>` text or single `~` outside code).
- **Found at once:** 10 rule numbers cited in 4f code had no row (2-2-6, 3-8, 4-6-2, 8-5-2, 8-5-4, 10-1-5-1 to 10-1-5-3, 10-2-3-1, 10-2-3-1-1). Each belonged to an existing row and was folded into it.
- Four planted problems were caught: a cited rule's row deleted, a row edited without regenerating, a raw `<Strike>` back in the README, a range's end excluded.
- `project.scala` now pins `optcg.driver.play` as the main class, since the project has a second `@main`.

### Phase 4f step 5: [Trigger] effects that use the card (`24f07b7`)
**What:** "Play this card" and "Activate this card's [Main] effect" as [Trigger]s. 437 tests.
**How:**
- `Effect.PlayThis` and `Effect.ActivateThisMain` in `LifeTriggers.scala` (`playTriggerCard`, `activateTriggerMain`). `Zone.NoArea` is where "Play this card" takes the card from, so the existing play-by-effect code (full board included) works unchanged.
- Two `if from == Zone.Hand` checks in `startMove` (who chooses, whether choosing none is allowed) became an exhaustive match, `isSecret`, after step 3's lesson: they were right for the new zone, but only by luck.
- The test deck has "Play this card" on a Character and a Stage and "activate this card's [Main]" on an Event; the trigger deck also has "Play this card". The random games use them 10 times, and the trigger deck reaches the full-board question from no area.
- Seven planted bugs were caught. "Played rested" survived at first, because no test checked a [Trigger]-played card enters active; a 3-7-5 check now catches it.
- The rule tables' source moved into the repo, rebuilt from the README itself after the scratchpad copy was lost; regenerating gave back the README unchanged. (It was a Python script at first; see the next entry.)

### Phase 4f step 4: life [Trigger] (`003fe37`)
**What:** a life card with [Trigger] can be revealed and activated instead of going to the hand. 428 tests.
**How:**
- `trigger: Option[Effect]` on Characters, Events and Stages, `Player.resolving`, `Pending.LifeTrigger`, the internal `Effect.TrashTriggerCard` and `Effect.ContinueDamage(n)`, the events `TriggerRevealed` and `TriggerCardTrashed`, and `engine/LifeTriggers.scala`.
- Damage is resumable: after a Yes, the remaining damage is an effect after the [Trigger] in its continuation, so it waits for any question the [Trigger] asks. Double Attack asks about the second life card only once the first [Trigger] is done.
- 8-6-2 needed no new code: the trigger queue never resolves while a decision is pending. A test checks an [On K.O.] caused by the first [Trigger] waits for the second life card.
- `LeaderDamaged` is now one event per life card, so `EventTest`'s Double Attack case changed on purpose.
- Properties: the 50-card count includes the card in no area, the life check counts `TriggerRevealed`, and a new invariant says no card is in no area unless a decision is pending.
- **Found by counting:** with [Trigger]s on five test-deck cards, the random games asked 30 to 38 [Trigger] questions but never paused damage with more to come. A third special deck, `triggerDeck` (every card has a [Trigger], every Character has Double Attack), reaches it 32 times in 10 games and checks the invariants and illegal ⇒ rejected there.
- Eleven planted bugs were caught: never asking, Banish still asking, Yes leaving the card in life too, not trashed afterwards, trashed before its effect, damage stopping after Yes, damage stopping after No, resolving for the attacker, asking the attacker, No revealing and trashing it, miscounting the remaining damage.

### Phase 4f step 3: Stages (`6197434`)
**What:** Stages can be played to the Stage area, and their text works there. 414 tests.
**How:**
- `Stage(…, abilities, permanents)`, `StageInPlay`, `Player.stage`, `CardRef.Stage(instanceId)`, `Action.PlayStage`, `GameError.NotAStage`, `GameEvent.StagePlayed(owner, id, replaced)`, and `engine/StageCards.scala`.
- Adding `CardRef.Stage` made the compiler list 22 matches; each got the rule-correct answer (no power, no keywords, no DON!!, not K.O.'d or returned, read from the Stage area for lookups and abilities).
- `cardsInPlay` now includes the Stage; `ownCards` stays the cards with power.
- **A real bug found by the property tests:** `matchingWith` decided the kind with `if ref == CardRef.Leader then Kind.Leader else Kind.Character`, so a Stage counted as a Character and was offered as a "Leader or Character" target. The invariant "modifiers only point at Leaders or Characters on the board" caught a +1000 on a Stage. It's now an exhaustive match (`kindOf`), and no other `if`/`else` or wildcard over `CardRef` was found.
- The test deck has two Stages × 2 (rest-this-Stage [Activate: Main]; [On Play], [End of Your Turn], [Once Per Turn] and a [Your Turn] permanent). In 20 random games 65 Stages are played (28 replacing one), with 132 Stage activations. The 50-card count includes the Stage area, and `candidateActions` aims attacks, DON!!, counters and selections at Stages too.
- Eleven planted bugs were caught: the old Stage vanishing, entering rested, the same id on replacement, the list ignoring the cost, the cost not paid, refresh skipping the Stage, Stage text ignored, no [On Play], a Stage counting as a Character, a Stage given DON!!, resting a Stage doing nothing.
- Not yet: effects that target Stages, and playing a Stage by effect.

### Phase 4f step 2: [Counter] Events (`fbdf5d8`)
**What:** the defender can use [Counter] Events in the Counter Step. 403 tests.
**How:**
- `Timing.Counter`, `GameError.NotACounterEvent`. `activateEvent` and `eventActions` now take the player and the timing; `battleStep` passes the defender and [Counter], `mainStep` the turn player and [Main]. `counterActions` lists [Counter] Events.
- The driver describes the acting player's Event (the defender's in a battle) with the ability for the moment.
- The test deck has five Events × 2: E3 has both [Main] and [Counter], E4 is a [Counter] with a chosen target. In 20 random games [Counter] Events are used 43 times, and 124 states have a question pending inside a Counter Step.
- `MainEventTest`'s battle case changed on purpose: in a battle `ActivateEvent` is the defender's, so a [Main]-only Event is now refused as "not a [Counter] Event" instead of "battle pending".
- Seven planted bugs were caught: paid by the turn player, the Counter Step using [Main], accepted in the Block Step, not offered, [Counter] offered in the Main Phase, any ability regardless of timing, the defender's DON!! read from the wrong player.

### Phase 4f step 1: [Main] Events and adding DON!! (`e9bd4bf`)
**What:** [Main] Events can be used, and effects can add DON!! from the DON!! deck. 394 tests.
**How:**
- `Event.abilities` with `Timing.Main`, `Action.ActivateEvent`, `GameError.NotAMainEvent`, `GameEvent.EventActivated`, and `engine/EventCards.scala`. Activating reuses the 4e cost machinery (`withCost`).
- `Effect.AddDon(count, rested, upTo)` with `donDeck` and `addDonFromDeck` in `Costs.scala`; the DON!! Phase now uses them too.
- The test deck now has 4 Events (T00 × 4, the other Characters × 3, the Events × 3, 3, 2, 2), and one Character adds an active DON!! when played. In 20 random games the Events are activated 165 times and 32 "add DON!!?" questions are asked. `candidateActions` generates `ActivateEvent`.
- Twelve planted bugs were caught: the Event not trashed, not paid for or trashed after its effect, the list ignoring the cost, any timing treated as [Main], its own cost skipped, not offered at all, a rested DON!! added as active, the DON!! deck limit ignored, "up to" never asking, asking with an empty DON!! deck, and "up to 2" adding both on one Yes.

### Phase 4e step 1: searching the deck and trashing from the top (`f348571`)
**What:** "look at 5, add 1, put the rest at the bottom in any order", following the deck rules exactly. 316 tests.
**How:**
- `LookAtTop` / `TrashFromTop` live in `DeckEffects.scala`, with new questions `Pending.Search` (answered with `Pick` / `DoneSelecting`) and `Pending.PlaceCards` (answered with `PlaceNext`).
- While placing, the deck is kept in its in-between order (`relayout`): undecided cards on top, placed ones already in their spot.
- New events `LookedAtTop`, `RevealedToHand`, `TrashedFromDeck` and `PlacedOnDeck`. The completeness property now explains deck shrinkage through searches and trashing too.
- The random games make 54 search choices and 136 order choices. Nine planted bugs were caught, including the rest going to the top instead of the bottom, the bottom order reversed, the owner never being asked, and looked-at cards leaving the deck.
- A test-setup bug was fixed along the way: a duplicate key in the random-playout deck's `Map` had silently dropped the new abilities.

### Phase 4e step 2: choosing cards from a hand or the trash (`56fc5fa`)
**What:** effects that make a player choose cards in a hand or the trash and move them. 327 tests.
**How:**
- `Effect.Move` with `Zone` / `Destination`; `ZoneEffects.scala`; a new question `Pending.ChooseCards`, answered with `Pick` / `DoneSelecting`; a new event `CardsMoved`.
- Who chooses follows the zone: the owner for a secret hand, the effect's player for the open trash. 8-4-4-2 applies to choices from a hand by a property.
- The completeness property now counts cards moved into the deck. The illegal-action generator picks up to index 20, because hands reach 10 cards in the random games.
- The random games make 72 hand or trash choices, 55 of them by the non-turn player. Seven planted bugs were caught.

### Phase 4e step 3: playing Characters by effect (`168abcb`)
**What:** "play up to 1 Character card … from your hand / trash", including the full-board rule. 339 tests.
**How:**
- `Destination.Field(rested)` turns a `Move` into a play: `playCards` / `playOne` play the chosen cards one at a time through `placeCharacter`, which got a `rested` flag.
- On a full board, `Pending.ChooseTrashToPlay` (3-7-6-1) stores its candidates, since nothing can change the board while it waits.
- Found by counting: the random games reached play-by-effect choices but never a full board. A second property test with a board-flooding "swarm" deck now reaches 116 full-board questions and checks the invariants and "illegal ⇒ rejected" there.
- Six planted bugs were caught, one of them only by the new swarm property.

### Phase 4e step 4: activation costs (`59b24f5`)
**What:** abilities with costs: rest this card, ①, DON!! −X, trash from hand (8-3-1). 354 tests.
**How:**
- `Cost` and `Ability.cost` in the model, `Costs.scala` in the engine. `Triggers.withCost` decides whether an ability with a cost activates (8-3-1-3) and wraps it as "you may: pay, then the effect" (8-3-1-4, 8-3-1-1).
- Each cost runs as an internal `Effect.Pay`, through the same continuation as everything else, so a hand cost reuses the hand choice from step 2.
- New `Pending.ReturnDon` / `Action.ReturnDon` for DON!! −X, and new events `DonRested` / `DonReturned`. The DON!! completeness property allows DON!! to go down, and a new invariant says rested DON!! in the cost area is never negative.
- The random games pay ① 45 times and return 31 DON!! (22 return questions). Seven planted bugs were caught. Two tests were fixed before the commit: one was misnamed, and one didn't check the order it claimed to.

### Phase 4e step 5: [Once Per Turn] (`6a39747`)
**What:** [Once Per Turn] abilities (10-2-13). 363 tests.
**How:**
- `Ability.oncePerTurn`, `OnceKey`, `GameState.usedOnce` (cleared in `finishTurn`), `Trigger.index`. `Pending.YesNo` remembers which ability to mark as used if the answer is Yes.
- `withCost` decides: skip if already used, skip if the cost can't be paid, ask, or mark and resolve.
- Found along the way: (1) giving triggers an index made identical abilities on one card look different, which brought back a pointless order question; an existing test caught it. (2) A new test found used abilities still being queued and offered for ordering. (3) The illegal-action generator's fixed `Pick` range ran out on a 23-card trash, so it now comes from the state.
- Six planted bugs were caught. The check at activation needed a direct test, since no current timing can reach it.

### Phase 4e step 6: [Activate: Main] (`a456593`)
**What:** [Activate: Main] abilities as a Main phase action (6-5-4-1, 10-2-2-1). 376 tests.
**How:**
- `Timing.ActivateMain`, `Action.Activate(ref, index)`, `GameError.NoSuchAbility` / `AbilityUnusable`, and `engine/Activate.scala`.
- Activating reuses the step 4 costs and the step 5 [Once Per Turn] keys: it resolves `All(costs.map(Pay) :+ effect)` straight away, with no question.
- The random-playout deck has three [Activate: Main] abilities (①, rest this card, DON!! −1), activated 115 times in 20 random games. `candidateActions` tries `Activate` on every card at positions −1 to 3.
- Ten planted bugs were caught: cost never paid, effect before cost, [Once Per Turn] never marked or never checked, cost or conditions not checked, any timing activatable, the list ignoring usability, not offered at all, and an extra "you may" question.

### Phase 4e step 7: 4e cards in the sample deck (`01deb10`)
**What:** the driver's sample deck uses every 4e feature, so they can be played by hand. 376 tests. **This completes 4e.**
**How:**
- The leader gets "[Activate: Main] [Once Per Turn] ①: Up to 1 of your Characters gains +1000 power during this turn."
- New cards: Quartermaster (search the top 5 for a Straw Hat other than itself, the rest to the bottom in any order), Shipwright (you may trash 1 card from your hand: draw 2), Doctor (play a cost-2-or-less Character from the trash rested), Sniper ([Activate: Main] [Once Per Turn] DON!! −1 and rest this: K.O. a cost-2-or-less Character), Lookout Bird ([On K.O.] trash 2 from the top).
- 18 card numbers: First Mate, Admiral, Doctor and Sniper × 2, the rest × 3, still 50 cards. Old replays don't reproduce.
- `SampleDeckTest` now requires all eight kinds of decision. In its 15 games: 91 activations, 8 searches, 28 bottom orders, 11 hand choices, 11 DON!! returns and 3 plays from the trash.
- The driver needed no change: card text, prompts and the event log already covered the new abilities.

### Phase 8 step 1: mechanics (`c68985e`)
**What:** three mechanics the first real set needs: `PlayerCant.ActivateBlocker`, `Predicate.HasKeyword` and `Predicate.Other`, with card text. Also a crash fix: a permanent `PowerPerCount` whose filter had a condition and counted the card it was on overflowed the stack. 726 tests.
**How:**
- `cantActivateBlocker` is the one check for "can't activate [Blocker]", for a ban on the card or on its player; `blockers` uses it. The condition is read in the Block Step.
- Keywords moved from `keywordsOf` to `Lookup.keywords`, so filters read them the way they read power: permanent effects included, settled by `permanentsApplied`. The plan had expected that to loop.
- `matching`, `conditionMet` and the counts take the effect's source. An instance id is only ever one card, so it's enough to recognise the source also under `Effect.By`; Leaders are told apart by owner.
- `counted` turns a permanent "for every" effect into its amount when it's applied, so reading power never counts cards. It follows the same rule as before: an effect never reads its own result.
- Fourteen planted bugs; two got through at first (`Other` in the condition of a permanent effect, and in a count taken once) and have tests now. The pool of the random games has the new mechanics, which makes the scramble test slower (14 s to 22 s); the engine itself isn't.

### `CounterUsed` event (C17) (`af4d268`)
**What:** using a Character as a counter now emits `GameEvent.CounterUsed(player, card, target, amount)`: the card is open (it goes to the trash) and `amount` is its counter as changed by effects (2-10-3, 2-10-4). The driver's log shows it, the events golden file has it, and the 7-1-3 to 7-1-3-1-1 rule row names it. 696 tests.
**How:** `playCounter` returns the event with the modifier; `Triggers` lists it among the events nothing listens for yet. Two planted bugs (no event, the printed counter instead of the changed one) were caught by `CounterTest`, `ValueTest` and the golden file.

### Phase 7 step 5: README
**What:** the Phase 7 wrap-up. The status line, the phase diagram and the plan show Phase 7 done; [The API](#the-api) section (the facade, the JSON shape, the protocol); the architecture diagram and file map show `optcg.api`; the test table lists the four new suites; C9 and C11 are fixed, C17 (no event for a counter) is new; [Beyond Phase 7](#beyond-phase-7) replaces Beyond Phase 6; a Phase 7 summary.

### Phase 7 in summary
Clients now play through one door, `optcg.api`, and never see a `GameState`. `Game` is the facade: it takes an action only from the player whose legal action it is, and only with the current `seq`, so a stale index can't pick another card. Every engine function is `private[optcg]` (C9), guarded by `BoundaryTest`. The JSON (jsoniter-scala, the project's first runtime dependency) is derived from the model's own types, with cards as their number (the largest view went from 21 KB to 5 KB) and every field written; golden files pin the format. The stdio protocol lets any language play: a pure `Protocol.handle` and a five-line loop around it. Checked end to end: a Python script played 3 games over stdio, and piping its 510 input lines into a new process gave the same 510 replies byte for byte (C11). Phase 7 added 26 tests (669 → 695).

### Phase 7 step 4: the stdio protocol (`6eaa014`)
**What:** `Request` (`Cards`, `Start`, `Act`, `Show`), `Reply` (`Cards`, `Update`, `Refused`, `Invalid`, `Error`), `Session`, `Protocol.handle`, and the `optcg.api.stdio` main. 695 tests.
**How:**
- `handle(session, line)` is pure and does everything: parse, answer, write. `serve` feeds it lines and prints the replies; an exception from `handle` is answered with `Error` and the session from before that line goes on.
- `Start` reads both deck lists through the catalog and reports every problem of both (`p1: …`, `p2: …`); `describeDeckProblem` and `describeCatalogProblem` moved to `optcg.cards` for that.
- jsoniter's messages carry a hex dump of the input; the reader is told to leave it out.
- Found while testing: a case without fields (`Show`, `EndTurn`) ignores what follows its `"type"`, while one with fields refuses an unknown field. Documented, since nothing can go wrong with it.

### Phase 7 step 3: JSON (`6eaa014`)
**What:** jsoniter-scala 2.42.2 in `project.scala` (the macros only at compile time) and `Json.scala`. 686 tests.
**How:**
- One `JsonCodecMaker.make` per root type; the hand-written parts are small: `PlainEnum` (17 enums with only plain cases, as strings), `CardRefCodec` (a string, also as a map key), cards by number (`GameJson`, read back through a lookup), `TargetedEffect` (a union type jsoniter can't derive) through the `Effect` codec, and `Definitions` for the cards in full.
- Recursive types are allowed only for what the engine writes; `Action` and `Request` don't nest, so a client can't send input that overflows the stack.
- `JsonTest` checks every view, action and event of 20 random games reads back equal, and that no object of the form `{"type":"X"}` comes from an enum with only plain cases (a forgotten `PlainEnum`): it found 13 names, all from enums that also have cases with fields, now listed by enum. A changed golden file fails the test (checked).
- Found while writing the golden events: a Character used as a counter emits no event (C17).

### Phase 7 step 2: the boundary (C9) (`6eaa014`)
**What:** every top-level function in `optcg.engine` (226) and its internal types (`Outcome`, `LoopChoices`, `Facts`, `Applied`, `Lookup`, `AbilityNow`, `ActionKind`, `Rng`, `Setup`, `loopWatch`) are `private[optcg]`; `PendingView.Open(decider, controller, source, question)` no longer carries the `Continuation`. 677 tests.
**How:** one `sed` and ten hand edits. `BoundaryTest` reads the engine's files and fails on any public top-level definition besides the client-facing types (checked with a planted `def`).

### Phase 7 step 1: the facade (`6eaa014`)
**What:** `Game`, `Accepted`, `Rejected`; the text driver plays through `Game`. 676 tests.
**How:** `Game` has a private constructor and a `private[optcg]` state. `submit` checks the `seq`, then that the action is in `legalActionsFor(state, player)`, then steps; `Broken` would mean `legalActions` and `step` disagree. `RenderTest` builds its own views from hand-made states, which can't become a `Game`.

### Review after Phase 6 (`df5c01e`, `08cfcc2`)
**What:** the whole engine, model, driver and tests read for bugs and improvements. Four bugs fixed, three improvements made, 17 tests added (652 → 669).
**Bugs:**
- A counter was offered for an attacked card that had left the field (a [Counter] Event can remove it): listed by `legalActions`, refused by `step`. `counterActions` now lists only cards in play.
- A loop no one can stop could run forever when a choice's every option led back into it: "forced" only meant "one choice". It now also means "every choice restarts the loop" (`loopChoices`), and the draw check looks at the last visit to a position, the shortest way round.
- A draw by a loop left the battle open; `endlessLoop` closes it, like any end of the game.
- An optional replacement with a cost only the hand's owner can check ("trash an Event from your hand instead") was only asked when the hand could pay, which gave the hand away. It's asked whenever the public counts allow, and the answer the hand can't pay isn't legal (C10).
- One invariant in `DeterminismTest` compared an `Expiry` with a `Duration` and so was always true.
**Improvements:**
- `InstanceId`, an opaque type for the identity of a card in play: passing a card number for it, or comparing the two, no longer compiles. `Ids` now has one hand-written instance, for that type, instead of two places to remember.
- `step` is strict: it only does what `legalActions` lists (`GameError.NotLegal` otherwise), so the list is the one source of what's legal.
- `GameState.cacheValues` (see [Speed](#speed)): about 1,500 → 10,000 steps per second in random games, off by default.
**Tests:** every legal action is accepted in every state of 16 random games (before, only the one the random player picked was tried); `IdsTest`; `CacheTest`; more invariants; a regression test per bug. Each new test was checked to fail without its fix.
**Left for later:** the loop history's size (C16), `-Werror` for missing match cases, and splitting engine-only effects from card text.

### Phase 6 step 12: README
**What:** the Phase 6 wrap-up. The status line, the phase diagram and the plan show Phase 6 done; the file map lists the new files (`Values`, `Replacements`, `EffectsOnEffects`, `Loops`, `model/Ids`, `RuleBook`) and drops names that no longer exist; the data model diagrams show the new fields and cases; the `step` diagram shows conceding, replacement effects and the loop rule; a section on the [effects added in Phase 6](#effects-added-in-phase-6); code issues C1, C5, C13, C14 and C15 marked fixed; [Beyond Phase 7](#beyond-phase-7) names the API as next; a Phase 6 summary.

### Phase 6 in summary
The engine now follows every rule of the Comprehensive Rules v1.2.1: all 217 rows of the rule list are ✅ (210) or ➖ (7), from 33 ❌ and 4 ⚠️ when the phase started. Eleven steps added, in dependency order: conceding and the small rules; identity from card text; keywords, "can't" and durations from effects; new timings and delayed effects; active, rested and DON!! effects; changed values and the permanent effect order; effect damage and Life effects; choices and both players acting; replacement effects; effects on effects; infinite loops. Each mechanism has one place every rule goes through (listed under [Effects added in Phase 6](#effects-added-in-phase-6)): `Values.scala` for every changeable value, `happen` for every K.O. and return, `abilityNow` for every activation, `positionOf` and `loopAllowed` for loops. Hidden information stayed protected throughout: `ViewScrambleTest` caught one leak during the phase (the first loop check compared full states, hidden cards included), fixed by comparing positions as the deciding player sees them. Every step added original example cards to the test decks, so the random games use each new effect. Phase 6 added 137 tests (515 → 652). Of 134 planted bugs, every one was caught: 13 only after a test written because the bug got through at first, and two loop bugs by making the suite hang rather than fail, so that test now runs with a time limit.

### Phase 6 step 11: infinite loops (`aec175a`)
**What:** 11-1 to 11-1-1-3. Every rule row is now ✅ or ➖ (210 and 7): none ❌ or ⚠️. 652 tests.
**How:**
- "Exactly the same state" (11-1-1-2) ignores instance ids: a replayed card is a new card (3-1-6) with a new id, but the same card. `positionOf` renames ids in order of first appearance and leaves out the id counter. Ids live only in `CardRef` and `InPlay.instanceId` (`ChooseTrashToPlay` now holds `CardRef`s too).
- `model/Ids.scala` finds and renames them in every type by derivation: `Mirror`, the compiler's description of a case class's fields or an enum's cases, builds the instance for each type from its shape, so a new `Effect` or `Question` case is covered without touching it. Card text is skipped (it never names a card in play), and `project.scala` raises the inline limit, since `Effect` has more cases than the default 32.
- Each decision this turn is kept (`GameState.loops`): where it was made, where it led, and whether it was forced. From a position seen before, a choice that leads where it led before isn't legal (`loopAllowed`, `GameError.RestartsLoop`) unless every choice does. Each player stops a loop at their own decisions: the fewer of the two (11-1-1-3).
- Back at a position with only forced decisions since, the loop goes round forever: a draw (11-1-1-1, `GameEvent.InfiniteLoop`). The same inside one step, where auto effects keep causing each other with no decision (a Character that K.O.s itself on play and comes back on K.O. used to hang the engine).
- The restart check compares positions as the deciding player sees them (`sightFor`, the view without `legal`), with a cheap glance at visible counts first: `ViewScrambleTest` caught the first version, which compared full states and so let hidden cards change what was legal.
- In 20 random games a restart was left out 6 times (T12 can rest itself and set itself active again). Of eleven planted bugs, nine failed tests and two made the suite hang; the no-decision test now runs with a time limit, so a missed loop fails instead.

### Phase 6 step 10: effects on effects (`3177640`)
**What:** effects that make other effects invalid, add or replace their costs and conditions, and a [Counter] activated by an effect. 8-2 to 8-2-4, 8-3-1-2, 8-3-1-7, 8-3-2-2, 8-1-3-3-3 and 10-2-4-1-1/2 are ✅; only 11-1 (infinite loops) is ❌ and no row is ⚠️. 644 tests.
**How:**
- One function reads what other effects do to a card's own effects (`effectChanges`), and one applies it to an ability (`abilityNow`). Every activation goes through it: auto effects when queued and again when they activate, [Activate: Main] in the legal actions and when used, and [On K.O.], with what was true on the field (kept in `CharacterKOd` when the card leaves).
- `Effect.Negate` and `PermanentEffect.Negate` invalidate all of a card's effects or one timing's. A negated card's abilities don't activate (no choice, no cost), its permanent effects don't apply, and its printed keywords are gone; a keyword it gains after the negation stays (8-2-4). What already resolved stays (8-2-3), the card isn't "no base effect" (8-2-2), and its "under the rules" text (deck rules, extra names, types and attributes) works as always (8-1-3-3-3).
- `ExtraCost`, `ExtraCondition` and `CostInstead` act on one timing of the targeted cards: added costs are paid after the printed one, added conditions must hold too, both read as the ability's player's. With a cost that may be paid another way, the player chooses among the ways they can pay (`payWith`); "Yes" and each way are only offered if the hand can pay, while the question is still asked (C10).
- `Effect.ActivateThisCounter` works like "activate this card's [Main]"; each activates only its own timing (10-2-4-1-2).
- Readings: negation also removes printed keywords; keywords another card's permanent effect gives stay; only cards in play are affected (not an Event used from the hand or a Life card's [Trigger]).
- In 20 random games: 13 negations, 61 choices of how to pay, 4 [Counter]s activated by a [Trigger]. Seventeen planted bugs were caught, seven only after tests that reach each check on its own: an effect is checked both when queued and when it activates, so breaking one check alone was hidden.

### Phase 6 step 9: replacement effects (`407db28`)
**What:** "if this Character would be K.O.'d / removed from the field by your opponent's effect, you may … instead". 8-1-3-4 to 8-1-3-4-7 and 8-4-5 are ✅ (4 ❌ left, for steps 10 and 11). 624 tests.
**How:**
- A replacement is a permanent effect, `PermanentEffect.Replace(Replacement(when, instead, optional))`: `when` is a K.O. (any, in battle, by an effect, by the opponent's effect) or a removal by the opponent's effect; `instead` pays a cost or sends the card somewhere else.
- Every K.O. (in battle or by an effect) and every return to hand by an effect goes through one function, `happen` in the new `Replacements.scala`, before it takes effect. A "can't be K.O.'d" is checked there first: it isn't a replacement, the K.O. simply doesn't happen.
- Only replacements that can be carried out are offered (8-1-3-4-5); the affected card's own first, then the turn player's, then the other player's, a player with several choosing which (8-1-3-4-2). "You may" can be declined, a mandatory one can't; one applied or declined isn't offered again for the same event (8-1-3-4-1, 8-1-3-4-3).
- What happens instead is the replacing card's effect (8-1-3-4-7). "Return it to the hand instead" is a new removal, which other replacements may replace in turn (8-1-3-4-6). An effect that K.O.s several cards does them one at a time, so a replacement can ask in the middle and the rest follows (8-1-3-4-4).
- A card K.O.'d into the hand or deck instead is still K.O.'d, but its [On K.O.] doesn't activate (8-4-5): a new event, `MovedFromField`. One that still lands in the trash is an ordinary K.O.
- Only K.O.s and removals are covered: "would be trashed" or "would take damage" would each be a new `Situation` and one more place in `happen`.
- In 20 random games: 13 replacement questions, 5 cards K.O.'d into the deck. Eleven planted bugs were caught, three only after tests for several mandatory replacements, the cost paid by the right card, and removals by your own effect.

### Phase 6 step 8: choices and both players acting (`93025a4`)
**What:** "choose one", "your opponent chooses one", "choose a number", "choose a player", and effects both players carry out. 1-3-5 and 1-3-10 are ✅ (5 ❌ left, the heavy ones). 612 tests.
**How:**
- One kind of choice, `Effect.ChooseOne(chooser, options)`: the controller or the opponent picks one of the options, which then resolves as the controller's, before the rest of the effect. One question (`Question.ChooseOption`) and one answer (`Action.ChooseOption`); the options are card text, open to both.
- Effects are data, so a choice of number can't hold a function. `Choose.number(from, to)(n => effect)` builds one option per whole number from 0 up instead (1-3-5) when the card is defined; `Choose.one` and `Choose.player` are the other two forms.
- `Effect.By(whose, effect)` carries an effect out as a player; for "each player" the turn player first, whoever controls it (1-3-10), so "each player trashes 1 card from their hand" asks the turn player first (1-3-4).
- In 20 random games: 14 number choices and 57 option choices, 41 of them made by the other player. Six planted bugs were caught, one ("the controller first, not the turn player") only after a test where the two differ.

### Phase 6 step 7: effect damage and Life effects (`7f9255e`)
**What:** damage dealt by effects, cards moved in and out of Life, face-up Life cards and looking at Life. 4-6-1, 3-10-2-1 and 3-10-3 are ✅ (6 ❌ left). 604 tests.
**How:**
- `Effect.DealDamage(whose, n)` goes through `takeLife` as battle damage does, so every Life card asks and a [Trigger] can activate (4-6-2, 4-6-3); a Leader at 0 Life loses (9-2-1-1).
- A latent bug found on the way: when an effect paused for a question the other player answers, the rest of the effect was appended to that player's continuation, so "deal 1 damage, then draw 1 card" would have had the damaged player draw. `Continuation.andThen` now keeps the rest of another controller's (or another card's) effect as its own `Effect.Resume`, so it still resolves as theirs, with "this card" still its card.
- Life cards are `InLife(card, faceUp)`. A face-up one is open in every view (`SideView.life` is top first, `Some` for face-up), and damage takes it like any other. The scramble test only mixes face-down Life cards.
- `Effect.Move` gained the top of Life and of the deck as sources (`Zone.Life`, `Zone.DeckTop`: the top cards, no choice, "up to" asks per card) and the top of Life as a destination (`Destination.LifeTop(faceUp)`), so one effect covers "add the top Life card to your hand", "trash the top card of your opponent's Life", "add the top card of your deck to your Life face-up" and a card from the hand onto Life. Moving between secret areas names the cards in `CardsMoved` (11-2-1). Destinations are placed by one shared `placeMoved`.
- `Effect.LookAtLife(whose, n)`: the effect's player places each card looked at at the top or bottom (`Question.ArrangeLife`, `Action.PlaceLife`); the cards stay in the Life area meanwhile (11-3-2) and keep their side (3-10-3); the other player only sees how many (`SecretQuestion.ArrangeLife`).
- In 20 random games: 15 damage questions outside a battle, 466 states with face-up Life, 36 Life arrangements, 7 Life cards trashed. Eleven planted bugs were caught, the misplaced rest of an effect among them. The Life type change reached 86 test lines; `withLife` and `lifeCards` keep them short.

### Phase 6 step 6: changed values and the permanent effect order (`5dd00b6`)
**What:** effects that change cost, counters, the Life value and "base" values, « Set Power to 0 », power per count, and permanent effects worked out in the order of 8-1-3-3-5. Nine more rows are ✅ (8 ❌ left). 592 tests.
**How:**
- A new `Values.scala` is the one place a card's values are read. A `Lookup` gives a card in play its power, cost, base power and base cost (printed, DON!! given, modifiers, permanent effects); it replaces the power-only `PowerLookup`. One predicate check, `holds(card, facts, pred)`, serves every card anywhere, given its values there: current ones in play (`predicateHolds`), its current cost in the hand (`handCardHolds`), printed ones in the deck, the trash and deck construction (`cardHolds`).
- Permanent effects (`permanentsApplied`): the turn player's first, then the other player's, each reading the others' results, repeated until nothing changes (8-1-3-3-5). This replaces the old simplification, where a permanent effect's filter ignored permanent effects. One reading of mine, stated in the code and the rule row: an effect never reads its own result. Read literally, step III never ends for "your Characters with 3000 power or less get +1000", which would stop applying as soon as it applied, and start again.
- Cost (2-7-6): `Effect.CostMod` and `PermanentEffect.Cost` on cards in play; `PermanentEffect.HandCost` in the hand, used to pay, by the legal actions and by hand filters. Every change is added first, a negative sum included, and only the result is at least 0 (1-3-6-2, 1-3-6-2-1).
- "Base" (4-9): `Effect.SetBasePower`, `SetBaseCost` and their permanent forms; with several, the highest (4-9-2-1, 4-9-2-2). `Predicate.BasePowerAtMost`, `BaseCostAtMost`.
- `Effect.SetPowerToZero` (4-12): lowers power by what it is when applied, nothing at 0 or below. `Effect.PowerPerCount` and `PermanentEffect.PowerPerCount` over a `Count` (hand, Life, trash, DON!!, cards in play): counted once for a one-shot effect, continuously as a permanent one.
- Counters (2-10-3, 2-10-4): `CounterBonus` and `ExtraCounter`; `counterOf` takes the highest, and the Counter Step uses it. The Life value (2-9-4): `PermanentEffect.LifeValue`, used when Life is placed.
- Views show the current cost of cards in play, and the hand's current costs and counters to its owner only; the driver marks changed hand cards "(now cost 2)".
- In 20 random games: 389 cost changes, 483 big power drops, 2,660 cheaper hand cards, 511 changed counters. Thirteen planted bugs were caught (one, "a single pass", only once planted in a form that compiles). The suite still runs in about 9 seconds.

### Phase 6 step 5: active, rested and DON!! effects (`c0bf00a`)
**What:** effects that set cards or DON!! active, rest the opponent's DON!!, give DON!! from the cost area, and keep a card rested through its next Refresh Phase. 1-3-8 is ✅. 578 tests.
**How:**
- `Effect.SetActive(target)` (a card already active stays as it is, 1-3-2-1); `Effect.GiveDon(target, n, upTo)`, which gives rested DON!! from the cost area, never more than there are and never to a Stage, one target at a time through the internal `GiveDonTo`; `Effect.SetDonActive(n, upTo)`; `Effect.RestDon(whose, n, upTo)`. Events: `CardSetActive`, `DonGiven`, `DonSetActive` (resting reuses `DonRested`).
- "Won't become active in your next Refresh Phase" is `Restriction.BecomeActive` with the new `Duration.ThroughYourNextTurn`; `finishRefresh` leaves such a card rested (1-3-3).
- 1-3-8 (resting beats setting active): effects apply one at a time in their order (1-3-7), so the two only meet in the Refresh Phase, where the prohibition wins.
- Every "up to N, one at a time" now goes through `upToOneAtATime`: a "you may" per item, nothing asked once none are left. Drawing, adding DON!!, giving DON!!, setting DON!! active and resting DON!! share it.
- The test deck uses all of it: in 20 random games, 24 DON!! gifts, 76 cards set active, 9 DON!! set active, 20 of the opponent's DON!! rested, 515 states with T07 kept rested. Eleven planted bugs were caught, two only after adding the checks they showed were missing (giving more DON!! than are rested without "up to", reporting a card set active that already was).

### Phase 6 steps 1 to 4, with R8 and R9 (`ec5bd26`)
**What:** the two open rule deviations fixed, and the first four steps of the [Phase 6 plan](#phase-6-plan-every-rule): 19 ❌ and ⚠️ rows became ✅ (15 ❌ left). 570 tests.

**R9, a cost that falls short (8-3-1-3-1):** costs run as one internal effect, `Effect.WithCost(costs, effect)`, which checks each cost just before paying it. One that falls short is paid as far as possible, so are the costs after it, and the effect doesn't happen. `payCost` never asks for more than there is, so the question that couldn't be answered is gone.

**R8, leaving in the Block Step (7-1-2-3):** a block goes through `BattleStep.EndOfBlock`; once its [On Block] effects resolve, the battle ends there if the attacker or the target left, with no Counter Step. One `bothStillThere` check serves the Attack and the Block Step.

**Step 1, small rules:** `Action.Concede(player)` at any moment, from either player (1-2-3, 1-2-4): `legalActions` lists it for the acting player and `legalActionsFor` for the other, so every view has it. Effects that win or lose (1-2-5). "Multicolor", "no base effect" and card numbers in card text (2-3-6, 2-8-5, 2-14-3). `Kind.Stage`, so filters and targets can pick a Stage (2-2-6): rest and return to hand work on it, K.O. and power changes don't. Shuffling a deck by an effect, through the seed (3-2-4). "Draw up to X", with a "you may" before each card (4-5-4). Tests compare `choices(s)`, the legal actions without conceding, and random players never concede. A planted bug showed `concede` duplicated what the end of the game already does (dropping the question and the queue); the copy is gone.

**Step 2, identity from card text (2-1-3, 2-4-4, 2-5-7):** `IdentityText` (`AlsoNamed`, `AlsoType`, `AlsoAttribute`) on every card kind. Every name, type and attribute check goes through `namesOf`, `typesOf` or `attributesOf`, so filters, conditions and deck construction all see it. Events and Stages never get attributes (2-5-5).

**Step 3, keywords, "can't" and durations from effects (1-3-3, 4-7-2, 6-2-1):** a `Modifier` is now a `Change` (power, a gained keyword, or a "can't": attack, block, be K.O.'d in battle or by effects) with an `Expiry`. Card text keeps relative durations, two of them new ("until the start of your next turn", "until the end of your opponent's next turn"); `expiryOf` fixes them when the effect applies, so "next turn" never means the current one. Every keyword check goes through `keywordsOf` and every "can't" through `cant`; both include permanent effects (`PermanentEffect.Gains`, `PermanentEffect.Cant`), found by one `permanentsOn` that power uses too. "Can't play …" is a `PlayerRestriction`, checked in `payFromHand`, the one place that validates playing from the hand. `Status` and `InPlay.statuses` are gone (C7). Views show current keywords and the restrictions.

**Step 4, new timings (6-2-2, 6-5-1, 7-1-5-2, 5-2-1-5-1, 5-2-1-5-2):** the Refresh Phase pauses for "at the start of your / your opponent's turn" effects, then does 6-2-3 and 6-2-4. Entering the Main Phase emits `MainPhaseStarted` (6-5-1). A battle ends through `closeBattle`: `BattleEnded` activates the end-of-battle effects of the cards that battled while "during this battle" effects still apply, then `endBattle`; battles cut short end the same way. Delayed effects (`Effect.Later`, "…then, at the end of this battle / turn, …") wait in `GameState.delayed`. "At the start of the game" Leader effects resolve after the turn order is chosen, the chooser's first; a deck they changed is shuffled, then hands are dealt (the view blanks the decks kept for that check). An open question now comes before setup, so one asked then is answered instead of refused. 8-4-5 (move timings only into open areas) is ⚠️ until replacement effects (step 9).

**Also fixed:** `lowerFirst` turned "K.O." into "k.O." in card text; the illegal-action check tried trigger orders up to 7 only, and a game had 8 (now sized from the state).

**Checks:** 54 planted bugs across R8, R9 and steps 1–4 were caught (one only after removing the duplicate above; two were planted wrong first and caught once planted correctly). In 20 random games the test deck now rests and returns Stages, draws "up to", shuffles, gains keywords (over 1,000 states), refuses plays from the hand (386 times), pauses at the start of turns (45) and ends 609 battles through the new step.

### Rule cross-check (`bd06a1a`)
**What:** every numbered rule of the official rules was checked against the engine. The rules PDF was downloaded again and is still v1.2.1 (last updated 8/28/2026). Now each of the 481 numbered rules is in exactly one row of the rule list, and a test keeps it that way.
**How:**
- The 224 rules without a row were each read against the code. Headings and sub-rules of existing rows were folded into those rows (54 rows widened); 61 new rows. A new mark, ➖, is for rules with nothing to implement: copyright, rarity, block symbol and illustration (2-12 to 2-17), explanatory notes (2-8-4), the color hexagon, returning cards after the game (4-2-2), the word "remove" (4-11), definitions (8-1) and section headings.
- New ❌ rows: conceding (1-2-3, 1-2-4), effects that win or lose (1-2-5), negative costs (1-3-6-2), "rest" and "set active" at once (1-3-8), both players acting at once (1-3-10), "multicolor", "no base effect" and card numbers in text (2-3-6, 2-8-5, 2-14-3), "cannot be played" (4-7-2), "At the start of the game" (5-2-1-5-1, 5-2-1-5-2). New ⚠️ rows: prohibitions (1-3-3, nothing sets them yet), choosing a number (1-3-5), "under the rules" effects (8-1-3-3-3), and a cost failing while being paid (8-3-1-3-1), which turned up a real bug, R9.
- `RuleBook.scala` lists the rulebook's 481 rule numbers. `RulesTest` checks that every one is covered, that no row names a number the rulebook lacks, that no rule is in two rows, and that ➖ rows stay out of the phase tables. A new rules version means replacing that list; the test then names every new rule.
- 217 rows: 171 ✅, 6 ⚠️, 33 ❌, 7 ➖. Four planted rule-list mistakes were caught (a rule left out, a made-up number, a rule in two rows, a ➖ row in a phase table). 515 tests.

### Phase 5 step 6: README
**What:** the Phase 5 wrap-up. C10 is fixed; a [Per-player views](#per-player-views) section; the view types in the data model; the architecture diagram, file map, legal actions and the driver loop diagram (which still showed a fixed seed and one built-in deck) brought up to date; Phase 5 marked done in the status line and the plan; a Phase 5 summary.

### Phase 5 in summary
Each player now gets a view of the game with only what the rules let them see: open areas in full, hands only for their owner, decks and life counted, and a question's secret cards only for the player answering it (C10). The engine also stopped giving secret cards away through *whether* it asks: every life card asks, not just one with a [Trigger] (step 1, the user's call: a player may look at any card), and a search, placing cards, choosing from a hand and a cost the hand can't pay are asked whenever the area has cards (step 3b, found while building step 3). `ViewScrambleTest` guards all of it by scrambling everything a player can't see in every state of 50 random games. The text driver only shows views, with a pass screen between players. Two choices keep new things honest: `viewFor` takes the state apart field by field, and one exhaustive match decides what each question hides, so neither a new field nor a new question compiles until someone decides what players may see. Phase 5 added 35 tests (478 → 513). 47 planted bugs were caught, one only after the driver's choice of view moved into a tested function (`screenFor`). The rule list has 156 rules: 131 ✅, 2 ⚠️, 23 ❌.

### Phase 5 step 5: the driver shows views (`53785a1`)
**What:** the text driver works only from views, so it can't show a player anything the rules hide from them. 513 tests.
**How:**
- `Render` takes a `PlayerView`, never a `GameState`. A question the viewer answers reads as before ("DECISION for P1: …"); a secret one reads as who is doing what, without the cards ("WAITING: P1 is looking at the top 3 cards of their deck", "WAITING: P2 is taking a life card"). The stats line has "Hand N"; the attacker sees the Damage Step while the defender takes a life card.
- `SideView.power`: the current power of the Leader and each Character, as the engine calculates it. A GUI or AI shouldn't re-implement power; it only depends on open things, which the scramble test now checks too.
- `trait CardsInPlay` (Leader, board, Stage) is shared by `Player` and `SideView`, so `findInPlay`, `allInPlay`, `showRef` and `abilitiesIn` look a card up by its `CardRef` the same way in the engine and in a view.
- Hot seat: `screenFor(state)` is the one place that picks whose view is on screen (the player who acts now). When that changes, a pass screen scrolls the last screen away and waits for Enter, then the new player sees the last step's events again.
- Six planted bugs were caught. One (the driver showing the turn player's view) got through at first, because the interactive loop has no tests; moving that choice into `screenFor`, which `RenderTest` uses too, and a test for the defender's screen caught it.

### Phase 5 step 4: the scramble test (`f1bf621`)
**What:** the main guard for views. In every state of 50 random games (20 with the test deck, 30 with the sample deck, about 12,000 states), for both players, everything that player can't see is scrambled, and their view must stay exactly the same, `legal` included. So a leak in `viewFor`, or in `legalActions` depending on hidden cards, fails it. 507 tests.
**How:**
- Scrambled: the opponent's hand, deck and Life mixed together with their sizes kept; the viewer's own deck and Life; the seed; and the secret cards inside a question the opponent is answering (the cards looked at, the cards being placed, the hand and the choice so far, the life card, the cards still to play). That last part isn't in the plan, but without it a leak inside a question would go unnoticed: those cards live in the question, not in the zones.
- What's hidden is written in the test on its own, from the rules, not taken from `viewFor` or `secretPart`, so the two check each other. The test also checks that over 90% of the scrambles change the state.
- The random games reach four of the five secret questions. A full-board play from the hand never comes up (no card in either deck plays from the hand), so a built state covers it.
- `Playout`/`randomPlayout` moved from `DeterminismTest` into `EngineSuite` (a suite extending `DeterminismTest` would run its tests twice), and so did the sample deck loader (`sampleDeck`, used by `SampleDeckTest` too).
- Eleven planted leaks were all caught by the scramble test by itself: seven questions shown in full or giving away how many cards match, the opponent's hand, your own Life, `legal` for the waiting player, and one in the engine (attack options depending on the opponent's hand).

### Phase 5 steps 3 and 3b: views of questions, no skips on secret cards (`15282bf`)
**What:** a pending question is open to the player who answers it, and to the other player only when it holds no secret cards (step 3). And the engine no longer skips a question because of cards the other player can't see, since whether it paused would tell them (step 3b, added after step 3 found the skips). 504 tests.
**How (step 3):**
- `PlayerView.pending` is a `PendingView`: `Open(pending)`, or `Secret(decider, what)` for the other player. `SecretQuestion` holds only counts: a search (how many looked at, 11-3-1), placing cards (how many, where to, 3-1-8), choosing from a hand (its size, 3-4-3), a life card (the damage still to come), a full-board play from the hand (the card being played is open, how many are still to play). Not even the minimum and maximum: the maximum is capped at how many cards match.
- One exhaustive match (`secretPart`) decides it for every `Question`: target choices, "you may", trigger order, DON!! −X and the trash are open to both. 3-1-5, 3-1-8 and 11-3-1 are ✅ now.
**How (step 3b):**
- From a secret area the engine skips a question only on public counts (an empty hand, an empty deck). A search is asked whenever cards were looked at, with only "Done" if none match; placing is asked while 2 or more cards are left, identical ones too (`orderMatters` is gone); a choice from the hand is asked whenever it has cards and never made for the player (the trash still decides a one-answer choice by itself); a trash-from-hand cost is always asked.
- `canPay` is split into `canPayByCounts` (both players can check it) and `enoughInHand` (only the owner). A "you may [cost]" is skipped only when the counts rule it out; when only the hand's cards stop it, it's asked with "No" only (`canSayYes`; "Yes" is rejected with `CantPayCost`). So `pendingActions` takes the state now.
- The guard tests compare the other player's view: the same for a search with or without a match, identical or different cards being placed, a hand with no match, one, or matching copies, and a cost the hand can or can't pay.
- Planted bugs: 10 in step 3 (everything open, the secret shown to the decider, each question open or wrongly secret, a search revealing how many match) and 9 in 3b (each former skip brought back), all caught.

### Phase 5 step 2: views of the zones (`a41ccc8`)
**What:** `viewFor(state, viewer)` gives one player's view of the game: the open areas in full, hand, deck and Life only where the rules allow (3-1-4, 3-1-5, 3-2-2, 3-4-2, 3-4-3, 3-10-2). Questions follow in step 3. 490 tests.
**How:**
- `Cards` is a zone as one player sees it: `Shown(cards)` or `Hidden(count)`. Your own hand is shown; the opponent's hand and both decks and Life, your own too, are hidden. `SideView` is one player's side; `PlayerView` has `players` in the same shape as `GameState`, the open game facts, and `legal`: the viewer's legal actions, empty when it isn't their move.
- Two fields beyond the plan's sketch, both open to both players: `pregame` (who chooses the turn order, whose mulligan it is) and `usedOnce` ([Once Per Turn] uses this turn, the opponent's included).
- `viewFor` takes `GameState` and `Player` apart field by field (`val Player(leader, hand, deck, …) = p`), so a new field doesn't compile until someone decides whether players may see it. The seed and the instance-id counter are left out, each with a comment saying why.
- The view types are in `optcg.engine`, not `optcg.model`: `legal` holds `Action`s, and the model doesn't depend on the engine.
- The rule list gained 3-1-4, 3-4-2/3-4-3 and 3-10-2 now rather than in step 6, since `RulesTest` wants a row for every cited rule; 3-1-5 stays ⚠️ until questions are hidden. A "Rules in Phase 5" table is in the plan. 156 rules.
- Six planted bugs were caught: the opponent's hand shown, the hand shown to the turn player instead of the viewer, your own deck shown, Life counted wrong, `legal` for both players, the trash left out.

### Phase 5 step 1: every life card asks (`1dc8838`)
**What:** damage now asks the damaged player about every life card, not only one with a [Trigger]. Before, the pause alone told the other player "that card has a [Trigger]", and over a game, maybe that the deck has none. 481 tests.
**How:**
- `Question.LifeTrigger(card, effect, remaining)` became `Question.LifeCard(card, remaining)`; the [Trigger] is read from the card, so it isn't stored twice. "Yes" (reveal and activate) is legal only for a card with a [Trigger], and `step` rejects it otherwise (`GameError.NoTrigger`); "No" (add to hand) always. [Banish] still trashes without asking (10-1-3-1).
- The driver says "your life card X goes to your hand" with the one answer "Add X to your hand".
- 20 tests that hit a Leader now answer the question, with `TakeLife` (`Action.No`) and `takeAllLife` from `EngineSuite`. The random games take other paths now, so `SampleDeckTest` plays 30 games instead of 20 to still reach every kind of decision.
- Five planted bugs were caught: only [Trigger] cards asking (the old way), "Yes" offered without a [Trigger], such a "Yes" taken as "No", [Banish] asking, the remaining damage forgotten.

### Phase 4g step 6: README
**What:** the 4g wrap-up. 4g and Phase 4 are marked done in the status line, the phase table and the plan; a 4g summary; where to look for what comes next.

### Phase 4g in summary
Cards and decks come from data now. Every card is a Scala value in a set (`CardSet`), collected into a `Catalog` that only `Catalog.from` builds, so a card is checked when compiling and only cards in the catalog exist. Decks are text in the first simulator's format (`4xOP12-108` per line, art suffixes like `_p1` dropped, the Leader found by kind), read through the catalog with line-numbered errors, and the driver plays the decks given on its command line. Cards can carry deck-construction text (5-1-2-4). [Rush: Character] completes chapter 10: every keyword effect and keyword is implemented. The rule list now records every mechanic the rules define that the engine can't do yet (23 ❌ rows), and card effects with no rule number are listed beside it. 4g added 34 tests (444 → 478). 26 planted bugs were caught, one only after a new test (a Leader's exclusion with two conditions). `RulesTest` caught card numbers read as rule citations and, once, a raw `<…>` in this README that had already been committed (it was fixed in the same commit).

### Phase 4g step 5: the gap list (`44c7c85`)
**What:** the rule list now records every mechanic the rules define that the engine can't do yet. 154 rules: 126 ✅, 5 ⚠️, 23 ❌.
**How:**
- Every numbered rule of v1.2.1 (481) was compared with the rule list, and each one no row covered was read. Headings and definitions stay unlisted. Rules already implemented but unnamed were folded into their rows (8-3-2-3 to 8-3-2-5, 8-4-1-2 to 8-4-1-5, 10-2-17-2, 3-6-3).
- 19 new ❌ rows, among them: names, types or attributes from card text (2-1-3, 2-4-4, 2-5-7), targeting a Stage in play (2-2-6-1), cost, Life and counter changes (2-7-6, 2-9-4, 2-10-3), shuffling by an effect (3-2-4), face-up Life (3-10-2-1), "draw up to X" (4-5-4), effect damage (4-6-1), "base" values (4-9), « Set Power to 0 » (4-12), "at the start of the Main Phase" (6-5-1), "at the end of the battle" (7-1-5-2), valid/invalid effects (8-2), added or replaced costs and conditions (8-3-1-2, 8-3-1-7, 8-3-2-2), move timings (8-4-5) and [Counter] activated by an effect (10-2-4-1-2). The replacement-effect and infinite-loop rows now cover all their sub-rules.
- Card effects with no rule number (giving a keyword, "can't" effects with a duration, giving or changing DON!! by effect, power per count) are listed under [Card effects not supported yet](#card-effects-not-supported-yet).
- Every number in the rule list was checked to exist in the rulebook; the list now covers 254 of 481 numbered rules.

### [Rush: Character] (`db2f204`)
**What:** the last keyword of chapter 10 (10-1-6-1): a Character with [Rush: Character] may attack the turn it's played, but only the opponent's rested Characters, never the Leader. With it, every keyword effect (10-1) and keyword (10-2) of the rules is implemented. 478 tests.
**How:**
- `Keyword.RushCharacter`. `attackers` lets a just-played Character attack if it has [Rush] or [Rush: Character]; `targetsFor(attacker)` is the one place that says what an attacker may attack (only Characters for a card attacking the turn it's played without [Rush]), and both the attack list and `attackWith` use it. The first-turn rule (6-5-6-1) still applies; [Rush] wins on a card with both.
- One test-deck card has it: 20 random games offer such an attack in 11 states and make 3, and the illegal-action check confirms attacking the Leader with it is rejected there.
- The rule list gained the rows for rules that were implemented but not listed: 3-7-4 (a played card can't attack that turn), 10-2-10 (DON!! −X), 10-2-14 ("Trash"). 135 rules.
- Five planted bugs were caught: unable to attack at all, allowed to hit the Leader, [Rush] losing on a card with both, the restriction lasting past its turn, the attack check ignoring it.

### Phase 4g step 4: deck-construction text (`5b29077`)
**What:** cards can change the deck rules (5-1-2-4, 5-1-2-4-1). 472 tests.
**How:**
- `DeckRule` on every card (`deckRules`): `CopyLimit(max)` ("you may have up to N copies, or any number, of this card in your deck") replaces the 4-copy limit for that card; `CantInclude(where)` on a Leader ("your deck can't include" the cards matching all of its conditions) excludes cards. `deckErrors` reads them through `copyLimit` and `excludedBy`: `TooManyCopies` now carries the card's limit, and an excluded card is `NotAllowed`, once per card number. Card text prints them as "Under the rules of this game, …"; the driver has a message for each.
- The example card R-19 Swabbie allows any number of copies; the sample deck runs six, and six staples went from 3 copies to 2.
- `SampleDeckTest` plays 20 games instead of 15: with the reshuffled deck, 15 games never reached the rarest decision (a full board while playing by effect).
- Five planted bugs were caught. One (one matching condition being enough to exclude a card) only after a new test with two conditions: every exclusion test had used a single one.

### Phase 4g step 3: the driver plays decks from files (`0141e9a`)
**What:** `scala-cli run . -- [seed] [deck] [deck]`. 466 tests.
**How:**
- `DeckFiles.scala`: a number is the seed (in any position); one deck file is used by both players, two are P1's then P2's, none means `decks/sample-red.txt`. Each file goes through `DeckList.load` with the catalog. Any problem stops the game before it starts, listing every error per file with a readable message (the deck rules cite their numbers). The replay line names both deck files as well as the seed, since a seed alone no longer reproduces a game.
- `SampleDecks.scala` is gone: `decks/sample-red.txt` is the only sample deck, and the sample-deck tests load it the way the driver does.
- The real driver was run with no arguments, a seed and two files, a broken file and too many arguments; a full game with the same random input plays exactly as before.
- Four planted bugs were caught: P2 always getting the sample deck, errors without their file, three deck files accepted, P1 and P2 swapped.

### Phase 4g step 2: deck lists (`0afa8e0`)
**What:** deck lists in the first simulator's text format, read through the catalog. 460 tests.
**How:**
- `DeckList.parse(text, catalog)`: one `countxCARDNUMBER` per line, leniently (blank lines, Windows line endings, spaces around `x`, `X`, lowercase numbers). Art suffixes (`_p1`, `_p2`, anything after `_`) are dropped and the same number on several lines adds up. The Leader is the one card the catalog says is a Leader, listed once. Every problem is reported at once with its line number: a malformed line, an unknown card, no Leader (not on top of an unknown card, which might be it), several Leaders, a Leader count other than 1.
- `DeckList.load` then runs the deck construction checks; both kinds of errors come back as one `List[DeckListError | DeckError]` (a union type). `DeckList.write` writes the same format back, Leader first, in first-appearance order.
- `decks/sample-red.txt` is the sample deck, written by `write`; a test checks it parses back to exactly the driver's sample deck.
- The tests use a real simulator export verbatim, over a catalog of placeholder cards with those numbers: it parses to the Leader and 50 cards, passes the deck checks, and `write` gives back the same text.
- Seven planted bugs were caught: the art suffix kept, counts ignored, a count of 0 accepted, the Leader count unchecked, a missing Leader reported on top of an unknown card, case-sensitive numbers, `write` sorting the cards.

### Phase 4g step 1: the card catalog (`807281f`)
**What:** a compile-checked catalog of every known card, found by card number. 451 tests.
**How:**
- `optcg.cards`: `CardSet(code, name, cards)`; `Catalog`, which only `Catalog.from(sets)` builds, like `ValidDeck`. It reports every problem at once: a card number that doesn't look printed (blocks of capitals and digits joined by `-`, so no `_`, spaces or lowercase), then card numbers used twice, with every set that uses them. `ExampleSet` holds the sample deck's 23 original cards (moved from the driver unchanged); `Sets.all` lists the sets.
- **Found along the way:** `RulesTest` read card numbers as rule citations ("12-061" in `OP12-061`). A citation never follows a letter, so the scanner now skips those; comparing the old and new scanner over `src/` showed only the five card-number fragments dropped.
- Five planted bugs were caught: duplicates allowed, `_` allowed in card numbers, the constructor made public, the errors in another order, lookup by name instead of number.

### Cleanup step 7: `Engine.scala` split by topic (`896b8c1`)
**What:** `Engine.scala` keeps the entry point, dispatch and the loop (189 lines, from about 480); battles, Main Phase plays, power and state helpers have their own files. Code only moved.
**How:**
- A script moved whole definitions, each with the comment above it, and checked that every code line of the old `Engine.scala`, `Phases.scala` and `Filters.scala` appears exactly once in the new files. The only new lines are a one-line description per new file; `RulesTest` made two of them cite precise rules (2-6-2, 2-6-3, 6-5-3-1) instead of chapter headings.
- `Battle.scala`, `Play.scala`, `Power.scala`, `State.scala`. `updatePlayer` / `opponent` moved from `Phases.scala` and the card-in-play lookup from `Filters.scala` into `State.scala`. All in `optcg.engine`, so no imports changed. 444 tests.

### Cleanup in summary
Seven steps, no behaviour change, checked each time beyond the tests: card texts, every error, every legal-action list, and whole random games compared before and after. What now has a single source: the "pick a few" rule (`Selection`), who answers and what runs next (`Pending`), paying a card from the hand (`payFromHand`) and the action lists built from the same checks, the error for an action at the wrong moment (`actionKind` / `wrongMoment`), the four targeted effects (`TargetedEffect`), the fields every card carries (`Card`), and every card in play (`InPlay[C]` with `findInPlay` / `updateInPlay` / `allInPlay`, instead of about 20 three-way matches). Along the way the planted bugs found a dead guard, a redundant condition and a test gap from before the cleanup (DON!! on the Leader counted as rested), and `RulesTest` caught three new rule citations without a row. 443 → 444 tests.

### Cleanup step 6: one shape for cards in play (`bff23b5`)
**What:** the Leader, Characters and the Stage are all an `InPlay[C]`, read and changed through one lookup and one update. No behaviour change: 40 random games (9,177 steps) give the same events, legal actions and cards in play at every step, and a driver game with the same input prints the same output.
**How:**
- `case class InPlay[+C <: Card](instanceId, card, rested, playedThisTurn, attachedDon, statuses)`; `CardInPlay` and `StageInPlay` are now names for `InPlay[Character]` and `InPlay[Stage]`. `Player.leader` is an `InPlay[Leader]`, so `leaderRested` and `leaderDon` are gone.
- `findInPlay(p, ref)`, `updateInPlay(p, ref)(f)` (changes the state, never the card) and `allInPlay(p)` are what `cardAt`, `isRested`, `donGivenTo`, `rest`, giving and returning DON!!, power, dropping old modifiers, `cardsInPlay`, the rested-DON!! count and the DON!! sources all go through; about 20 three-way matches are gone, and so is `updateChar`. Refresh treats the three areas the same. `printedPower` is the one place "only Leaders and Characters have power" lives. The lookup is called `findInPlay` because the tests have a helper named `inPlay`.
- Tests: the `player(leaderRested, leaderDon)` helper keeps its parameters, a `withLeader(card)` helper replaces `.copy(leader = card)`, and a few lines read `leader.rested` / `leader.attachedDon`. `RulesTest` flagged the new citation of 3-6 (the Leader area), which got a row.
- **A test gap from before this step:** a planted bug making the rested-DON!! count forget DON!! given to the Leader went unnoticed (the old formula had the same blind spot in its tests). A new `CostTest` test catches it; its first version was wrong itself (its last assertion played a card, which rests a real DON!!) and was fixed. Five other planted bugs were caught: updates losing DON!! changes, updating the wrong Stage, the Leader missing from all cards in play, refresh skipping the Leader, the DON!! bonus ignored. 444 tests.

### Cleanup step 5: `TargetedEffect` (`75d4d1e`)
**What:** the effects that apply to chosen cards in play are their own type. No behaviour change: 40 random games (9,177 steps) give the same events at every step and the same final states before and after.
**How:**
- `type TargetedEffect = Effect.PowerMod | Effect.KO | Effect.Rest | Effect.ReturnToHand` is a Scala 3 union type: "one of these four". No new class and no change to card data, but `applyTo`, `withTargets`, `finishChoice` and `Question.ChooseTargets` accept only those four, so their matches cover exactly four cases. The 13-case "these have no targets" list in `applyTo` is gone.
- The target had two sources: `resolve` passed each effect and, separately, the target inside it. `withTargets` now reads it from the effect (`targetOf`).
- The compiler still guards it: removing a case from `applyTo`, or the `TargetedEffect` case from `resolve`, gives a warning naming the missing cases.
- Three planted bugs were caught: K.O. aiming at the wrong target, "during this battle" power outside a battle, Rest doing nothing.

### Cleanup step 4: validation once (`d76d7ca`)
**What:** paying a card from the hand, the action lists and the "wrong moment" errors each have one source. No behaviour change, checked beyond the tests: every error for 351,265 (state, action) pairs from random games, and every `legalActions` list in 5,615 states, are identical before and after.
**How:**
- `payFromHand[C](state, player, cardId, wrongKind)(kind)` takes a card of one kind from the hand and pays its cost. `playCharacter`, `playStage` and `activateEvent` (through `payEvent`) are built on it.
- `playActions`, `stageActions` and `eventActions` are the candidates the same checks accept, so a list and its step can't disagree.
- `actionKind` sorts every action into setup, answer, battle or main: the one exhaustive match a new `Action` is flagged in. `wrongMoment(state, action)` picks the error from that, replacing three hand-written groups in `mainStep`, `battleStep` and `pendingStep`.
- `pendingStep` keeps its specific errors (`SelectionIncomplete`, `NoDonThere`, …) instead of a single "not in `pendingActions`" check; since step 3 both read the same `Selection`.
- `RulesTest` caught a new citation (2-7-2) without a row in the rule list; the row was added.
- +12 lines: the classification is longer than the short groups it replaced. Six planted bugs were caught; a seventh (a full board offering a play without making room) could no longer do harm, because the list goes through `playCharacter`, so the redundant condition it targeted was removed.

### Cleanup step 3: `Pending(decider, question, rest)` and `Selection[A]` (`a7ae573`)
**What:** who answers and what runs next are kept apart from what's asked, and the three "choose between min and max" questions share one rule. No behaviour change: all 443 tests pass, and a full driver game with the same random input plays out exactly as before.
**How:**
- `Pending(decider, question, rest)` wraps an `enum Question` (`YesNo`, `ChooseTargets`, `OrderTriggers`, `Search`, `PlaceCards`, `ChooseCards`, `ChooseTrashToPlay`, `ReturnDon`, `LifeTrigger`) that no longer repeats the decider and the continuation. `decider` is a field and `andThen` one line, instead of 9-case matches.
- `Selection[A](candidates, min, max, chosen)` with `options`, `pick`, `full` and `canStop` is the one rule behind targets (`A = Chosen`), searches and hand/trash choices (`A = Int`). `pendingStep` uses one `pick` and one `done` helper instead of six copies of the checks, and `pendingActions` lists the options of the same `Selection`.
- `ask(state, decider, question, rest)` replaces 17 copies of `Outcome(state.copy(pending = Some(...)))`.
- **A dead check found by a planted bug:** disabling `options`' "below the maximum" guard broke no test, because a question completes the moment it reaches its maximum, so an open one is never full. A guard nothing can trip is dead code: it was removed, with the reason in a comment.
- −20 lines, below the estimate: the new class, the two helpers and the per-question comments take some back. The gain is structural: a new "choose a few" question gets its checks, legal actions and auto-completion from `Selection`.
- Five planted bugs were caught (the same pick twice, never completing at the maximum, stopping below the minimum, the first pick ending the choice, a search forced to take a card), plus the dead guard above.

### Cleanup step 2: shared members on `Card` (`1ec2d4e`)
**What:** every kind of card carries the same fields, so code reads them without asking which kind it is. No behaviour change: all 443 tests pass untouched, and all 174 lines of card text in both decks are identical before and after.
**How:**
- The `Card` trait declares `abilities`, `permanents`, `trigger`, `keywords` and `attributes`. A kind that can't have one returns the empty value, once, in its own class: a Leader has no [Trigger]; an Event has no permanent effects, keywords or attributes; a Stage has no keywords or attributes.
- `abilitiesOf`, `keywordsOf` and the permanent-effect lookup lose their three-case matches and read the field through `cardAt`. `triggerOf` and `attributesOf` are gone. `cardText` is one expression with `kindName`, `showCard` has one case for Events and Stages, and the [Activate: Main] action text uses `abilitiesOf`.
- `costOf`, `categoryOf` and the power check stay matches: they are real per-kind facts, and a trait member `cost` would clash with the `cost: Int` field.
- −15 lines. Four planted bugs were caught: keywords ignored in battle, permanent effects ignored, [Trigger] never read, card text naming the wrong kind.

### Cleanup step 1: small things (`331c7fb`)
**What:** the first step of the [cleanup plan](#cleanup-plan). No behaviour change: all 443 tests pass untouched.
**How:**
- One `isFirstTurn` instead of two identical checks. `attachDon` and `playCounter` return `Outcome` like every other handler, so the `.noEvents` extension is gone. `resolveList` stops by itself once the game is over, so `continueAfter` is gone.
- `showFilter` and `showDeckCards` share `describeCards`. All 88 card texts of both decks were rendered with the old and the new code and are identical; only hand-built edge cases changed, to consistent grammar (singular "its name … isn't", plural "their name … aren't").
- One `events(state, actions*)` helper in `EngineSuite` instead of 14 copies.
- −15 lines of engine and driver code, −32 lines of tests: less than estimated, because the action-text and file-move items belong to steps 3 and 7.
- Three planted bugs were caught: effects going on after the game ended, the first player drawing on turn 1, card text dropping a condition.

### Phase 4f step 6: 4f cards in the sample deck (`9464085`)
**What:** the driver's sample deck uses every 4f feature, so they can be played by hand. 443 tests. **This completes 4f.**
**How:**
- New cards: Rally ([Main] draw and add a rested DON!!; [Trigger] activates its [Main]), Parry ([Counter] +3000; [Trigger] K.O. a cost-2-or-less Character), Broadside ([Main] "You may trash 1:" K.O. a cost-4-or-less Character), the Stage Flagship (rest it: a {Straw Hat Crew} Character +1000; [Trigger] play it), and [Trigger]s on Deckhand (play itself), Scout (draw) and Cook (Leader +1000 this battle). 22 card numbers, 6 × 3 and 16 × 2, still 50.
- `SampleDeckTest` now requires all nine kinds of decision, the [Trigger] question included. In its 15 games Events are used 56 times (16 as counters), Flagship is played 20 times and activated 45 times, and every [Trigger] card is answered both Yes and No.
- Three full driver games with random input (seeds 3, 7, 11) finish with a winner and never print the driver's "BUG" line (a listed action rejected).
- From that run: the battle header showed the engine's internal "EndOfBattle step" during a [Trigger] question. It now uses the rules' names (Attack Step, Block Step, Counter Step, Damage Step, End of the Battle).

### Phase 4f in summary
Every card category is playable now. [Main] Events are used from the hand in the Main Phase, [Counter] Events by the defender in the Counter Step, both by paying DON!! and trashing the card before the effect (2-7-3). Stages go to their own area, one at a time, and their text only works there. Life cards with [Trigger] pause damage with a question; a revealed card is in no area while its [Trigger] resolves, then trashed, unless it plays itself or activates its own [Main]. Effects can add DON!! from the DON!! deck. Along the way: an `if`/`else` that treated a Stage as a Character was found by a property test and replaced by an exhaustive match (and two similar `if`s on zones), a third special-deck property was added because random games never reached paused damage, and the README's rule tables got a typed source in Scala with a test that every cited rule has a row. 4f added 67 tests (376 → 443); 48 planted bugs were all caught, one of them only after a new test.

### Phase 4e in summary
Abilities can now cost something: rest this card, ① (rest DON!!), DON!! −X (the player picks where each DON!! comes from) and trashing from hand (8-3-1). An unpayable cost means the ability doesn't activate, and a cost is always paid in full, in order, before the effect. [Once Per Turn] is tracked per card instance and ability, and only counts once the ability is really activated (10-2-13). [Activate: Main] abilities are Main phase actions, listed only when they can be used. Effects can work on the deck and hand: search the top cards (looked-at cards stay in the deck until the effect is done, and the owner orders what goes to the bottom one card at a time), trash from the top, choose cards from a hand or the trash, and play Characters from the hand or trash, including on a full board. 4e added 77 tests (299 → 376). 45 planted bugs were all caught; two of them only after a new test was written (the swarm property in step 3, the direct activation check in step 5).

**Rules in 4e:**

| Rule | Says | What it means for the engine |
|---|---|---|
| 1-3-9 to 1-3-9-2 | "cost" is what playing a card costs, "activation cost" what activating an effect costs | — |
| 3-1-5 | open areas are seen by both players, secret areas aren't | events say which cards both players saw (the trash is open); each player gets a view with the open areas in full and the secret ones counted |
| 3-1-6-1 | a DON!! card that moves loses every effect on it | — |
| 3-1-7 | cards placed together: the owner decides their order | a question per card for the order, while 2 or more are left, identical ones too (C10) |
| 3-1-8 | the other player can't see that order | events carry only the count; the other player's view of the question too |
| 3-2-2 | the deck is secret; nobody checks or reorders it unless told to | only effects look at or reorder the deck |
| 3-2-3 | several deck cards move one at a time | bottom and top placement go one card at a time |
| 3-4-2, 3-4-3 | the hand is secret to everyone but its owner | the hand's owner chooses cards from it; only the owner's view shows it |
| 3-5 to 3-5-2 | the trash is open | the effect's player chooses from either trash |
| 3-9 to 3-9-3 | the cost area holds DON!!: open; the player chooses which DON!! pay a cost; new DON!! come in active unless an effect says otherwise | — |
| 4-4-2 | DON!! given to a card are neither active nor rested | — |
| 6-5-4, 6-5-4-1 | the turn player activates [Main] and [Activate: Main] effects | `Activate(ref, index)` and `ActivateEvent(cardId)` in the Main Phase |
| 8-1-3-2 to 8-1-3-2-2 | activate effects: [Activate: Main] and [Main], in the turn player's Main Phase, some with costs or conditions | — |
| 8-3, 8-3-1 | the text before ":" is the activation cost | `Ability.cost: List[Cost]` |
| 8-3-1-1 | several costs are paid in order from the top | pay each cost, then the effect |
| 8-3-1-3 | if any part can't be paid, none of it can | an unpayable ability isn't activated; nobody is asked if the public counts show it (DON!!, hand size, the card rested), otherwise "you may" is asked with only No, so the other player can't tell what the hand holds (C10) |
| 8-3-1-3-1 | a cost that becomes unpayable while being paid: pay as much as possible, and the effect after the colon doesn't happen | each cost is checked just before it's paid; one that falls short is paid as far as possible, the costs after it too, and the effect is dropped |
| 8-3-1-4 | costs can be optional ("you may"); not paying means no effect | "you may [cost]:" asks first |
| 8-3-1-5 | ① means rest that many active DON!! | — |
| 8-3-1-6 | DON!! −X means return X DON!! from the field to the DON!! deck | the player picks where each comes from when it matters |
| 8-4, 8-4-1 to 8-4-1-5 | to activate: check conditions, pay costs, activate, resolve | the same path for auto and [Activate: Main] abilities |
| 8-4-4-2 | from a secret area a player may choose nothing | hand and deck choices always allow 0; they're asked whenever the area has cards, even with nothing to choose (only Done), and never made for the player (C10) |
| 8-4-4-4 | choosing cards from the deck: look at their faces | — |
| 8-6-3 | effects caused by activating a card or effect wait until it has resolved | — |
| 10-2-2, 10-2-2-1 | [Activate: Main]: in the Main Phase, not in battle | listed only when conditions, cost and [Once Per Turn] allow it |
| 10-2-10, 10-2-10-1 | DON!! −X: return X DON!! from the Leader, Character and cost areas to the DON!! deck | a cost; where each DON!! comes from is the player's choice when it matters |
| 10-2-13, 10-2-13-1, 10-2-13-3 | [Once Per Turn]: once per turn; afterwards neither the effect nor its cost again | a used ability isn't queued, listed or activated |
| 10-2-13-2 | each card with the effect gets its own use | the key is card instance and ability |
| 10-2-13-4 | a card that leaves and comes back can use it again | a new instance id is a new key |
| 10-2-13-5 | if paying fails partway, it still counts as used | used on Yes, before paying |
| 10-2-14, 10-2-14-1 | "Trash": choose a card from your hand and put it in the trash | a cost or an effect choosing from the hand; the hand's owner chooses |
| 11-2, 11-2-1 | a card moved from one secret area to another is revealed | a deck card going to the hand is shown |
| 11-3, 11-3-1 | looking at secret cards is for the effect's player only | the other player's view of a search shows only how many cards |
| 11-3-2 | looked-at cards stay in the deck | the 50-card count holds at every step |
| 11-3-3 | cards looked at with no instruction go back to their area as they were | — |

### Phase 4d in summary
Effects can now ask questions and wait for the answer: "you may …" (8-1-2), chosen targets on either side, one card at a time (8-4-4), and the order of a player's simultaneous triggers (6-6-1-1-3/4, 8-6-1-1). Resolution stops partway with a `Pending` and a `Continuation`, and the End Phase and battle steps wait for it (C1). New effects: K.O., Rest and Return to hand, `If` clauses, and Leader and count conditions. Forced choices are made automatically. The fixed trigger order from 4c is gone. 4d added 76 tests (223 → 299), and every rule was checked by planting a bug, which led to new tests four times.

**Rules in 4d:**

| Rule | Says | What it means for the engine |
|---|---|---|
| 1-3-2 to 1-3-2-2 | an impossible action isn't carried out, and as much as possible of the rest is; a card already in a state stays so; doing something 0 or fewer times does nothing | — |
| 1-3-4 | when both players choose at the same time, the turn player chooses first | — |
| 1-3-5, 1-3-5-1 | a chosen number is a whole number of 0 or more; "up to" with no minimum allows 0 | — |
| 2-2 to 2-2-4-3, 2-2-5-1 | five card categories; "Leader" / "Character" in text means that card in its area | cards in play are matched by `Kind`, cards elsewhere by `Category` |
| 2-6 to 2-6-2 | only Leaders and Characters have power | power filters never match Events or Stages; a Stage in play has no power and isn't a "Leader or Character" |
| 3-1-2, 3-1-2-1 | the Leader, Character, Stage and cost areas are "the field"; "if you have" in text means on the field | — |
| 3-1-6 | a card that leaves the Character or Stage area is a new card; effects on it don't carry over | new instance id if it comes back; its modifiers, DON!! and [Once Per Turn] use are gone |
| 4-2 to 4-2-1-1 | "player" is whoever possesses the card; "owner" is its original holder | — |
| 4-4 to 4-4-1-2 | cards in play are active or rested | "rested" only exists in play, so it never matches a card in hand or trash |
| 4-8, 4-8-1 | "up to X": choose between 0 and X right before the effect is processed | — |
| 4-10, 4-10-1 | if an "if" clause fails, what follows it in that text fails too | `Effect.If(conditions, effect)` |
| 4-10-2 | a failed "then" clause doesn't stop the next one | `All` carries on after a failed part |
| 6-5-5-4 | DON!! on a card that leaves play go back to the cost area rested | — |
| 6-6-1-1-3, 6-6-1-1-4 | each player orders their own end-of-turn effects | an order question when it matters |
| 7-1-1-4 | attacker or target moved in the Attack Step: go to the End of the Battle | no Block or Counter Step, no damage |
| 8-1-2 | "may": the player can decline; otherwise do as much as possible | "you may" becomes a yes/no question |
| 8-3-3 | an "if" clause stops what follows while it isn't met | — |
| 8-4-4 | choices are made while the effect resolves | the engine stops with a question and the rest of the work |
| 8-4-4-1 | choose as many as possible up to the number; "up to" also allows 0 | a minimum and a maximum on each choice |
| 10-2-1 to 10-2-1-2 | K.O.: trashed by a battle or an effect, into the owner's trash | — |
| 10-2-1-3 | a card trashed any other way isn't K.O.'d | no [On K.O.] for a rule trash |

### Phase 4c in summary
Cards can now have triggered abilities ([On Play], [When Attacking], [On Your Opponent's Attack], [On Block], [On K.O.], [End of Your Turn], [End of Your Opponent's Turn]) with Draw and PowerMod effects, [DON!! xX] / [Your Turn] / [Opponent's Turn] conditions, and permanent power effects. They resolve in rule order through the trigger queue and the run-until-a-decision loop. `stepWithEvents` reports everything that happened. 4c added 81 tests (128 → 209), and every rule was checked by planting a bug. Effects that need a decision ("may", "up to", "choose") are next, in 4d.


**Rules in 4c:**

| Rule | Says | What it means for the engine |
|---|---|---|
| 1-3-6 | numbers on cards are whole; numbers other than power never go below 0 | — |
| 1-3-6-1, 1-3-6-1-1 | power can be negative; a card with negative power stays where it is | power totals are never floored at 0 |
| 1-3-7 | effects happen in the order written on the card | — |
| 2-6-3 | effects can change power | power = printed + DON!! + modifiers + permanent effects |
| 2-8, 2-8-1 | card text describes the card's effects | — |
| 2-8-3 | text resolves from the top down | — |
| 4-5 to 4-5-3 | drawing: the top card of the deck to the hand, unrevealed, X times; 0 does nothing | — |
| 6-6 to 6-6-1-1 | End Phase: [End of Your Turn] and [End of Your Opponent's Turn] activate | `EndPhase` event |
| 6-6-1-1-1 | each of them only activates once | collected once per End Phase |
| 6-6-1-1-2 | [End of Your Turn] first, then [End of Your Opponent's Turn] | turn player's group first |
| 6-6-1-2, 6-6-1-3 | then "during this turn" effects end | expire after the End Phase triggers |
| 7-1-1-3 | [When Attacking] and [On Your Opponent's Attack] activate | the battle waits in the Attack step while they resolve |
| 7-1-2-2 | activating [Blocker] fires [On Block] | `Blocked` event |
| 7-1-5, 7-1-5-1, 7-1-5-3 to 7-1-5-5 | End of the Battle: "during this battle" effects end | — |
| 8-1-3-1 to 8-1-3-1-2 | auto effects activate every time their event happens | events go in, triggers come out |
| 8-1-3-1-3 | if the source moved before activation, it doesn't activate | — |
| 8-1-3-3 to 8-1-3-3-2, 8-1-3-3-4 | permanent effects apply while valid, some only with conditions | calculated in `powerOf` from both players' cards |
| 8-1-3-3-5 | the order permanent effects are applied in when they affect each other | — |
| 8-1-4 to 8-1-4-2 | continuous effects last a stated time | `Modifier(owner, target, amount, until)` |
| 8-3-1-8 | "when ..." is an effect's activation timing; some keywords have one | — |
| 8-3-2, 8-3-2-1, 8-3-2-3 to 8-3-2-5 | [DON!! xX], [Your Turn], [Opponent's Turn] are conditions, and all must hold | `Ability.conditions` |
| 8-4, 8-4-1 to 8-4-1-5 | to activate: check conditions, pay costs, activate, resolve | the same path for auto and [Activate: Main] abilities |
| 8-4-3 | an effect of a card in the Leader, Character or Stage area is carried out there | — |
| 8-4-4-3 | no stated target: the card itself, or the effect's player | `Target.This` |
| 8-4-6 | an effect takes into account the continuous and permanent effects already applied | — |
| 8-6, 8-6-1 | effects due at the same time: the turn player's first | one trigger group per player, turn player first |
| 8-6-1-1 | effects caused while resolving wait for the effects already due | new groups go to the back of the queue |
| 9-1 to 9-1-2 | rule processing happens at once, even in the middle of an effect | defeat is checked during resolution, and nothing resolves after the game is over |
| 10-2-1 to 10-2-1-2 | K.O.: trashed by a battle or an effect, into the owner's trash | — |
| 10-2-5, 10-2-5-1 | [When Attacking]: when you declare an attack | `AttackDeclared` event |
| 10-2-6, 10-2-6-1 | [On Play]: when the card is played | `CharacterPlayed` event, also when played by an effect |
| 10-2-7, 10-2-7-1, 10-2-8, 10-2-8-1 | [End of Your Turn] / [End of Your Opponent's Turn] | — |
| 10-2-9, 10-2-9-1 | [DON!! xX]: at least X DON!! given to this card | — |
| 10-2-11, 10-2-11-1, 10-2-12, 10-2-12-1 | [Your Turn] / [Opponent's Turn] | — |
| 10-2-15, 10-2-15-1 | [On Block]: when you activate [Blocker] | — |
| 10-2-16, 10-2-16-1 | [On Your Opponent's Attack]: after the attacker's [When Attacking] | — |
| 10-2-17 to 10-2-17-2 | [On K.O.]: conditions checked on the field, then it resolves from the trash | the card is kept as it was on the field |

---

## Testing

| Suite | Tests | Covers |
|---|---:|---|
| `SetupTest` | 14 | hand/life dealing, first-turn DON!! and draw, same seed → same deal, coin flip and turn-order choice, mulligan order and reshuffle, life order, setup/game action rejection |
| `TurnTest` | 8 | turn passing, refresh, DON!! cap, deck-out at 0 cards (rule processing), both decks empty = draw |
| `PlayCharacterTest` | 11 | cost payment, instance ids, not-in-hand, too expensive, full board: trash to replace, DON!! on the trashed card, `BoardNotFull`, `placeCharacter` for either owner |
| `DonTest` | 6 | attaching, +1000 only on owner's turn, DON!! returning after KO |
| `CombatTest` | 18 | attack legality, rest, battle opening, damage, ties, KO, winning, `powerOf` for missing cards, attacker or target gone mid-battle (7-1-3-1-3), winning in battle closes the battle |
| `RushTest` | 10 | [Rush]: attack the turn it's played, not on turns 1–2, only once, `CantAttack` still applies, no Rush still waits; [Rush: Character] (10-1-6-1): only rested Characters the turn it's played, nothing to attack, like any card the next turn, not on turns 1–2, [Rush] wins on a card with both |
| `DoubleAttackTest` | 6 | 2 life cards to hand in order, 1 life doesn't win, 0 life wins, no extra effect on characters, no damage if the defender wins, Leader with Double Attack |
| `BanishTest` | 4 | life card to trash, with Double Attack trashes 2, 0 life still wins, no change against characters |
| `BlockerTest` | 14 | when the Block step happens (rested, `CantBlock`, Unblockable, the attacked card), redirecting the attack, Blocker wins or loses, counters on the Blocker, Double Attack/Banish vs a Blocker, one block per battle, step and blocker rejections |
| `BlockerBanTest` | 7 | "your opponent can't activate [Blocker]": only the Characters that match, all of them without a condition, power read in the Block Step, only that player and that battle, apart from "can't play", card text |
| `CounterTest` | 14 | counter boosts on any own card, saving the leader, repeated counters, boost ends with the battle, rejection cases, the `CounterUsed` event |
| `DeckTest` | 16 | legal deck, size, copies by card number (reported once), colors incl. multicolor cards and leaders, all errors in a stable order, Leader-in-deck and hand-made `ValidDeck` don't compile; deck-construction text (5-1-2-4): any number of a card, a card's lower limit, a Leader excluding cards (every condition must hold), error order |
| `EndOfTurnTest` | 9 | [End of Your Turn] and [End of Your Opponent's Turn], their order (6-6-1-1-2), once per End Phase, this-turn effects end afterwards (also checked directly), DON!! conditions, deck-out before the turn passes |
| `ModifierTest` | 8 | counters as battle-length modifiers, expiry at end of battle and end of turn (both players), owner-only, adding up with DON!!, negative power, dropped when the card leaves |
| `OutcomeTest` | 4 | `map`, `flatMap` (event order), for-comprehension, `emit` |
| `TriggerTest` | 13 | [On Play] Draw, returned events, full-board play, `All`, deck-out mid-resolution (9-1-2), source left the field (8-1-3-1-3), turn player first (8-6-1), nothing resolves after game over |
| `AttackTriggerTest` | 14 | [When Attacking] (wins a battle, resolves before the Block step, Leader version, only the attacker), `AttackDeclared`, [On Your Opponent's Attack] after [When Attacking], [On Block], 7-1-1-4; the End of the Block Step (7-1-2-3, R8): [On Block] K.O.s the attacker or returns the blocker, or leaves both |
| `EffectTest` | 11 | PowerMod on This / YourLeader / AllYourCharacters, negative power, this-turn and this-battle durations, conditions, all conditions must hold, Draw-then-PowerMod after a deck-out, no modifiers for cards not in play |
| `PermanentTest` | 12 | [Your Turn], [DON!! x1] with the DON!! bonus, [Opponent's Turn], all conditions, YourLeader, the bonus leaving with its card, AllYourCharacters, Leader permanents, adding up, negative power, hand/trash ignored, deciding a battle |
| `LifeTriggerTest` | 14 | asks the damaged player, a card without [Trigger] asks too with only "add to hand" (C10), Double Attack asks once per card, No (10-1-5-2), Yes then trashed (10-1-5-1, 10-1-5-3), in no area while asking, Banish (10-1-3-1), Double Attack order (8-6-2-1), a card without [Trigger] after one with asks too, auto effects wait (8-6-2), the owner's "your", deck-out (9-1-2), 0 life, only Yes or No |
| `TriggerCardTest` | 8 | "Play this card": played active (3-7-5) and not trashed, [On Play] after all damage (8-6-2), a full board (3-7-6-1), a Stage; "activate this card's [Main]" without its cost (10-2-3-1-1), its own cost still asks; the wrong kind of card; outside a [Trigger] |
| `StageTest` | 10 | playing (2-7-4, 3-8-4), [On Play], replacing (3-8-5-1), a copy is a new card (3-1-6), rejections, no power / DON!! / attacks / targets (2-6-2, 6-5-5-1), permanent effects only in the Stage area (2-8-2), rest-this-Stage and refresh (6-2-4), [Once Per Turn] starts over (10-2-13-4), [End of Your Turn] and [On Your Opponent's Attack] |
| `CounterEventTest` | 9 | use and order (7-1-3-1-2), lasts this battle (7-1-5-4), several plus counter cards, the defender's DON!! only, only in the Counter Step (10-2-4-1), both timings on one card, removing the attacker (7-1-3-1-3), own cost asked to the defender; the attacked card leaving in the Counter Step: no counter offered for it, no damage (7-1-3-1-3) |
| `MainEventTest` | 10 | order and events (2-7-3), in the trash while asking (8-4-2), effects afterwards (8-6-3), deck-out (9-1-2), own cost Yes/No (8-3-1-4), unpayable own cost (8-3-1-3, 8-5), ① after the card cost, too expensive, not a [Main] Event, only in the Main Phase (in a battle the action is the defender's [Counter]) (10-2-3-1) |
| `AddDonTest` | 7 | rested, active, refresh, up to 1 (8-4-4-1), up to 2, the DON!! deck limit, the DON!! Phase |
| `MayTest` | 12 | asking, Yes/No, the rest of an effect, queued triggers wait, deck-out while answering, pauses in the Attack step / end of battle / End Phase, the non-turn player answering, rejections, the game-over guard |
| `FilterTest` | 11 | sides relative to the controller, kinds, every predicate (cost, current power, rested/active, type, name, color, attribute), all must hold; multicolor, no base effect, card numbers (2-3-6, 2-8-5, 2-14-3) and their text |
| `KeywordFilterTest` | 9 | "[Blocker] Characters": printed, gained and permanent keywords, negation, permanent effects building on each other, self-referring ones settle, outside play, card text |
| `OtherFilterTest` | 12 | "your other Characters": not the source, but another copy of it; Leaders, Events, K.O.'d sources, conditions, `Effect.If`, permanent effects and counts, while the other player carries it out, card text |
| `FilterReachTest` | 1 | random games reach banned Blockers, `HasKeyword` and `Other` choices, and counts of other cards |
| `TargetTest` | 18 | asking, the maximum, the minimum (8-4-4-1), multi-pick in order, no candidates, auto-pick, rejections, your own cards, `AllMatching`, continuing the effect, the non-turn player choosing, permanent effects across sides, the power guard, `Choose` in permanents; permanent effects that read each other's results until nothing changes (8-1-3-3-5) |
| `RemovalTest` | 14 | K.O. (opponent's, own, Leader immune, DON!!, chosen order, [On K.O.] chain with the owner deciding), Rest (Leader/character, Blocker can't block, already rested), Return (to hand, modifiers and DON!!, replayed as a new card), removing the attacker in the Attack step (7-1-1-4) |
| `ConditionTest` | 11 | Leader name/type/partial type, own Leader only, all predicates, abilities with Leader conditions, counts on either side, `If` (4-10-1, 4-10-2, checked when reached), permanent effects with conditions, the no-loop guard |
| `OrderTest` | 7 | the controller chooses and the order is followed, identical triggers don't ask, the owner orders a double K.O., the End Phase for both players (6-6-1-1-3/4), 8-6-1-1, 8-6-1 against the other player's group, rejections |
| `DeckEffectTest` | 19 | search: only matching cards, taking none, revealed to hand, the exact bottom order and the next draws, top order, trash, identical cards still asked (C10), no match still asked (C10), short decks, deck-out, card counts while deciding, continuation, deck filters, events; trash from top; rejections; shuffling by an effect (3-2-4), draw up to X (4-5-4) |
| `HandEffectTest` | 12 | discarding (yours, the opponent's), 8-4-4-1 vs 8-4-4-2, from the hand always asked even with one answer or no match (C10), from the trash a one-answer choice made at once, empty hand, "up to 2", trash to hand, hand to the bottom in order, continuation, rejections |
| `PlayEffectTest` | 10 | from hand (no cost, Characters only), [On Play] fires, from trash rested, can't attack yet, 8-4-4-2, the full-board question, rule trash vs K.O., "up to 2" filling the board, rejections, the 8-6-3 order |
| `ActivateTest` | 12 | activating and its event order, a Leader's ability, [Once Per Turn] then next turn, repeat while payable, unpayable (8-3-1-3), conditions, only your own cards, not in battle or while a decision is pending (10-2-2-1), bad position or wrong timing, played this turn, an effect with a choice, triggered effects afterwards (8-6-3) |
| `CostTest` | 18 | the question and No (8-3-1-4), the hand cost, unpayable costs (8-3-1-3), a trash cost the hand can't match asked with only No (C10), costs with a property, rest this card, ①, DON!! −X with no choice / a choice / from a card / all / too many, order (8-3-1-1), [On K.O.], rejections, DON!! given to a card isn't also counted as rested; a cost that falls short while being paid (8-3-1-3-1, R9): two trash costs sharing a match, a choice that leaves a later cost short, the same costs paid well |
| `OncePerTurnTest` | 8 | once per turn, control without it, reset next turn, each card separately (10-2-13-2), No vs Yes (8-1-2), Yes to a cost (10-2-13-5), a returning card is new (10-2-13-4), the check at activation |
| `OnKOTest` | 9 | fires for the owner, event snapshot, resolves from the trash, not on a rule trash, [DON!! xX] and turn conditions at K.O. time, a K.O.'d Blocker, `EndOfBattle` order, `koCharacter` with an owner |
| `RngTest` | 6 | golden SplitMix64 and shuffle output, shuffle is a permutation, `nextInt` range, `withRng` |
| `DeterminismTest` | 10 | same seeds → identical games, replay reproduces state, 20 random games (including setup) all finish, `step` rejects every action `legalActions` doesn't list, events account for every deck/life/DON!! change, a board-flooding deck reaches full-board plays and keeps every rule, a deck of [Trigger]s and Double Attack reaches paused damage and keeps every rule; a Leader with "At the start of the game" effects; `step` accepts every legal action in every state, also with a deck where the attacked card can leave mid-battle; modifiers never outlive their end or their card |
| `EventTest` | 6 | new turn (start, draw, DON!!), DON!! cap, first turn, leader damage with Double Attack, Banish, 1 and 0 life |
| `CatalogTest` (`optcg.cards`) | 7 | finding every card by number, Leaders, a duplicate card number (with its sets), the card number format (no `_`, spaces or lowercase), every problem at once, every card's text renders, only `Catalog.from` builds one |
| `DeckListTest` (`optcg.cards`) | 10 | a simulator deck list (pasted as exported), the Leader by kind, art variants and copies by card number (2-14-2), lenient input, line-numbered errors, Leader rules, `load` with deck checks (5-1-2), `write` round trip, the sample deck file, a message for every problem |
| `RulesTest` (`optcg.docs`) | 7 | every cited rule number has a row, the README's rule tables are up to date, rows are well-formed, "a to b" ranges, no raw `<Tag>` text or single `~` in the README |
| `RenderTest` (`optcg.driver`) | 26 | "you may" text, the decision prompt and its options, card text for chosen and all-matching targets, K.O. / Rest / Return text, bracket conditions vs "If" clauses, ordering options, search and trash-from-top text, hand and trash text, play-by-effect text, cost text, [Once Per Turn] text, [Activate: Main] text and action, Event and add-DON!! text, [Counter] text and the defender's action, Stage text, action, board line and log, [Trigger] text, question and answers, [Trigger] card-effect text, battle step names, deck-construction text, [Rush: Character] keyword text, the question for a life card without [Trigger]; on views (C10): only the viewer's hand, secret questions as who is doing what, the attacker's Damage Step, the pass screen, the defender's screen in their Counter Step |
| `SampleDeckTest` (`optcg.driver`) | 2 | the sample deck file loads as the driver loads it; 30 random games with it finish cleanly and reach all nine kinds of decision (the rarest, a full board while playing by effect, first at seed 29) |
| `DeckFilesTest` (`optcg.driver`) | 5 | the command line (seed and up to two files), which deck goes to which player, the sample file, two files, every problem listed with its file |
| `GameTest` (`optcg.api`) | 7 | random games through `Game` end in the same states and events as through the engine; `seq` counts accepted actions; a stale `seq` is refused; the other player's action is `NotLegal` whether or not it's legal for the acting player; either player concedes; a finished game takes nothing; the view is the engine's |
| `BoundaryTest` (`optcg.api`) | 1 | C9: the public top-level definitions in `optcg.engine` are exactly the client-facing types |
| `JsonTest` (`optcg.api`) | 9 | every view of both players, action and event of 20 random games reads back equal (and no enum with only plain cases is written as an object); a game with real cards through the catalog; the shape (strings, card numbers, every field); every `Action` case listed; golden files for actions, views and events; bad input is an error, not a crash |
| `ProtocolTest` (`optcg.api`) | 9 | `Cards`; `Start` (written by hand, as another language would); bad deck lists, every problem per player; nothing before `Start`; lines that aren't requests; stale and illegal `Act`s, then a good one, and `Show`; a random bot plays 20 games in one session through replies only; the same input lines give the same replies; `serve` answers a bug with `Error` and goes on |
| `CardTextTest` (`optcg.driver`) | 6 | card text for abilities, combined effects, permanent effects, leaders, the type line and attributes |
| `ViewTest` | 22 | per-player views (C10): own hand shown and the opponent's counted (3-4-2, 3-4-3), decks and Life counted for both (3-2-2, 3-10-2, 3-1-4), open areas the same for both (3-1-5), `legal` for the acting player only (Main Phase, battle, setup), no seed, the opponent's hidden cards don't change your view, open game facts; questions: open to the decider, only counts for the other player (search, placing, hand, trash cost, life card, a full-board play) and open to both (targets, "you may", the trash); the other player's view is the same with or without matching hidden cards (search, placing, hand, a cost the hand can or can't pay); power in the view, the same for both |
| `ViewScrambleTest` | 3 | the main guard for views (C10): in every state of 50 random games, for both players, what that player can't see is scrambled (the opponent's hand, deck and Life, their own deck and Life, the seed, the secret cards inside the opponent's questions) and the view, `legal` included, must stay the same; the random games reach the secret questions; a built full-board play from the hand |
| `GameEndTest` | 5 | conceding (1-2-3, 1-2-4) by either player, at any moment, then nothing more; effects that win or lose (1-2-5) |
| `StageTargetTest` | 5 | a Stage as a filter and target kind (2-2-6-1): rest, return to hand, never K.O.'d, no power; its text |
| `ContinuousEffectTest` | 13 | keywords gained for a while, "until the start of your next turn" (6-2-1) and "until the end of your opponent's next turn", "next turn" from either side, "this battle" outside a battle; can't attack / block / be K.O.'d in battle or by effects (1-3-3); permanent keywords and "can't"; "can't play" (4-7-2); views; text |
| `ActiveDonTest` | 8 | setting a card active (an active one stays, 1-3-2-1); "won't become active in your next Refresh Phase" (6-2-4, 1-3-3); giving DON!! by an effect, "up to" one at a time, never more than are rested, never to a Stage; setting DON!! active; resting the opponent's DON!!; text |
| `ValueTest` | 14 | cost changes in play and in the hand, at least 0 but a negative sum counts (2-7-6, 1-3-6-2); base power and cost, the highest set wins (4-9); « Set Power to 0 » (4-12); power per count, fixed or following; counter bonuses and extra counters, the highest applies (2-10-3, 2-10-4); the Life value (2-9-4); views; text |
| `LifeEffectTest` | 12 | damage dealt by an effect (4-6-1): the Life-card question and [Trigger], defeat at 0 Life (9-2-1-1), the rest of the effect stays its controller's; moves from the top of Life or the deck and onto Life, face-up open to both (3-10-2-1); looking at Life, placing at the top or bottom, sides kept, secret from the other player (3-10-3, 11-3-1); text |
| `ChoiceTest` | 8 | "choose one" by the controller or the opponent, then the rest of the effect; "choose a number", whole numbers from 0 (1-3-5); "each player", the turn player first even when the other player controls the effect (1-3-10); "each player trashes", the turn player choosing first (1-3-4); "choose a player"; text |
| `ReplacementTest` | 13 | "you may trash 1 card instead", declined or applied (8-1-3-4-1); not offered if it can't be paid (8-1-3-4-5); a mandatory one without asking, and several mandatory ones without a decline; K.O.'d into the deck without [On K.O.], into the trash with it (8-4-5); the cause (in battle, by an effect, by the opponent's effect); removed by the opponent's effect, not your own; the card's own, then the turn player's, then the other's, none twice (8-1-3-4-2, -3); the replacement's card pays (8-1-3-4-7); "can't be K.O.'d" first; text; a cost only the hand's owner can check is asked either way (C10) |
| `EffectsOnEffectsTest` | 20 | "negate the effects of": no keywords, auto or permanent effects (8-2-1-1); [On K.O.] as it was on the field (negated, an added cost, an added condition); one timing only; a negating permanent effect ends with its card, what resolved stays (8-2-3); keywords gained after the negation stay (8-2-4); not "no base effect" (8-2-2); negated effects aren't queued or activated; added costs and conditions (8-3-1-2, 8-3-2-2); a cost paid another way, only ways that can be paid, none for a free ability (8-3-1-7); "activate this card's [Counter]" (10-2-4-1-1, 10-2-4-1-2); text |
| `LoopTest` | 12 | the same position whatever the instance ids, anything else different; auto effects repeating with no decision are a draw (11-1-1-1), on a time limit so a missed loop fails instead of hanging; a loop of forced decisions is a draw once it comes round; one the player could stop isn't, and the same choice from the same state isn't offered again (11-1-1-2); forced when every choice restarts it; a new turn starts a new list; views don't show past positions; a choice whose every option leads back is forced, so a draw; the same question again; a loop draw closes the battle |
| `IdsTest` (`optcg.model`) | 6 | an `InstanceId` is the id; card numbers and names are never renamed; derived instances reach nested fields in order; players in a fixed order and a Set's ids don't name; in random games renaming reaches every id in the state; the same game with other ids is the same position |
| `CacheTest` | 4 | whole games are the same with `cacheValues` and without it (actions, states, legal actions, views); kept values are only given for the very same state; off by default; views don't show the flag |
| `TimingTest` | 13 | at the start of a turn (6-2-2, before 6-2-3 and 6-2-4), of the Main Phase (6-5-1) and of the game (5-2-1-5-1, 5-2-1-5-2); at the end of a battle (7-1-5-2), also one cut short; delayed effects; text |
| `IdentityTest` | 17 | the six attributes, unique type labels that round-trip, unknown labels rejected, [Name] / partial name / {Type} / partial type / `<Attribute>` with case-sensitivity, Events and Stages, the typo check; names, types and attributes from card text (2-1-3, 2-4-4, 2-5-7), in filters, deck construction and conditions |

For each of 20 random games, `DeterminismTest` starts before setup (`freshGame`), so the random agents also choose the turn order and mulligan. It checks the following after **every** step:
- each player has exactly 50 cards across hand, deck, life, board, trash, the Stage area and no area (a [Trigger] card being resolved)
- board ≤ 5
- `0 ≤ activeDon ≤ don ≤ maxDon`, and rested DON!! in the cost area is never negative
- `legalActions` is empty exactly when the game is over
- no `ThisBattle` modifier outside a battle, and no modifier on a card that has left the field
- when no decision is pending: no card is in no area, the trigger queue is empty, no battle sits in an internal step (`Attack`, `EndOfBattle`), and a running game is in the Main phase
- when a decision is pending: it belongs to the acting player
- every action `legalActions` offered was accepted by `step`

A second property test checks the opposite direction: **illegal ⇒ rejected**.
- `candidateActions(state)` generates every action shape from the ids in the state, plus a `"ghost"` id. That's far more than is legal. Index ranges (such as `Pick`) come from the zone sizes in the state, so a large hand or trash can't outgrow them.
- In 10 random games (about 1,400 states and 291,000 off-list actions), `step` must return `Left` for every candidate `legalActions` doesn't list.
- A coverage check fails if `legalActions` ever offers something the generator can't produce. **When you add an `Action` case, add it to `candidateActions` too.** The coverage check fails until you do.

Random games only test what they reach, so new decision kinds are counted when they're added. When a deck doesn't reach one, a targeted deck does. The board-flooding `swarmDeck` exists because the mixed deck never filled a board, and `triggerDeck` because it never paused damage with more to come.

---

## Known problems and rule deviations

### Rule deviations in the vanilla game

Checked against the official *Comprehensive Rules*. None are open: R8 and R9, the last two, were fixed after Phase 5.

| # | Rule | Engine today | Official |
|---|---|---|---|
| R8 | Leaving in the Block Step (7-1-2-3) | **Fixed:** a block moves the battle to `BattleStep.EndOfBlock`; once the [On Block] effects have resolved, `endBlockStep` ends the battle if the attacker or the target left (`bothStillThere`, shared with 7-1-1-4). It used to offer the Counter Step first | straight to the End of the Battle, with no Counter Step |
| R9 | A cost that fails while being paid (8-3-1-3-1) | **Fixed:** costs run as `Effect.WithCost(costs, effect)`, which checks each cost just before paying it; one that falls short is paid as far as possible, so are the costs after it, and the effect is dropped. `payCost` pays as much as it can (a trash cost asks for every match when there are fewer than it needs). It used to ask a question that couldn't be answered when two trash costs' conditions overlapped | pay as much of the cost as possible, then the effect after the colon doesn't happen |

Fixed in `7502ea9`:

| # | Rule | Fix |
|---|---|---|
| R1 | Mulligan (5-2-1-6) | first player, then second, may redraw 5 once. Life is placed afterwards |
| R2 | Full board (3-7-6-1) | `PlayCharacter(id, Some(instanceId))` trashes one of 5 characters to play a new one |
| R3 | Deck-out (1-2-1-1-2) | `checkDefeat` after every action: a player loses as soon as their deck has 0 cards |
| R5 | First player (5-2-1-4) | a seeded coin flip; the winner chooses `GoFirst` or `GoSecond` before hands are drawn |
| R6 | Counter target (7-1-3-1-1) | `Counter(id, target)` boosts your Leader or any one of your Characters for the battle, and `powerOf` includes it |
| — | Life order (5-2-1-7) | the top card of the deck goes to the bottom of the life area |

Fixed in 4f (`e9bd4bf` to `24f07b7`):

| # | Rule | Fix |
|---|---|---|
| R7 | Events and Stages (2-2-5, 2-2-6) | [Main] and [Counter] Events are activated from the hand (`ActivateEvent`), Stages are played to the Stage area (`PlayStage`), and all three card categories can have a [Trigger] |

Fixed in `d816d83`:

| # | Rule | Fix |
|---|---|---|
| R4 | Deck building (5-1-2) | exactly 50 Characters/Events/Stages, max 4 per card number, every card color on the leader. Checked by `deckErrors`; `Setup.newGame` only takes a `ValidDeck`. See [Deck validation](#deck-validation) |

### Card effects not supported yet

The rule list (see [All rules](#all-rules)) covers what the *rules* define; since Phase 6 every row there is ✅ or ➖. Some things real cards do have no rule number of their own: they are just effect wording. Those are listed here; every one found so far is done, and a new family that real cards need goes here first.

| Effect | Example wording | What it needs |
|---|---|---|
| ~~Giving a keyword~~ | "This Character gains [Blocker] during this turn" | **Done in Phase 6 step 3:** `Effect.Gain`, `PermanentEffect.Gains`, read through `keywordsOf` |
| ~~"Can't" effects with a duration~~ | "can't attack", "can't block", "can't be K.O.'d" (10-2-1-3) "until the end of your opponent's next turn" | **Done in Phase 6 step 3:** `Effect.Forbid`, `PermanentEffect.Cant`, `Effect.ForbidPlayer`, read through `cant` and `cantPlay`; fixed `Expiry`s |
| ~~Giving DON!! by effect~~ | "Give up to 1 rested DON!! card to your Leader" | **Done in Phase 6 step 5:** `Effect.GiveDon` |
| ~~Changing DON!! state~~ | "Set up to 2 of your DON!! cards as active", "Rest 1 of your opponent's DON!! cards" | **Done in Phase 6 step 5:** `Effect.SetDonActive`, `Effect.RestDon` |
| ~~Power per count~~ | "+1000 power for every 2 cards in your hand" | **Done in Phase 6 step 6:** `Effect.PowerPerCount`, `PermanentEffect.PowerPerCount` |
| ~~Choosing a player or a number~~ | "Your opponent chooses …", "choose a cost" | **Done in Phase 6 step 8:** `Effect.ChooseOne`, `Choose.number`, `Choose.one`, `Choose.player`, `Effect.By` |

### Code-level issues

| # | Issue | Why it matters |
|---|---|---|
| C1 | ~~The engine couldn't pause in the Refresh, Draw or DON!! phase.~~ **Fixed:** since 4d step 1 it pauses in the End Phase and the internal battle steps, and since Phase 6 step 4 in the Refresh Phase too, for "at the start of your turn" effects (`finishRefresh`). The Draw and DON!! phases have no auto effects to wait for. | `proceed` holds every point the game moves past by itself; a new one goes there. |
| C2 | ~~`GameState.seed` is stored but never read after setup.~~ **Fixed:** the mulligan reads and advances it, and `withRng` is the single way to use it mid-game. | Any new mid-game randomness (shuffle after a search, random effects) must go through `withRng`. |
| C3 | ~~Replays depend on `scala.util.Random.shuffle`.~~ **Fixed:** the engine's own SplitMix64 + Fisher–Yates (`Rng`), pinned by golden tests. | Replays now survive Scala/JDK upgrades. Changing `Rng` breaks every old replay, and the golden tests in `RngTest` catch that. |
| C4 | **Only cards in play have identity.** Hand, deck, trash and Life hold card definitions (Life as `InLife(card, faceUp)`), and actions name cards by card number. | Fine while copies are identical, which the rules make them: an effect that follows one copy out of play would need identity there. |
| C5 | ~~**Point of view is partly hard-coded.**~~ **Not an issue any more:** `damageLeader` and `playCounter` are battle steps, where the defender is always the turn player's opponent (7-1). Effects take their owner from their targets (`Chosen`) or a `Side`, and effect damage uses `Effect.DealDamage(side, n)`. | — |
| C6 | ~~Silent fallbacks: `powerOf` returns 0 for an unknown instance id, and `showRef` prints the raw id.~~ **Fixed:** `powerOf` returns `Option[Int]`, `resolveBattle` follows 7-1-3-1-3, and the driver shows `<missing …>`. | Internal helpers like `removeFirst` and `koCharacter` still do nothing for an unknown card. That's safe today because every caller checks the card first. Effects in Phase 4 must check their targets the same way. |
| C7 | ~~**Statuses never expire.** `Status` has 4 cases, only `CantAttack` is read, and nothing ever removes a status.~~ **Fixed in Phase 6 step 3:** `Status` is gone; effects with a duration are `Modifier`s (power, keywords, "can't") with a fixed `Expiry`, removed at the End of the Battle, in the End Phase or in the Refresh Phase (`expire`). | Durations like "until the start of your next turn" work. |
| C8 | ~~`legalActions` and `step` validate separately, and only *legal ⇒ accepted* is tested.~~ **Fixed:** `DeterminismTest` also checks *illegal ⇒ rejected* over about 291,000 generated actions. | They still validate separately, but any drift now fails a test. New `Action` cases must be added to `candidateActions`. |
| C9 | ~~**No public API boundary.** Every helper is a public top-level `def` in `optcg.engine`.~~ **Fixed in Phase 7:** every engine function and internal type is `private[optcg]`; a client outside `optcg` gets `optcg.api`, the model and the view types. `BoundaryTest` fails on a new public definition. | The driver, docs and tests are inside `optcg`, so they still could use internals; the driver plays through `Game` anyway. |
| C10 | ~~**Perfect information.** `GameState` holds everything, including hands and deck order, and the driver shows both boards plus the acting player's hand.~~ **Fixed in Phase 5:** each player gets a `PlayerView` (`viewFor`) with only what the rules let them see, the engine never skips a question because of secret cards, and the driver shows only views. | A bot, a network client or a UI gets a view, never the state. See [Per-player views](#per-player-views). |
| C11 | ~~**Replay log is `toString` output.**~~ **Fixed in Phase 7:** a protocol session's input lines are its replay (`Start` carries the seed and both deck lists), as JSON. The text driver still prints its history with `toString`. | A replay is only valid for the engine version that recorded it. |
| C12 | An empty `project/` directory is left over in the root. | Harmless (git ignores empty directories). It can be deleted. |
| C13 | ~~**Repeated "pick a few" logic.**~~ **Fixed in cleanup step 3:** `Selection[A]` holds the rule once, for targets and card positions alike. | — |
| C14 | ~~**Legality written twice.**~~ **Fixed in cleanup step 4:** one `payFromHand`, action lists built from the same checks `step` uses, one `wrongMoment`. `DeterminismTest` still checks both directions. | — |
| C15 | ~~**`Engine.scala` is about 500 lines.**~~ **Fixed in cleanup step 7:** split by topic (`Battle`, `Play`, `Power`, and later `Values`, `Replacements`, `EffectsOnEffects`, `Loops`). | — |
| C16 | **The loop history is heavy.** `GameState.loops` keeps two whole positions (states with renamed ids) for every decision of the turn. | Fine for play. In long AI runs it costs memory and copying: it could keep only what the loop rule compares (the decider's view of each position, or a hash checked against the full position on a match), or only positions that can come back. Measure first. |
| C17 | ~~**Using a Character as a counter emits no event.** The card goes from hand to trash and a power modifier is added, but `playCounter` returned no event (found while writing the API's golden events).~~ **Fixed:** `GameEvent.CounterUsed(player, card, target, amount)`, with the counter as changed by effects; the driver logs it ("P2 counters with …"). | Nothing listens for it yet; a "when you use a counter" timing would. |

### Cleanup plan

**Where it comes from.** C13–C15 were spotted while reading `pendingStep`; on 2026-11-10 the whole engine, model and driver (about 2,800 lines) were read for the same kind of thing. The large blocks mostly come from a few root causes:

- **Three kinds of card in play are stored three ways.** The Leader's state is loose fields on `Player` (`leaderRested`, `leaderDon`), Characters are `CardInPlay`, the Stage is `StageInPlay`. So every "the card at this `CardRef`" lookup is a three-way match: the compiler listed 22 when Stages were added (`cardAt`, `isRested`, `abilitiesOf`, `donGivenTo`, `keywordsOf`, the power functions, `rest`, `attachDon`, `returnOneDon`, `showRef`, …).
- **The card kinds share almost nothing.** `Card` only has id, name, colors and types, so `triggerOf`, `costOf`, `categoryOf`, `attributesOf` and `cardText` each match on the kind to dig out the rest.
- **Every `Pending` question repeats who answers and what runs next** (`chooser`, `rest`), so `decider` and `andThen` are 9-case matches returning the same field, and three "pick a few" questions copy the same checks (C13). `Outcome(state.copy(pending = Some(...)))` appears 17 times.
- **Validation is written twice** (C14), and "find the card in hand, check its cost, pay" three times (`playCharacter`, `playStage`, `activateEvent`), with their action lists repeating the filter. `mainStep`, `battleStep` and `pendingStep` each repeat the same "wrong moment" error groups.
- **`Effect` mixes card effects, targeted effects and internal steps**, so `applyTo` ends with a 13-case "these have no targets" list.

**The steps.** One commit each, in this order. None changes behaviour: the property tests (every listed action accepted, every other one rejected, determinism, the invariants) must pass untouched, and a few planted bugs per step check the tests still bite. Sizes are estimates.

| # | Step | What it removes | Saving | Risk | Status |
|---|---|---|---:|---|---|
| 1 | **Small things** | the twin `isFirstTurn` / `isFirstPlayerFirstTurn`; `.noEvents` (`attachDon` and `playCounter` return `Outcome` like the rest); `continueAfter` (`resolveList` checks for game over itself); two of the three predicate-to-English switches in the driver become one; the `events(s, a)` helper copied into 14 test files | 40–60 lines | low | ✅ `331c7fb` (−15 engine/driver lines, −32 test lines) |
| 2 | **Shared members on `Card`** | `abilities`, `permanents`, `trigger`, cost on the trait (defaults for kinds without them): `triggerOf`, `costOf` and friends become field reads, `cardText` one expression | 30–40 | low | ✅ `1ec2d4e` (−15 lines) |
| 3 | **`Pending(decider, question, rest)`, `Selection[A]`, `ask`** (C13) | `decider` / `andThen`, the six copies of the "pick a few" checks, the 17 `copy(pending = …)` | 60–80 | medium | ✅ `a7ae573` (−20 lines) |
| 4 | **Validation once** (C14) | one `payFromHand`, action lists built from the same check `step` uses, one `wrongMoment(state, action)` | 40–60 | medium | ✅ `d76d7ca` (+12 lines, see below) |
| 5 | **`TargetedEffect`** | the 13-case list in `applyTo`; `ChooseTargets` only holds effects that can target | 20–30 | low | ✅ `75d4d1e` |
| 6 | **Generic `InPlay[C]`** for the Leader, Characters and the Stage | about 20 three-case lookups become one `inPlay(p, ref)` and one `updateInPlay`; a new kind of card in play touches 2 functions instead of 22 | 70–100 | high: 13 test files use the Leader's fields | ✅ `bff23b5` |
| 7 | **Split `Engine.scala`** (C15) | dispatch, battle, playing and power in their own files; `updatePlayer` / `opponent` out of `Phases.scala` | 0 (moves) | low | ✅ `896b8c1` |

The goal is one source of truth for each rule and each kind of thing, so a new kind of card, question or targeted effect touches one place. Fewer lines are a side effect, not the aim; a step may even add a few.

---

## Deck validation

A game can only start with a legal deck, and an illegal deck reports every problem at once (R4, `d816d83`).

### The rules

| Rule | Text | Engine check |
|---|---|---|
| 5-1-2 | 1 Leader, a deck of **exactly 50** cards, 10 DON!! | `cards.size == 50` |
| 5-1-2-1 | the deck holds only Characters, Events and Stages | the type system: `Deck(leader, List(leader))` doesn't compile |
| 5-1-2-2 | "Cards of a color not included on the Leader card cannot be added" | `card.colors.subsetOf(leader.colors)` |
| 5-1-2-3 | max 4 cards with the same **card number** | count by `Card.id` |
| 5-1-2-4 | card text can replace these rules | not yet. In 4g, `MaxCopies` becomes `maxCopies(card, deck)` |

- **Multicolor cards:** 2-3-5 treats a multicolor card as *every* one of its colors. A Red/Green card is also Green, so it can't go in a mono-Red Leader deck. A Red/Green Leader accepts Red, Green and Red/Green cards. The check is `subsetOf`, not "shares a color".
- **Card numbers:** the copy limit counts card numbers (2-14-2), not names. `Card.id` must stay the card number (e.g. `OP01-016`), which alternate arts share.

### Design

```mermaid
flowchart LR
  d["Deck<br/>(leader, List[DeckCard])"] --> f["ValidDeck.from"]
  f --> e["deckErrors(deck)"]
  e -->|"Nil"| ok["Right(ValidDeck)"]
  e -->|"errors"| bad["Left(List[DeckError])"]
  ok --> ng["Setup.newGame(ValidDeck, ValidDeck, seed)"]
```

1. **`type DeckCard = Character | Event | Stage`** (a Scala 3 union type), and `Deck.cards: List[DeckCard]`. A Leader in a deck becomes a compile error. `Player` zones stay `List[Card]`.
2. **`engine/DeckRules.scala`:**
   - `enum DeckError { WrongSize(actual), WrongColor(cardId, colors), TooManyCopies(cardId, count) }`.
   - `deckErrors(deck): List[DeckError]` checks size, then colors, then copies, and returns *all* errors instead of stopping at the first. Errors are reported once per card number, in the order the cards first appear (`distinctBy(_.id)`, not `groupBy`, whose `Map` order is arbitrary).
3. **Parse, don't validate:** `final case class ValidDeck private (deck: Deck)`. The private constructor also hides `apply` and `copy`. The only way to get one is `ValidDeck.from(deck): Either[List[DeckError], ValidDeck]`.
4. **`Setup.newGame(deck1: ValidDeck, deck2: ValidDeck, seed)`**, so the engine can never start a game with an illegal deck. The driver validates `SampleDecks.red` and prints the errors if it's illegal.

### Tests

`DeckTest` covers each rule and also checks two things at compile time with munit's `compileErrors`:
- A Leader in a deck doesn't type-check.
- A `ValidDeck` can't be built or `copy`-ed by hand.

These assertions match on the compiler's error text, and a control snippet must compile. Without that, a typo in a snippet would also "fail to compile" and the test would pass by accident.

The test helper `EngineSuite.valid(deck)` fails the test loudly if a fixture deck is illegal.

**Not in scope:** ban lists belong to a tournament format, not the rules. Add them later as a parameter (`deckErrors(deck, banned)`) if needed.

---

## Phase 4 plan: effects

**Goal:** real cards with abilities work, the game stays deterministic, and every step is tested.

**Rule:** each sub-step leaves the game playable with all tests green. Refactors happen in the sub-step that first needs them, not all up front.

### The three core ideas

**1. Effects are data, interpreted by the engine.** *(Done in 4c: see `model/Ability.scala` and [Events and triggered abilities](#events-and-triggered-abilities). The sketch below was the original plan. Costs, once-per-turn and `MayDo` are still to come in 4d/4e.)* A card's text becomes values:

```scala
enum Timing:
  case OnPlay, WhenAttacking, OnBlock, OnKO, ActivateMain, Main, Counter, Trigger, EndOfYourTurn

enum Effect:
  case Draw(n: Int)
  case PowerMod(target: Target, amount: Int, until: Duration)
  case KO(target: Target)
  case Both(first: Effect, second: Effect)
  case MayDo(effect: Effect)

case class Ability(timing: Timing, effect: Effect,
                   cost: Cost = Cost.Free, condition: Condition = Condition.Always,
                   oncePerTurn: Boolean = false)
```

One `resolve(state, source, effect)` function interprets them. Why data and not lambdas (`GameState => GameState`)? The determinism tests compare whole states with `==`, and for functions `==` only compares references. Data can also be printed, logged, saved in replays, and loaded from files.

**2. One general pending decision.** *(Done in 4d: `Pending` with `YesNo`, `ChooseTargets` and `OrderTriggers`, plus a `Continuation`; see [Events and triggered abilities](#events-and-triggered-abilities). The sketch below was the original plan.)* `Battle` already pauses the game waiting for a player, so generalize it:

```scala
enum Pending:
  case Battle(...)                                    // today's battle, grown into steps
  case ChooseTargets(chooser: PlayerId, candidates: List[CardRef], upTo: Int, andThen: TargetedEffect)
  case YesNo(chooser: PlayerId, effect: Effect)
```

`andThen` stores the rest of the effect as data, so resolution can pause and continue on the next `step`. `legalActions` and `actingPlayer` then just read the pending decision.

**3. Modifiers with durations.** *(Done in 4c step 1.)* "+2000 power this turn" is a `Modifier(owner, target, amount, until)` in `GameState.modifiers`. `powerOf` adds them up. `ThisBattle` modifiers expire at the End of the Battle (7-1-5), and `ThisTurn` ones in the End Phase (6-6-1-3). Counters are `ThisBattle` modifiers. Modifiers on a card that left the field are dropped (3-1-6). The DON!! bonus stays separate, because it follows the DON!! cards, not an effect.

### Effect pipeline

Implemented: the main path in 4c, the "needs a choice" branch in 4d.

```mermaid
flowchart TD
  act["Action"] --> stp["step"]
  stp --> rule["apply the rule<br/>(play, attack, KO, damage, ...)"]
  rule --> ev["game events<br/>CardPlayed, AttackDeclared, CharacterKOd, ..."]
  ev --> trig["collect matching abilities<br/>timing + condition + once-per-turn"]
  trig --> q["effect queue<br/>turn player's effects first"]
  q --> res{"next effect<br/>needs a choice?"}
  res -->|no| apply["resolve effect: new state"]
  apply --> more["may raise more events"] --> trig
  res -->|yes| pend["store Pending + continuation,<br/>return state to caller"]
  pend -. "next step: the player's choice" .-> res
  q -->|"queue empty"| back["back to Main or the battle step"]
```

### Battle steps (Block and Counter since 4b)

```mermaid
stateDiagram-v2
  [*] --> AttackStep: Attack action
  AttackStep --> BlockStep: When Attacking effects resolved
  BlockStep --> CounterStep: Block(instanceId) or NoBlock
  CounterStep --> DamageStep: NoCounter
  DamageStep --> EndOfBattle: damage or KO, life Trigger check
  EndOfBattle --> [*]
```

### Sub-steps and how each is tackled

| Step | Scope | How | Refactors it pulls in | Tests |
|---|---|---|---|---|
| **4a** ✅ | Keywords: **Rush**, **Double Attack**, **Banish** (`bf12fea`) | `enum Keyword` and `keywords: Set[Keyword] = Set.empty` on `Character` and `Leader`. Rush: `attackers` allows `playedThisTurn` when the card has Rush (the turn ≤ 2 rule still applies). Double Attack: 2 damage, one point at a time. Against 1 life it takes the card but doesn't win. Banish: the life card goes to the trash, not the hand. | none | one suite per keyword, plus keyword cards in the random-playout deck |
| **4b** ✅ | **Blocker** and battle steps (`035c6e8`), plus **Unblockable** | `Battle` gets a `step` field (Block → Counter). In the Block step the defender may rest an active Blocker to become the new target. New actions are `Block(instanceId)` and `NoBlock`. | `actingPlayer`/`legalActions` switch on the battle step | blocker redirects the attack, rested blockers can't block, `CantBlock` status |
| **4c** ✅ | Triggered abilities with **no choices** ([On Play] draw, [When Attacking] +1000), plus permanent power effects | see [4c in detail](#4c-in-detail) | Modifiers with durations (done: step 1). Pausable phases (C1) are **not** needed yet and move to 4d. | see the plan |
| **4d** ✅ | **Choices**: "you may …", "K.O. up to 1 …", chosen targets on either side, the order of simultaneous triggers | see [4d in detail](#4d-in-detail) | `Pending` with a continuation; pausable phases and battle steps (C1); owner-aware helpers (C5) | see the plan |
| **4e** ✅ | **Costs, once per turn, [Activate: Main], deck and hand effects** | see [4e in detail](#4e-in-detail) | Instance ids outside the board (C4) only if a cost needs them | see the plan |
| **4f** ✅ | **Events**, **Stages**, life **[Trigger]** | see [4f in detail](#4f-in-detail) | a place for a card that's in no area (10-1-5-3); damage that can pause | see the plan |
| **Cleanup** ✅ | **No new behaviour:** the seven steps of the [cleanup plan](#cleanup-plan) (C13–C15 included) | see the plan | none | the existing property tests and planted bugs |
| **4g** ✅ | **Card catalog and deck lists** | see [4g in detail](#4g-in-detail) | none | see the plan |

4a–4g and the [cleanup](#cleanup-plan) are done, plus card identity (types and attributes): **Phase 4 is complete.** [Phase 5](#phase-5-plan-per-player-views), per-player views, followed and is done too. Later candidates: the ❌ rows in [All rules](#all-rules), the [card effects not supported yet](#card-effects-not-supported-yet), and the ideas in [Beyond Phase 7](#beyond-phase-7).

### 4c in detail

**Scope:** abilities that need **no player decision**. Anything with "may", "up to" or "choose" is a decision (8-1-2, 8-4-4) and waits for 4d. So 4c adds **no new actions**, and `legalActions`, `candidateActions` and the driver menu stay unchanged.

**Rules that shape it** (v1.2.1):

| Rule | Says | Design consequence |
|---|---|---|
| 8-1-3-1 | auto effects fire each time their event happens | triggers come from game events |
| 8-1-3-1-3 | no activation if the source card moved areas first | check that the source is still in play before activating |
| 10-2-17 | [On K.O.] activates on the field and resolves from the trash | snapshot the card at K.O. time, and check conditions on the snapshot |
| 3-7-6-1-1, 10-2-1-3 | trashing to make room isn't a K.O. | no [On K.O.] there |
| 8-6-1, 8-6-1-1 | the turn player's effects first. New triggers wait for the pending ones | a first-in, first-out queue: new triggers go to the back, turn player's first in each batch |
| 8-6-2 | triggers during damage resolve after all damage | events are collected after the rule finishes |
| 7-1-1-3, 10-2-16 | [When Attacking], then [On Your Opponent's Attack], resolve before the Block Step | `attackWith` resolves triggers, then decides whether to pause for blocks |
| 6-6-1-1 → 6-6-1-3 | [End of Your Turn], then [End of Your Opponent's Turn], then "this turn" effects end | that exact sequence in `enterPhase(End)` |
| 9-1-2 | rule processing is immediate | check for deck-out after each resolved effect |
| 8-1-3-3 | permanent effects apply all the time while valid | permanent power effects are calculated in `powerOf`, not triggered |

**Data:** `Timing` (OnPlay, WhenAttacking, OnOpponentsAttack, OnBlock, OnKO, EndOfYourTurn, EndOfOpponentsTurn), `Target` (This, YourLeader, AllYourCharacters), `Effect` (Draw, PowerMod, All), `Condition` (Always, DonAtLeast, YourTurn, OpponentsTurn). `Ability(timing, effect, condition)` goes on `Character` and `Leader` as `abilities: List[Ability] = Nil`. Effects are data, not functions.

**Decided design:**
- **Events are returned, not stored.** Functions that emit events return a small Writer-style `Outcome(state, events)`. A public `stepWithEvents(state, action)` returns that `Outcome` for a GUI, network server or AI. `step` stays as a wrapper that drops the events. Why:
  - every future consumer needs events *out* of `step` (animations, game log, network updates, AI rewards)
  - the state stays exactly "the position", so equality stays meaningful for AI search and caching
  - functions that emit events are visible in their types
  - there's no "remember to clear the list" bug to guard against
- **The trigger queue lives in `GameState`.** 4d must pause halfway through resolution and continue on the next `step`, and only the state survives between steps. It also keeps every decision point fully described by the state, which RL training relies on. Outside 4d's pauses, the queue is empty between steps.
- **Former deviation, fixed in 4d step 5:** 4c resolved one player's simultaneous triggers in a fixed order (leader first, then board order) instead of the player's choice (6-6-1-1-3).
- **Pausing phases (C1) moves to 4d.** Triggers with no choices can resolve inside `enterPhase(End)`.
- **No loop guard yet.** Draw and PowerMod can't trigger anything (11-1). It's needed once effects can play or K.O. cards.

**Sub-steps:**

| # | Step | Status |
|---|---|---|
| 1 | **Modifiers:** `Modifier`/`Duration`/`GameState.modifiers` replace `Battle.boosts`. Expiry at the End of the Battle and in the End Phase. Stale modifiers dropped (3-1-6). | ✅ `f9ea842` |
| 2 | **Machinery + [On Play] Draw:** the `Ability`/`Effect`/`Timing`/`Condition` data, `Outcome`, `GameEvent`, `GameState.queue`, `resolveTriggers`, `stepWithEvents` | ✅ `100a79c` |
| 3 | **Attack timings + PowerMod:** [When Attacking] → [On Your Opponent's Attack] → Block decision, [On Block], PowerMod on This/YourLeader/AllYourCharacters, [DON!! xX]/[Your Turn] conditions | ✅ `a1c8e73` |
| 4 | **[On K.O.]:** snapshot at K.O. time, resolved from the trash, not on a rule trash | ✅ `7720a28` |
| 5 | **End of turn:** the End Phase sequence 6-6-1-1 → 6-6-1-3 | ✅ `a62be7e` |
| 6 | **Permanent power effects:** "[DON!! x1] [Your Turn] +1000", calculated in `powerOf` | ✅ `650824f` |
| 7 | **Decks, driver, README:** ability cards in the sample and random-playout decks, `showAbility` text, docs | ✅ `110ea4e` |

---

### 4d in detail

**Goal:** effects that need a player's decision: "you may …" (8-1-2), "K.O. up to 1 of your opponent's Characters with a cost of 3 or less", "give up to 1 {Navy} Character −2000 power", and the order of a player's simultaneous triggers. Resolution has to stop partway through an effect, wait for that player, and continue on the next `step`, while staying deterministic and keeping `legalActions` exact.

**Rules that shape it** (v1.2.1):

| Rule | Says | Design consequence |
|---|---|---|
| 8-1-2 | "may" effects can be declined; without "may", an effect must be done to the extent possible | `May(effect)` asks yes/no; mandatory effects never ask |
| 8-4-4 | choices are made during resolution, when needed | resolution can stop partway and continue later |
| 8-4-4-1 | without "up to", choose as many as possible up to N; with "up to", 0 is allowed | each choice has a minimum and a maximum |
| 8-4-4-3 | no stated choice means the source card / the effect's player | `This`, `YourLeader` stay as they are |
| 6-6-1-1-3/4 | a player orders their own simultaneous End-of-turn effects | trigger order becomes the player's choice, which removes 4c's deviation |
| 10-2-1-1 | a K.O. by an effect is a K.O. | effect K.O.s go through `koCharacter`, so [On K.O.] fires |
| 8-1-3-1-1 | the auto-effect timings; none of them is "when chosen" | choosing triggers nothing, so a forced choice can be made automatically |

**Decided design:**
- **Pausing:** `GameState.pending: Option[Pending]`. A `Pending` holds the question, the chooser and a `Continuation(controller, source, remaining effects)`, which is the rest of the effect as data. The trigger queue, battle step and phase are already in the state, so after the answer, `pendingStep` runs the continuation and calls `runUntilDecision` again. That drains the queue, then `proceed` continues.
- **Pausable phases (C1):** a question during [When Attacking], [On K.O.] or the End Phase leaves the battle step or phase where it is. `proceed` waits until nothing is pending.
- **One target at a time:** `Select(owner, ref)`, then `DoneSelecting`, keeps `legalActions` small (no lists of subsets). Targets can be on **either side** (`Yours` / `Opponents` / `Either`).
- **Forced choices are made automatically** (`canAutoPick`): when the chooser must take every candidate, after restrictions are applied. Nothing can react to a choice itself (8-1-3-1-1), and reactions to the result still happen. No candidates means no question.
- **Order of simultaneous triggers:** when a player has two or more triggers from the same batch, they choose which resolves next (`ResolveFirst`).
- **Effects:** `May`, `KO`, `Rest`, `ReturnToHand`, and `PowerMod` on chosen targets, plus `Target.Choose(filter, count, upTo)` / `AllMatching(filter)`, where a `CardFilter` (side, kinds, predicates) is built on the card identity functions. Also `Condition.LeaderMatches` ("if your Leader has the {X} type").

**Sub-steps:**

| # | Step | Status |
|---|---|---|
| 1 | **Pausing + `May`:** `Pending`, `Continuation`, `pendingStep`, `Yes`/`No`, resumable resolution, relaxed invariants, driver prompt | ✅ `44da979` |
| 2 | **Filters + chosen targets:** `CardFilter`, `Predicate`, `Target.Choose`/`AllMatching`, `Select`/`DoneSelecting`, 8-4-4-1, auto-pick, `PowerMod` on chosen targets | ✅ `a29ed2c` |
| 3 | **K.O. / Rest / ReturnToHand by effect** (either side, C5) | ✅ `b35f91d` |
| 4 | **Leader conditions:** `Condition.LeaderMatches` | ✅ `d40d9b6` |
| 5 | **Order of simultaneous triggers** (`ResolveFirst`) | ✅ `7b4be4b` |
| 6 | **Decks, driver, README** | ✅ `1cf1ed5` |

**Not in 4d:** costs and "you may [cost]:" effects, once per turn, choosing from hand or deck (4e); Events, Stages, [Trigger] (4f); replacement effects (8-1-3-4); an infinite-loop guard (11-1).

### 4e in detail

**Goal:** abilities with costs, [Once Per Turn], [Activate: Main], and effects that work on the deck and hand. Searching the deck ("look at 5, add 1, put the rest at the bottom in any order") goes first, and must follow the deck rules exactly.

**Rules that shape the deck effects** (v1.2.1):

| Rule | Says | Design consequence |
|---|---|---|
| 3-2-2 | the deck is secret; nobody checks or changes its order unless told to | only effects look at or reorder it |
| 11-3-1, 11-3-2 | looking is for the effect's player only, and the cards stay in the deck while looked at | looked-at cards never leave the deck during decisions; the 50-card invariant holds at every step |
| 11-2-1 | a card moved from the deck to the hand must be revealed | a revealed event; the opponent sees which card |
| 8-4-4-2 | choosing from a secret area: a player may choose nothing even if a card matches | the "take" part of a search never forces a choice |
| 3-1-7, 3-2-3 | the owner orders cards placed together; deck cards move one at a time | the rest go to the bottom (or top) one card at a time in the owner's order; the last one placed ends deepest (bottom) or on top (top) |
| 3-1-8 | the other player can't see that order | noted for per-player views (C10) |

**Sub-steps:**

| # | Step | Status |
|---|---|---|
| 1 | **Deck effects:** `LookAtTop(n, take, rest)` (search with a filter on cards outside play; the rest to the bottom, the top or the trash, ordered by the owner), `TrashFromTop(n)`; `Pick` / `PlaceNext` decisions; revealed and deck events; the completeness property covers them | ✅ `f348571` |
| 2 | **Choosing from hand:** "trash 1 card from your hand", and other hand choices as effects | ✅ `56fc5fa` |
| 3 | **Playing a card by effect:** "play up to 1 Character card with a cost of 3 or less from your hand / trash", through `placeCharacter` so [On Play] fires; on a full board, the 3-7-6-1 choice of which Character to trash | ✅ `168abcb` |
| 4 | **Costs:** a `Cost` ADT (rest this card, ① rest DON!!, DON!! −X, trash from hand, …), "you may [cost]: effect", 8-3-1-3 (all of the cost or nothing) | ✅ `59b24f5` |
| 5 | **[Once Per Turn]** (10-2-13): per card instance and ability, reset each turn; a card that leaves and returns is new (10-2-13-4) | ✅ `6a39747` |
| 6 | **[Activate: Main]** (6-5-4, 10-2-2): an `Activate` action, listed only when the cost can be paid, the conditions hold and the once-per-turn use is left | ✅ `a456593` |
| 7 | **Decks, driver, README:** 4e cards in the sample deck, every decision kind required by `SampleDeckTest` | ✅ `01deb10` |

### 4f in detail

**Goal:** the last two card categories become playable (closes R7), and life cards can be revealed for their [Trigger] instead of going to the hand.

**Rules that shape 4f** (v1.2.1):

| Rule | Says | What it means for the engine |
|---|---|---|
| 2-2-5, 2-7-3 | Event: reveal it, rest DON!! equal to its cost, trash it, then resolve its effect | the Event is already in the trash while its effect asks questions |
| 2-2-6, 2-7-4 | Stage: reveal it, rest DON!! equal to its cost, play it | paid like a Character |
| 2-8-2 | text on a Leader, Character or Stage only works in its own area | abilities and permanent effects only come from cards in play ([On K.O.] is the stated exception) |
| 2-11 to 2-11-2 | [Trigger] can be activated instead of adding the life card to hand | a `trigger` on Characters, Events and Stages |
| 3-7-5 | a card placed in the Character area enters active unless the effect says otherwise | played Characters are active, by action or by effect (including a [Trigger]) |
| 3-8 to 3-8-5-1 | one Stage area; a Stage enters active; a new Stage trashes the old one first | `Player.stage`; replacing a Stage is a rule trash, not a K.O. |
| 4-6, 4-6-2 to 4-6-3-1 | damage moves the top life card once per point; a life card with [Trigger] taken this way may activate it, unless it can't go to the hand | a question for every life card, with a [Trigger] or not, so a pause doesn't give the card away (C10); "activate" only for a card with one |
| 6-5-3, 6-5-3-1 | in Main: play Characters and Stages, activate [Main] Events | one action per kind of card |
| 6-5-4, 6-5-4-1 | the turn player activates [Main] and [Activate: Main] effects | `Activate(ref, index)` and `ActivateEvent(cardId)` in the Main Phase |
| 7-1-3-1-2 | pay for and trash a [Counter] Event | `ActivateEvent` in the Counter Step, paid with the defender's active DON!! |
| 7-1-4-1-1-2 | otherwise the top life card goes to the hand, or its [Trigger] is activated | one life card at a time, so a [Trigger] can pause the damage |
| 8-4-2 | activating an Event: trash it, then do its effect | — |
| 8-5 to 8-5-4 | using an Event is "card activation", not "effect activation" | an `EventActivated` event for "when you activate an Event"; the card can be used even if its effect's cost can't be paid |
| 8-6-2 | effects due during damage wait until all damage is done | the queue never resolves while a decision is pending |
| 8-6-2-1 | a [Trigger] pauses damage processing | damage becomes resumable, one life card at a time |
| 10-1-5, 10-1-5-1 to 10-1-5-3 | [Trigger]: reveal it and activate it instead of taking the card, or don't; the card is in no area while it resolves, then trashed | a question per life card (every one, Phase 5); a place outside every zone that the 50-card count includes; "Play this card" is the "unless otherwise specified" |
| 10-2-3, 10-2-3-1, 10-2-3-1-1 | [Main] Events: Main Phase, not in battle (or when a [Trigger] says so) | `ActivateEvent` only in the Main Phase with no battle open; a [Trigger] can activate it without paying (10-2-3-1-1) |
| 10-2-4, 10-2-4-1 | [Counter] Events: only in the opponent's Counter Step | in a battle `ActivateEvent` is the defender's; the Block Step and the Main Phase refuse a [Counter] |

**Design:**
- **Events:** `Event(…, abilities, trigger)`. New timings `Timing.Main` and `Timing.Counter`; extra costs ("You may trash 1 card: …") use `Ability.cost`, the card's own cost is always DON!! rested (2-7-3). One action, `ActivateEvent(cardId)`: in the Main Phase it uses [Main], in the Counter Step [Counter], paid with the defender's active DON!!. An `EventActivated` event marks card activation (8-5).
- **Stages:** `Stage(…, abilities, permanents, trigger)` and `Player.stage`, played with `PlayStage(cardId)`. A Stage gets `CardRef.Stage(instanceId)`, so costs ("rest this Stage"), [Once Per Turn] and `Activate` work unchanged, and a new Stage is a new card (3-1-6). Today `ownCards` means both "cards in play" and "cards with power"; it gets split: `cardsInPlay` includes the Stage (abilities, refresh), `ownCards` stays Leader and Characters (DON!!, counters, attacks, power).
- **[Trigger]:** a `trigger` on Characters, Events and Stages. Leader damage goes one life card at a time and can stop for a question (`Pending.LifeTrigger`, answered with `Yes` / `No`). On Yes the card is revealed and held outside every zone while its effect resolves (10-1-5-3), then trashed unless the effect moved it; the 50-card property counts it. Then the rest of the damage continues (8-6-2-1). Banish never asks (10-1-3-1).
- **[Trigger] effects that need the card:** `PlayThis` ("Play this card", through `placeCharacter`, so [On Play] and the full-board choice work) and `ActivateThisMain` ("activate this card's [Main]", 10-2-3-1-1).

**Sub-steps:**

| # | Step | Status |
|---|---|---|
| 1 | **[Main] Events:** model, `ActivateEvent` in the Main Phase, the 2-7-3 order, `EventActivated`, extra costs, effects that ask questions | ✅ `e9bd4bf` (with `AddDon`) |
| 2 | **[Counter] Events:** the same action in the Counter Step, the defender's active DON!!, "+2000 during this battle" with a chosen target, alongside counter cards | ✅ `fbdf5d8` |
| 3 | **Stages:** the Stage area, `PlayStage`, replacing (3-8-5-1), `CardRef.Stage`, refresh, Stage abilities and permanent effects | ✅ `6197434` |
| 4 | **Life [Trigger]:** damage one card at a time, the question, the card outside every zone, Banish, Double Attack asking twice in order, 8-6-2 | ✅ `003fe37` |
| 5 | **[Trigger] effects that use the card:** "Play this card", "activate this card's [Main]" | ✅ `24f07b7` |
| 6 | **Decks, driver, README:** Events, a Stage and [Trigger] cards in the sample and random-playout decks, `candidateActions`, prompts and card text | ✅ `9464085` |

**Not in 4f:** effect damage ("deal 1 damage") and its [Trigger]; replacement effects (8-1-3-4); the "when you activate an Event" timing itself (only the event is emitted); [Rush: Character] (10-1-6-1); R8 (7-1-2-3).

**Decided:** `Effect.AddDon` ("add up to 1 DON!! from your DON!! deck", common on [Trigger]s and Events) is part of step 1, and Stages come before [Trigger].

### 4g in detail

**Goal:** cards come from a catalog and decks from text, instead of Scala values built in the driver and tests. The driver plays the decks you give it.

**Decisions:**
- **Cards are Scala, in sets** (`CardSet`), collected into a `Catalog`. A card is checked when compiling: a misspelled type, effect or keyword doesn't build. Only cards in the catalog exist.
- **Decks are text**, in the format of the first simulator and the deck builders that export to it: one `countxCARDNUMBER` per line (`4xOP12-108`). The parser only reads counts and card numbers and looks each one up in the catalog: an unknown number is an error with its line number, never a made-up card. The Leader is the line whose card is a Leader (count 1), wherever it is. `ValidDeck` then checks construction as before.
- **Art variants:** some deck builders add `_p1`, `_p2`, … to a card number for an alternate art. Anything after `_` is dropped, and copies are counted by card number (2-14-2), so `2xOP01-016` and `2xOP01-016_p1` are 4 copies. Card numbers in the catalog can't contain `_`. Which art a copy uses only matters to a GUI and would be kept there, never in the engine.
- **Card data:** the repo keeps its own example cards. Official card lists and texts aren't written out here (see "Card data rights" below); a set of real cards is added the same way as `ExampleSet`.

**Sub-steps:**

| # | Step | Status |
|---|---|---|
| 1 | **Catalog:** `CardSet`, `Catalog` (built only through `Catalog.from`: malformed or duplicate card numbers, all at once; `find`), the example cards as set `EX`, `Sets.all` | ✅ `807281f` |
| 2 | **Deck lists:** the `NxCARDNUMBER` parser over the catalog, `_pN` art suffixes, Leader detection, line-numbered errors, then `ValidDeck`; the sample deck as a deck-list file | ✅ `0afa8e0` |
| 3 | **Driver:** both decks from files on the command line, the sample deck by default | ✅ `0141e9a` |
| 4 | **Deck-construction text (5-1-2-4):** a per-card copy limit plugs into `MaxCopies` | ✅ `5b29077` |
| 5 | **Effect gap list:** effect families real cards use that the engine doesn't support yet, as rows in the rule list | ✅ `44c7c85` |
| 6 | **README:** a 4g summary, 4g and Phase 4 marked done | ✅ |

## Phase 5 plan: per-player views

**Goal:** each player gets a *view* of the game: everything the rules let them see, and nothing else (C10). The engine itself won't face users. An API in front of it will send views to GUIs, AIs and other clients, and step the real state with the actions they send back. The view is the only thing that should ever leave the engine.

```scala
val v = viewFor(state, P2)   // all a bot or client ever gets
val a = bot(v)               // picks from v.legal
step(state, a)               // the API keeps the real state and steps it
```

**What each player may see:**

| Thing | Owner sees | Opponent sees | Rule |
|---|---|---|---|
| Leader, Characters, Stage, trash, DON!!, the battle, power changes, triggers waiting | ✅ | ✅ | 3-1-5: open areas |
| Hand | the cards | the count | 3-4-2, 3-4-3 |
| Deck, Life | the count | the count | 3-2-2, 3-10-2, 3-1-4 |
| Cards looked at in a search | the cards | the count | 11-3-1 |
| The order of cards placed on the deck | the order | nothing | 3-1-8 |
| The seed | ❌ | ❌ | it would predict every later shuffle |

Events don't change: they already carry no hidden information (a draw says how many, damage says how many life cards; every event that names cards names open or revealed ones, 11-2-1). Only the state leaks today.

**Decisions:**
- **A separate type, not a blanked-out state.** A client gets a `PlayerView`, never a `GameState`. The compiler then stops it from reading the opponent's hand or stepping a view. A blanked `GameState` would need a placeholder "hidden card" that every engine function has to handle, and could be stepped by mistake.
- **`players` has the same shape as in `GameState`**, so card references (`CardRef.Leader` of a player, `Char(id)`) resolve the same way, and `Render` ports almost line by line.
- **One type for a zone seen by one player** (`Cards`: the cards, or only how many), used for hand, deck and Life alike. Face-up Life (3-10-2-1) later is just `Shown` for those cards.
- **One place decides what's secret in a question:** an exhaustive match over `Question` in `viewFor`. Four questions hide something from the other player: `Search` (the cards looked at), `PlaceCards` (which cards and their order), `ChooseCards` from a hand, and the life-card question (the card). The rest are open to both. A new `Question` won't compile until someone decides whether it hides anything.
- **Every life card asks.** Today the engine only pauses when the life card has a [Trigger], so the other player learns "that card has a [Trigger]" from the pause alone, and over a game that no-trigger cards never pause (perhaps the deck has no [Trigger] cards at all). A player at a table may look at any life card for as long as they like. So every life card taken by damage asks its owner. "Activate [Trigger]" is offered only for a card that has one, "add to hand" always. The other player sees the same question either way. [Banish] trashes the card without asking (10-1-3-1), which is public anyway.
- **A view is what you can see now, not what you remember.** A card revealed into the opponent's hand earlier is only counted afterwards. Remembering it is the client's job, from the events it already got.
- **The text driver shows only views**: the acting player's, through `viewFor(state, actingPlayer(state))`. So `Render` can't reach the opponent's hand. When the deciding player changes (e.g. the defender's Counter Step), it shows a "pass to P2, press Enter" screen before the new player's hand. That's for hot seat only; a real API decides itself who gets which view when.

**The types** (sketch):

```scala
// a zone as one player sees it: the cards, or only how many there are
enum Cards:
  case Shown(cards: List[Card])
  case Hidden(count: Int)

case class SideView(leader: InPlay[Leader], board: List[CardInPlay], stage: Option[StageInPlay],
                    trash: List[Card], don: Int, activeDon: Int, resolving: Option[Card],
                    hand: Cards, deck: Cards, life: Cards)

case class PlayerView(viewer: PlayerId, players: Map[PlayerId, SideView],
                      turn: PlayerId, phase: Phase, turnCount: Int, result: Option[GameResult],
                      battle: Option[Battle], modifiers: List[Modifier], queue: List[TriggerGroup],
                      acting: PlayerId, pending: Option[PendingView],
                      legal: List[Action]) // the viewer's legal actions; empty when it's not their move

enum PendingView:
  case Open(p: Pending)                                // the decider, or anyone when nothing in it is secret
  case Secret(decider: PlayerId, what: SecretQuestion) // the other player: who decides, and about what
```

**Sub-steps:**

| # | Step | Tests | Status |
|---|---|---|---|
| 1 | **Every life card asks:** the life-card question for every card taken by damage (not with [Banish]); "Activate [Trigger]" only when the card has one | a card without [Trigger] asks with only "add to hand"; [Banish] doesn't ask; [Double Attack] asks twice; existing tests that deal damage answer the question | ✅ `1dc8838` |
| 2 | **Zones:** `Cards`, `SideView`, `PlayerView`, `viewFor(state, viewer)` with `legal` | own hand shown, the opponent's only counted; decks and Life counted for both; no seed; `legal` is `legalActions` for the acting player and empty for the other | ✅ `a41ccc8` |
| 3 | **Questions:** `PendingView`, `SecretQuestion` | a search is open to the decider and only a count to the other; the same for the life card, trashing from hand and placing cards; target choices are open to both; the other player's view of a life-card question is the same with or without a [Trigger] | ✅ `15282bf` |
| 3b | **No skips that depend on secret cards:** from a secret area the engine skips a question only when the skip depends on public counts (an empty hand, an empty deck); otherwise it asks, offering only "Done" when nothing can be chosen. Found in step 3: a search with no match, placing identical cards, a hand with no matching card, and identical candidates were all decided without asking, which the other player could see | each former skip asks; a search with nothing to take, a hand with nothing to choose, placing identical cards; still no question for an empty hand or deck | ✅ `15282bf` |
| 4 | **Scramble test**, the main guard: for every state of 20 random games and both players, shuffle what that player can't see (the opponent's hand, deck and Life mixed together with their sizes kept, the viewer's own deck and Life, the seed) and check the view doesn't change | fails if any part of the view, `legal` included, depends on something hidden | ✅ `f1bf621` |
| 5 | **Driver:** `Render` takes a `PlayerView`; the driver shows the acting player's view, and a "pass to P2" screen when the deciding player changes | `RenderTest` on views; a secret question reads like "P2 is looking at the top 5 cards of their deck" | ✅ `53785a1` |
| 6 | **README and rule list:** C10 fixed; 3-1-5, 3-1-8, 11-3-1 ⚠️ → ✅; new rows 3-1-4, 3-2-2, 3-4-2/3-4-3, 3-10-2; a views section; a Phase 5 summary | `RulesTest` | ✅ |

**Phase 5 is complete.** What comes next isn't decided. The candidates: the ❌ rows in [All rules](#all-rules), the [card effects not supported yet](#card-effects-not-supported-yet), and the ideas in [Beyond Phase 7](#beyond-phase-7) (replay files, a bot, which can now be given a view, other front ends).

**Rules in Phase 5:**

| Rule | Says | What it means for the engine |
|---|---|---|
| 3-1-4 | how many cards each area holds is open to both players at any time | a secret area is still counted in every view |
| 3-1-5 | open areas are seen by both players, secret areas aren't | events say which cards both players saw (the trash is open); each player gets a view with the open areas in full and the secret ones counted |
| 3-1-7 | cards placed together: the owner decides their order | a question per card for the order, while 2 or more are left, identical ones too (C10) |
| 3-1-8 | the other player can't see that order | events carry only the count; the other player's view of the question too |
| 3-2-2 | the deck is secret; nobody checks or reorders it unless told to | only effects look at or reorder the deck |
| 3-4-2, 3-4-3 | the hand is secret to everyone but its owner | the hand's owner chooses cards from it; only the owner's view shows it |
| 3-10 to 3-10-2 | life is a secret area: face-down, nobody checks or reorders it; a card leaves from the top | damage takes the top card; a view only counts life, the owner's too |
| 8-3-1-3 | if any part can't be paid, none of it can | an unpayable ability isn't activated; nobody is asked if the public counts show it (DON!!, hand size, the card rested), otherwise "you may" is asked with only No, so the other player can't tell what the hand holds (C10) |
| 8-4-4-2 | from a secret area a player may choose nothing | hand and deck choices always allow 0; they're asked whenever the area has cards, even with nothing to choose (only Done), and never made for the player (C10) |
| 11-2-2 | a card revealed by an effect or cost is unrevealed again afterwards | — |
| 11-3, 11-3-1 | looking at secret cards is for the effect's player only | the other player's view of a search shows only how many cards |

**Known leaks that stay:** that a decision is pending, and who makes it, is visible to both players (a real table shows that too). A choice among cards in play that has only one answer is still made automatically: cards in play are open, so that tells nobody anything new. (Skips that depended on secret cards were a leak too; step 3b removes them.)

## Phase 6 plan: every rule

**Goal:** the engine follows every rule of the Comprehensive Rules (v1.2.1) and supports the card effects real cards are made of, so it's complete and accurate for play before any API is built on it. That's every ❌ and ⚠️ row in [All rules](#all-rules) (33 ❌ and 4 ⚠️ after R8 and R9), plus the [card effects not supported yet](#card-effects-not-supported-yet).

**Decisions:**
- **Rules and card-effect families both.** Several rules can only be exercised through card effects (1-3-3 prohibitions need "can't" effects, 1-3-8 needs "set as active"), and real cards need the rest anyway.
- **Conceding is an action:** `Action.Concede(player)`, accepted at any moment from either player while the game is on (1-2-3). `legalActions` lists it for the acting player, and each view's `legal` lists it for its viewer even when it isn't their move. The random test agents never pick it, or games would mostly end by concession.
- **Every step adds original example cards** (never real ones) to `ExampleSet` and the test decks, so the random games and the scramble test exercise the new effects, as in 4c to 4f.
- **Hidden information stays protected:** a new question or effect that touches secret cards gets its `secretPart` case and its scramble-test case, and nothing new is skipped because of secret cards (C10).

**Sub-steps:**

| # | Step | Rules | Status |
|---|---|---|---|
| 1 | **Small rules:** conceding; effects that win or lose the game; "multicolor", "no base effect" and card numbers in card text; a Stage as a target or filter kind; shuffling a deck by an effect; "draw up to X" | 1-2-3, 1-2-4, 1-2-5, 2-3-6, 2-8-5, 2-14-3, 2-2-6-1, 2-2-6-2, 3-2-4, 4-5-4, 4-8-2 | ✅ `ec5bd26` |
| 2 | **Card identity from text:** names, types and attributes a card gets from its own text, during deck construction too | 2-1-3, 2-4-4, 2-5-7 | ✅ `ec5bd26` |
| 3 | **Statuses and keywords from effects, with durations:** "can't attack", "can't block", "can't be K.O.'d", "can't be played"; giving a keyword; "until the start of your next turn" and "until the end of your opponent's next turn" (C7) | 1-3-3, 4-7-2, 6-2-1 | ✅ `ec5bd26` |
| 4 | **New timings:** at the start of your turn, at the start of the Main Phase, at the end of the battle and "if this battles", at the start of the game, when a card moves (only into an open area) | 6-2-2, 6-5-1, 7-1-5-2, 5-2-1-5-1, 5-2-1-5-2, 8-4-5 | ✅ `ec5bd26` |
| 5 | **Active, rested and DON!! effects:** setting a card or DON!! active, resting the opponent's cards or DON!!, giving DON!! by an effect; resting beats setting active | 1-3-8 | ✅ `c0bf00a` |
| 6 | **Changed values:** cost changes (negative only during a calculation), counter changes, the Life value, "base" power and cost, « Set Power to 0 », power per count; the order permanent effects apply in | 2-7-6, 1-3-6-2, 1-3-6-2-1, 2-10-3, 2-10-4, 2-9-4, 4-9 to 4-9-2-2, 4-12 to 4-12-2, 8-1-3-3-5 | ✅ `5dd00b6` |
| 7 | **Effect damage and Life effects:** damage dealt by an effect (with its [Trigger]), adding cards to Life face-up, looking at Life | 4-6-1, 3-10-2-1, 3-10-3 | ✅ `7f9255e` |
| 8 | **Choosing a number or a player; both players acting:** the turn player first | 1-3-5, 1-3-5-1, 1-3-10 | ✅ `93025a4` |
| 9 | **Replacement effects** ("instead") | 8-1-3-4 to 8-1-3-4-7 | ✅ `407db28` |
| 10 | **Effects on effects:** valid and invalid effects, costs and conditions added or replaced by other effects, "under the rules" effects, [Counter] activated by an effect | 8-2 to 8-2-4, 8-3-1-2, 8-3-1-7, 8-3-2-2, 8-1-3-3-3, 10-2-4-1-1, 10-2-4-1-2 | ✅ `3177640` |
| 11 | **Infinite loops:** a loop no player can stop ends the game in a draw; one a player can stop, they stop by answering | 11-1 to 11-1-1-3 | ✅ `aec175a` |
| 12 | **README:** every row ✅ or ➖, a Phase 6 summary | | ✅ |

**Rules in Phase 6:**

| Rule | Says | What it means for the engine |
|---|---|---|
| 1-2-3, 1-2-4 | a player may concede at any time and loses at once; no card can affect, force or replace a concession | an action any player can take at any moment, even when it isn't their move |
| 1-2-5 | an effect can make a player win or lose, during its processing | — |
| 1-3-3 | when an effect prohibits an action, the prohibition wins over an effect requiring it | — |
| 1-3-4 | when both players choose at the same time, the turn player chooses first | — |
| 1-3-5, 1-3-5-1 | a chosen number is a whole number of 0 or more; "up to" with no minimum allows 0 | — |
| 1-3-6 | numbers on cards are whole; numbers other than power never go below 0 | — |
| 1-3-6-2, 1-3-6-2-1 | a cost may be negative only during a calculation, otherwise it counts as 0 | — |
| 1-3-8 | resting and setting a card active at the same time: resting wins | — |
| 1-3-10 | when both players must act at the same time, the turn player acts first | — |
| 2-1-3 | some cards get a card name from their text, even during deck construction | a card whose name comes from its text |
| 2-2-6-1, 2-2-6-2 | "Stage" in text means a Stage card (in play: the Stage area) | effects that choose or target a Stage in play |
| 2-3-6 | "multicolor" in text means a card with several colors | — |
| 2-4-4 | some cards get types from their text | a card whose types come from its text |
| 2-5-7 | some cards get attributes from their text | a card whose attributes come from its text |
| 2-7-6 | an effect may make a cost greater or less than the written value | cost changes, for playing and in filters |
| 2-8-5 | a card without text can be called "no base effect" in text | — |
| 2-9-4 | an effect may raise the Life value | — |
| 2-10-3, 2-10-4 | an effect may change a card's counter value; a card with several counters uses only the highest | — |
| 2-14-3 | a card number can be referred to in card text | — |
| 3-2-4 | shuffling a deck when an effect says so | randomness through the seed, like the mulligan |
| 3-10-2-1, 3-10-3 | Life cards can be added face-up; effects can look at Life cards | face-up Life cards are open information; looking at Life |
| 4-5-4 to 4-5-4-3, 4-8-2 | "draw up to X cards": the player may stop after each card | a question per card, like adding DON!! "up to" |
| 4-6-1 | damage can also be dealt by an effect | effect damage goes through the same life-card processing, [Trigger] included |
| 4-7-2 | "cannot be played" means it can't be paid for and played from the hand | — |
| 4-9 to 4-9-2-2 | "base" power or cost: the printed value, which some effects set | — |
| 4-12 to 4-12-2 | « Set Power to 0 »: lower power by its current amount for a while, nothing if already negative | — |
| 5-2-1-5-1, 5-2-1-5-2 | "At the start of the game" Leader effects, the chooser's first; a deck they change is shuffled | — |
| 6-2-1 | effects "until the start of your next turn" end | needs a new duration |
| 6-2-2 | "at the start of your turn" effects activate | would listen to `TurnStarted` |
| 6-5-1 | "at the start of the Main Phase" effects activate | a new timing at the start of the Main Phase |
| 7-1-5-2 | "at the end of the battle" and "if this … battles" effects activate | a new timing at the End of the Battle |
| 8-1-3-3-5 | the order permanent effects are applied in when they affect each other | — |
| 8-1-3-4 to 8-1-3-4-7 | replacement effects ("instead") | must act before an event happens, not after |
| 8-2, 8-2-1 to 8-2-4 | effects that make other effects valid or invalid | — |
| 8-3-1-2, 8-3-1-7, 8-3-2-2 | costs or conditions added, or a cost replaced, by other effects | — |
| 8-4-5 | auto effects on a card moving to an area only activate if that area is open | matters once there are "when a card is trashed"-style timings |
| 10-2-4-1-1, 10-2-4-1-2 | an effect (e.g. a [Trigger]) may activate a [Counter], only if it says "activate [Counter]" | — |
| 11-1 to 11-1-1-3 | infinite loops | a loop must end or be declared |

The order follows the dependencies: durations (3) come before the timings that end them (4), statuses before the effects that set them, and replacement effects (9) and effects on effects (10) last, since they act on everything before them.

**Phase 6 is complete.** Every rule of the Comprehensive Rules v1.2.1 is ✅ or ➖ in the [rule list](#all-rules), and every card-effect family found so far is done (see the [Phase 6 summary](#phase-6-in-summary)). Next comes the API ([Phase 7 plan](#phase-7-plan-the-api)).

## Phase 7 plan: the API

**Goal:** clients in any language play through one narrow door. They get views and events, they send actions, and they never see a `GameState`. Three parts: a Scala facade (`optcg.api.Game`), a JSON format for everything that crosses the door, and a protocol of JSON lines over stdin/stdout, which a bot in Python or any other language can drive with no network code. An HTTP or WebSocket server comes later, as one more shell around the same facade.

```mermaid
flowchart TB
  C["client: Python bot, test, later a GUI"] -- "one JSON line in, one out" --> S["optcg.api.stdio<br/>(shell: read, handle, print)"]
  S --> H["Protocol.handle<br/>(pure: session + line → session + line)"]
  H --> G["Game.submit, Game.view<br/>(pure facade)"]
  G --> E["stepWithEvents, viewFor, legalActionsFor<br/>(engine)"]
```

**Decisions:**
- **`Game` is the only way in.** Its constructor is private and its `state` is `private[optcg]`, so `Game.start(deck1, deck2, seed)` is the only way to get one, and `submit` the only way to change one. This is the same pattern as `ValidDeck` and `Catalog`. Code outside `optcg` can't read, build or step a state.
- **`submit` takes the player.** An action counts only if it's in `legalActionsFor(state, player)`. Anything else is refused as `NotLegal`, with no reason given. An engine error about another player's action could depend on that player's hidden cards (for example "no such card in hand", sent to the opponent). The sender has `legal` in its own view, so it never needs the reason.
- **`seq` guards against stale actions.** Each `Game` counts the actions accepted so far. `submit` takes the `seq` the client last saw and refuses any other with `Stale(current)`. `Pick(2)` and `PlaceNext(1)` are indexes, so without this check, a retry or a double click after the state moved on would quietly choose a different card.
- **Both players get the same events, and each gets their own view.** Events hold nothing secret (Phase 5), so after an accepted action both players get the same events plus their own new view.
- **Every engine function becomes `private[optcg]` (C9).** The types that views, actions and events are made of stay public, because they're data: `Action`, `GameError`, `PlayerView`, `SideView`, `Cards`, `PendingView`, `SecretQuestion`, `ValidDeck`, `DeckError`, `DeckSize` and `MaxCopies`, plus everything in `optcg.model`. Everything else at the top level of `optcg.engine` gets `private[optcg]`: 226 functions, plus `Outcome`, `LoopChoices`, `Facts`, `Applied`, `Lookup`, `AbilityNow`, `ActionKind`, `Rng`, `Setup` and `loopWatch`. The driver, the docs and the tests are all inside `optcg`, so they keep their access. A client outside `optcg` sees only `optcg.api`, the model and the view types.
- **The view's question loses the engine's to-do list.** `PendingView.Open(pending)` carries the `Continuation`: the effects still to run after the answer, which is the engine's internal work. It becomes `Open(decider, controller, source, question)`: who answers, whose effect it is and the card it comes from (`Render` uses them to name "this card"; `source` is a card of the controller's, who isn't always the decider), and the question.
- **JSON library: jsoniter-scala.** At runtime it's `jsoniter-scala-core`, 348 KB with no dependencies; `jsoniter-scala-macros` is needed only at compile time. One `JsonCodecMaker.make` derives the codec for a whole tree of types, so the wire format comes straight from the model, with no copy of the types to keep in sync (a single source of truth). upickle was tried first. It needs a hand-written `given` for every nested type, and there are dozens.
- **Cards go on the wire as their card number.** Card definitions never change during a game. The full definitions, ability trees included, are sent once, in the catalog. Everywhere else a card appears (hand, board, trash, events, questions) it's its number, `"OP01-001"`. Reading one back looks the number up in the catalog.
- **The shape of the JSON:**
  - A case of an enum with fields is an object with a `"type"`: `{"type":"Attack","attacker":"leader","target":"char:c3"}`.
  - An enum whose cases have no fields is a string, such as `"P1"`. That's `PlayerId`, `Phase`, `Color`, `Keyword`, `Placement`, `KOCause`, `Side` and `Category`. jsoniter would write them as `{"type":"P1"}`, so one small helper gives each enum a `given`.
  - A `CardRef` is a string: `"leader"`, `"char:c3"` or `"stage:c7"`. JSON object keys must be strings (`power: Map[CardRef, Int]`), so a `CardRef` key needs that form anyway, and using it for values too gives clients one form to handle. `PlayerId` keys are `"P1"` and `"P2"`.
  - Every field is always written: `None` as `null`, and defaults and empty lists too. A client in another language can't know the Scala defaults. When an `Action` is read, a missing field that has a default is fine (`PlayCharacter` without `replacing`).
  - Recursive types (effects inside effects) are allowed in what the engine writes, but not in what it reads. An `Action` never nests, so a client can't send deeply nested input that blows the stack.
  - `TargetedEffect` is a union type, which jsoniter can't derive, so it goes through the `Effect` codec.
- **One process, one controller, both players.** stdio has a single client, so that client speaks for both players. Every `Act` names its player, and every `Update` holds both views. A bot that plays one side ignores the other view. Self-play (one program playing both sides) is the main use. A network server would later send each connection only its own view.
- **Many games per process.** A new `Start` replaces the current game, so a training loop pays the JVM startup once, not once per game.
- **The input is the replay (C11).** The engine is deterministic, and `Start` carries the seed and both deck lists, so a session's input lines replay it exactly: `scala-cli run . --main-class optcg.api.stdio < game.jsonl`. A replay is only valid for the engine version that recorded it.
- **The protocol logic is pure.** `Protocol.handle(session, line)` returns the new session and the reply line. The `@main` around it is a loop: read a line, call `handle`, print the reply, flush. Tests feed lines to `handle` with no process involved. Nothing else may print to stdout (the engine never does). An exception from `handle` is a bug: the loop answers `Error` with its message, keeps the previous session and goes on, so one bad step doesn't end a long training run.

**Checked before planning** (on a scratch copy, `src/` untouched):
- jsoniter-scala 2.42.2 derives codecs for `Action`, `GameEvent`, `GameError` and `PlayerView` with Scala 3.9.0 and scala-cli. Over 5 random games (928 steps), every view of both players, every action and every event was written and read back equal. An incremental compile of the codecs takes about 4 s.
- Sending cards by number shrank the largest view from 21 KB to 5 KB.
- After the `private[optcg]` change below, the project compiles and all 669 tests pass.

**The protocol:** one JSON object per line, and exactly one answer line for each input line.

| In | Out |
|---|---|
| `{"type":"Cards"}` | `Cards`: every card in the catalog, in full |
| `{"type":"Start","seed":7,"p1":"…deck list…","p2":"…deck list…"}` | `Update` with `seq` 0, or `Invalid` with every problem in both deck lists |
| `{"type":"Act","player":"P1","seq":4,"action":{…}}` | `Update`, or `Refused` |
| `{"type":"Show"}` | the last `Update` again, without events, for a client that lost track |
| a line that isn't one of these, or `Act`/`Show` before any `Start` | `Invalid` |

```json
{"type":"Update","seq":5,"events":[…],"views":{"P1":{…},"P2":{…}}}
{"type":"Refused","reason":{"type":"Stale","seq":5}}
{"type":"Refused","reason":{"type":"NotLegal"}}
{"type":"Invalid","problems":["p1: line 3: \"4xOP\" isn't countxCARDNUMBER (like 4xOP12-108)"]}
```

The deck lists use the same format as the deck files (`4xOP12-108`, one per line). A client takes an action from the acting player's `legal` and sends it back unchanged, with the `seq`:

```python
import json, random, subprocess
engine = subprocess.Popen(["scala-cli", "run", ".", "--main-class", "optcg.api.stdio"],
                          stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)

def send(msg):
    engine.stdin.write(json.dumps(msg) + "\n"); engine.stdin.flush()
    return json.loads(engine.stdout.readline())

deck = open("decks/sample-red.txt").read()
u = send({"type": "Start", "seed": 7, "p1": deck, "p2": deck})
while u["views"]["P1"]["result"] is None:
    who = u["views"]["P1"]["acting"]
    moves = [a for a in u["views"][who]["legal"] if a["type"] != "Concede"]
    u = send({"type": "Act", "player": who, "seq": u["seq"], "action": random.choice(moves)})
```

**The types** (sketch):

```scala
package optcg.api

// The only way to hold a game outside optcg. `seq`: actions accepted so far.
final case class Game private (private[optcg] val state: GameState, seq: Int):
  def view(p: PlayerId): PlayerView = viewFor(state, p)
  def result: Option[GameResult] = state.result
  def submit(p: PlayerId, action: Action, seq: Int): Either[Rejected, Accepted]

object Game:
  def start(deck1: ValidDeck, deck2: ValidDeck, seed: Long): Game

case class Accepted(game: Game, events: List[GameEvent])

enum Rejected:
  case Stale(seq: Int)        // the client's seq is out of date; this is the current one
  case NotLegal               // not one of the player's legal actions
  case Broken(e: GameError)   // listed as legal, but step refused it: an engine bug

// The protocol
enum Request:
  case Cards
  case Start(seed: Long, p1: String, p2: String, cacheValues: Boolean = false)
  case Act(player: PlayerId, seq: Int, action: Action)
  case Show

enum Reply:
  case Cards(cards: Definitions) // the cards in full: a wrapper, since everywhere else a card is its number
  case Update(seq: Int, events: List[GameEvent], views: Map[PlayerId, PlayerView])
  case Refused(reason: Rejected)
  case Invalid(problems: List[String])
  case Error(message: String) // written only by the shell, after a bug

final case class Session private (catalog: Catalog, json: GameJson, game: Option[Game]) // Session(catalog) starts one
def handle(s: Session, line: String): (Session, String)
```

The JSON codecs live in `optcg.api.Json`, in two scopes. Cards are written by number for views, events and replies, and in full for the `Cards` reply. The deck and catalog problem texts (`describeDeckProblem`, `describeCatalogProblem`) move from the driver's `DeckFiles` to `optcg.cards`, so the API and the driver share them.

**Files:**

| File | What |
|---|---|
| `project.scala` | `jsoniter-scala-core` as a dependency, `jsoniter-scala-macros` as `compileOnly` |
| `api/Game.scala` | `Game`, `Accepted`, `Rejected` |
| `api/Json.scala` | the codecs: cards by number, plain enums as strings, `CardRef` as a string, every field written |
| `api/Protocol.scala` | `Request`, `Reply`, `Session`, `handle` |
| `api/Stdio.scala` | `@main def stdio`: the read, handle, print loop |
| `engine/*.scala` | `private[optcg]` on every function and internal type |
| `engine/View.scala` | `PendingView.Open(decider, controller, source, question)` |
| `driver/Main.scala`, `driver/Render.scala` | plays through `Game`; renders the new `PendingView.Open` |
| `cards/DeckList.scala`, `cards/Catalog.scala` | `describeDeckProblem`, `describeCatalogProblem`, moved from `driver/DeckFiles.scala` |
| `src/test/golden/*.json` | the golden files |

The C9 change is mechanical. One command does the functions, and a few hand edits do the ten internal types and values listed above:

```bash
sed -i -E 's/^(inline )?def /private[optcg] \1def /; s/^extension /private[optcg] extension /' src/main/scala/optcg/engine/*.scala
# lint: prints only the public types listed in Decisions (BoundaryTest checks the same)
grep -nE "^(def|inline def|extension|val|object|enum|case class|final case class|class|trait|type|given) " src/main/scala/optcg/engine/*.scala
```

**Sub-steps:**

| # | Step | Tests | Status |
|---|---|---|---|
| 1 | **Facade:** `Game`, `Accepted`, `Rejected`; the driver plays through `Game` | random games played through `Game` end in the same states as through `stepWithEvents`; a stale `seq` is refused and changes nothing; the other player's action is `NotLegal`, the same answer whether or not it would be legal for them; either player may concede at any time; a finished game accepts nothing | ✅ `6eaa014` |
| 2 | **Boundary (C9):** `private[optcg]` everywhere in `optcg.engine` except the public types; `PendingView.Open(decider, controller, source, question)` | `BoundaryTest`: the public definitions are exactly the listed types; `ViewTest` and `RenderTest` updated; all tests pass | ✅ `6eaa014` |
| 3 | **JSON:** jsoniter-scala in `project.scala`; `Json.scala` | over 20 random games, every view of both players, every action and every event reads back equal; golden files (`src/test/resources/json/`) for a view, every `Action` case and a few events, so a renamed field fails a test; bad input (not JSON, an unknown `type`, an unknown card number, nesting in an action) gives an error, not a crash | ✅ `6eaa014` |
| 4 | **Protocol:** `Protocol.scala` and `Stdio.scala` | a scripted session: cards, start, actions to the end of the game; a bad deck list reports every problem; a stale or illegal action is refused, and the next good one works; the same input lines give the same output lines (the replay); a random bot plays 20 games to the end through `handle` alone | ✅ `6eaa014` |
| 5 | **README:** file map, C9 and C11 fixed, an API section (the protocol, example messages, the Python loop), a Phase 7 summary | `RulesTest`, README lint | ✅ |

Step 1 comes first because it's the contract that everything after it uses. Step 2 then locks the engine's internals away behind it. Steps 3 and 4 add the outside layers.

**Phase 7 is complete.** Clients play through [the API](#the-api). What comes next isn't decided: see [Beyond Phase 7](#beyond-phase-7).

**Out of scope for Phase 7:** a network server, accounts and matchmaking, clocks and timeouts, card text for GUIs (the catalog is structured data for now), and replay files that work across engine versions.

## Phase 8 plan: real cards

**Goal:** the first real cards in the catalog, played end to end through the engine and the API. Until now every card is an original example card (`ExampleSet`, 24 cards). The first set is ST01: one Leader and a small pool of cards with mostly basic effects. It's also a check of the engine against wording it wasn't written for: what a card needs and the engine can't express is added to the engine first.

**Decisions:**
- **Cards are data, written as Scala values**, like `ExampleSet`: one `CardSet` per set and one line in `Sets.all`. The compiler checks every card, and a card can only use effects the engine has. There's no loader for text or JSON files.
- **No printed card text in the repo.** Effects are engine data (`Effect`, `Ability`), and comments say what a card does in engine terms, never its wording. Names, numbers and stats are committed. The [card data rights](#critical-constraints-and-risks) note applies.
- **The set is written by hand**, outside the engine work: the engine gets general mechanics, tested with original cards.
- **Each card gets a behaviour test**: what it does, not how it reads. That way an encoding mistake (a wrong `upTo`, `ThisTurn` instead of `ThisBattle`) fails a test, not just a game.

**The mechanics it needs:**
- **`Predicate.HasKeyword(k)`**, "[Blocker] Characters": the keywords a card has now, permanent effects included; outside play, the printed ones.
- **`Predicate.Other`**, "your other Characters": any card except the one the effect comes from. It means that one card in play, so another copy with the same card number matches.
- **`PlayerCant.ActivateBlocker(where)`**, "your opponent can't activate [Blocker] (on Characters matching `where`)", through `Effect.ForbidPlayer`. The condition is read in the Block Step, not when the effect resolves: a Blocker raised to 5000 power in between is covered by "5000 power or more". `where = Nil` covers all of them.
- "5000 power or more" is `Not(PowerAtMost(4999))`; card text prints it as "with 5000 power or more".

**Sub-steps:**

| # | Step | Status |
|---|---|---|
| 1 | **Mechanics:** the three above, with card text, and in the random games | ✅ `c68985e` |
| 2 | **The set:** the cards, the card types they need, `Sets.all`, a legal 50-card deck list | ⏳ |
| 3 | **Card tests:** one per card with an effect or keyword | ⏳ |
| 4 | **Play:** the deck in the random games, the scramble test and a protocol bot | ⏳ |
| 5 | **README:** file map, test table, a Phase 8 summary | ⏳ |

**Rules in Phase 8:** no new rule rows; `PlayerCant.ActivateBlocker` is in the 10-1-4 and 1-3-3 rows.

**Out of scope for Phase 8:** more sets, card images, card text in the API's catalog reply, and a loader that reads cards from text or JSON files.

---

## Critical constraints and risks

**Constraints the design must keep:**

1. **State stays plain, comparable data.** Don't put functions, mutable collections or `Random` instances in `GameState` or `Card`. `DeterminismTest` relies on `==`. The one thing the engine keeps outside the state is the value cache, only when `cacheValues` is on, and it never changes an answer (`CacheTest`).
2. **Ordering is always explicit.** Don't let `Set`/`Map` iteration order decide anything in the game (which trigger runs first, which card is chosen). Use `List`, or sort explicitly. Today `Set`s are only used for membership checks (`colors`, `keywords`, `attributes`).
3. **The seed is threaded through every random operation.** Use `withRng(state)(…)` with the `Rng` functions. It reads `state.seed` and writes the new seed back. If one function uses an ambient or library RNG, replays break.
4. **Every question to a player is a `Pending` value.** The engine never "asks" in the middle of a function. It stores the question and the rest of the work, then returns.
5. **`legalActions` lists exactly what `step` accepts.** It's the contract that drivers, bots and the random-playout tests all depend on. `DeterminismTest` checks it in both directions, as long as `candidateActions` knows every `Action` case. `step` itself enforces one direction: an action its rules code would take but `legalActions` doesn't list is refused with `NotLegal`.

**Risks in Phase 4:**

| Risk | Mitigation |
|---|---|
| **The number of legal actions blows up.** "Choose up to 3 of 8" has 93 subsets, and listing them all makes `legalActions` huge. | Choose one at a time (`Select`, then `DoneSelecting`). |
| **Simultaneous triggers.** Several abilities fire on the same event. | The turn player's effects resolve first, in an order they choose. Make that order choice a `Pending` too. |
| ~~**Replacement effects** ("if this would be K.O.'d, … instead") have to act *before* an event happens, not after.~~ | **Done in Phase 6 step 9:** every K.O. and every return to hand by an effect goes through `happen`, which offers the replacements before it happens. |
| ~~**Effect loops.** Two abilities that keep triggering each other.~~ | **Done in Phase 6 step 11:** states are compared with instance ids ignored; a restart from the same state isn't legal, and a loop no player can stop is a draw (11-1). The random playouts keep their `maxSteps` cap. |
| **Hidden information.** Search effects ("look at the top 5, reveal up to 1") give one player private choices about deck contents. | Done: per-player views hide secret cards (C10, [Phase 5](#phase-5-plan-per-player-views)). Shuffles afterwards go through `withRng`. |
| **Rule accuracy.** Card rulings and errata change over time. | Name tests after the rule they check, and keep a version on card data. |
| **Card data rights.** Real card names and text belong to the game's publisher. | Fine for a personal project. Don't redistribute card text or images if the project is ever published. |
| **Performance** with `List` (`:+` is O(n)). | Irrelevant for humans and the current tests. Only revisit if a search-based bot needs millions of steps. Measure first. |

---

## Beyond Phase 7

The engine follows every rule, and clients play it through [the API](#the-api): the `Game` facade in Scala, or JSON lines over stdin/stdout from any language. Real cards are in progress ([Phase 8](#phase-8-plan-real-cards)). Nothing below is committed to; it's a list of ideas.

- **A network server:** HTTP or WebSocket, one more shell around `Protocol.handle`. Each connection would get only its own player's view, and accounts, matchmaking and clocks would live there, not in the engine.
- **A GUI:** needs card text for the catalog (the driver's `CardText` renders it today).
- **Bots:** a random bot already plays through the protocol in `ProtocolTest`; a greedy or search-based one would use `cacheValues` and perhaps a lighter loop history (C16).
- **Replay files across versions:** today a session's input lines replay it on the engine version that recorded it.

---

## All rules

Every numbered rule of the Comprehensive Rules v1.2.1, by chapter (see [Rule references](#rule-references)). Each one is in exactly one row: a rule the engine follows, plans to follow, doesn't follow yet, or one with nothing to implement (➖). `RulesTest` checks that against the rulebook's numbers (`RuleBook.scala`). Several rules that belong together share a row.

| Mark | Meaning | Rows |
|---|---|---:|
| ✅ | implemented | 210 |
| ⚠️ | partly implemented or simplified (the cell says what's missing) | 0 |
| ⏳ | planned (the cell says when) | 0 |
| ❌ | not implemented and not planned yet | 0 |
| ➖ | nothing to implement: a heading, a definition, or something that doesn't affect play | 7 |

Tests name the rule they check in most cases (`grep -rn "7-1-2-1" src/test` finds them); the basic setup, turn and combat rules are covered by `SetupTest`, `TurnTest`, `DonTest`, `CombatTest` and `DeckTest` without always citing the number.

The deck rules (5-1-2-x) are also explained in [Deck validation](#deck-validation), and the deviations in [Known problems](#known-problems-and-rule-deviations).

### Chapter 1: Game overview

| Rule | Says | What it means for the engine | Implemented? |
|---|---|---|---|
| 1-1, 1-1-1 | two players, head to head | — | ✅ `PlayerId` (`P1`, `P2`) |
| 1-2 to 1-2-2-2 | the game ends when a player loses: their Leader takes damage at 0 life, or their deck has 0 cards; they lose at the next rule processing | both are checked by rule processing, after every action and while effects resolve | ✅ `checkDefeat`, `damageLeader` (see 9-2-1) |
| 1-2-3, 1-2-4 | a player may concede at any time and loses at once; no card can affect, force or replace a concession | an action any player can take at any moment, even when it isn't their move | ✅ `Action.Concede(player)`, `concede`; listed for the acting player by `legalActions` and for the other by `legalActionsFor`; it skips every other rule |
| 1-2-5 | an effect can make a player win or lose, during its processing | — | ✅ `Effect.WinGame`, `Effect.LoseGame` |
| 1-3, 1-3-1 | card text takes precedence over the rules | — | ✅ each exception the engine knows is coded where its rule is: [Rush] and [Rush: Character] for 3-7-4, `DeckRule` for 5-1-2-3, "Play this card" for 10-1-5-3 |
| 1-3-2 to 1-3-2-2 | an impossible action isn't carried out, and as much as possible of the rest is; a card already in a state stays so; doing something 0 or fewer times does nothing | — | ✅ drawing and deck effects take as many cards as there are; resting a rested card does nothing (no `CardRested`); a count of 0 does nothing |
| 1-3-3 | when an effect prohibits an action, the prohibition wins over an effect requiring it | — | ✅ every "can't" goes through `cant` (modifiers and permanent effects: `Restriction.Attack`, `Block`, `BeKOdInBattle`, `BeKOdByEffects`) and `cantPlay` / `cantActivateBlocker` (player restrictions); the checks that would require the action (attacking, blocking, K.O.ing, playing) consult them |
| 1-3-4 | when both players choose at the same time, the turn player chooses first | — | ✅ the turn player's triggers first (8-6-1); the first player's mulligan first (5-2-1-6); "each player" choices the turn player first (`Effect.By`) |
| 1-3-5, 1-3-5-1 | a chosen number is a whole number of 0 or more; "up to" with no minimum allows 0 | — | ✅ `Choose.number` builds one option per whole number from 0 up (`Effect.ChooseOne`, `Question.ChooseOption`); "up to" allows 0 in every choice (`Selection` with min 0) |
| 1-3-6 | numbers on cards are whole; numbers other than power never go below 0 | — | ✅ power, cost and counter changes are whole numbers; a cost is never below 0 outside its calculation (1-3-6-2), a counter never below 0 (`counterOf`), a Life value only grows (`lifeValueOf`); power may go negative (1-3-6-1) |
| 1-3-6-1, 1-3-6-1-1 | power can be negative; a card with negative power stays where it is | power totals are never floored at 0 | ✅ `Modifier.amount` may be negative and `powerOf` adds without a floor |
| 1-3-6-2, 1-3-6-2-1 | a cost may be negative only during a calculation, otherwise it counts as 0 | — | ✅ `Lookup.cost` and `handCostOf` add every change first, a negative sum included, then floor the result at 0 |
| 1-3-7 | effects happen in the order written on the card | — | ✅ `Effect.All` resolves top to bottom (2-8-3, 8-3-1-1) |
| 1-3-8 | resting and setting a card active at the same time: resting wins | — | ✅ effects apply one at a time in their order (1-3-7), so a rest and a set-active (`Effect.Rest`, `Effect.SetActive`) only meet in the Refresh Phase: a card that "won't become active" (`Restriction.BecomeActive`) stays rested there |
| 1-3-9 to 1-3-9-2 | "cost" is what playing a card costs, "activation cost" what activating an effect costs | — | ✅ `costOf` (the printed cost), `Cost` (activation costs, 8-3) |
| 1-3-10 | when both players must act at the same time, the turn player acts first | — | ✅ `Effect.By(whose, effect)` carries an effect out as each player, the turn player first, whoever controls it; their questions come in that order too (1-3-4) |

### Chapter 2: Card information

| Rule | Says | What it means for the engine | Implemented? |
|---|---|---|---|
| 2-1, 2-1-1, 2-1-2 | `[Name]` in text means a card with exactly that name | names stay plain strings; matching is exact and case-sensitive | ✅ `Predicate.Named`, `Identity.scala` |
| 2-1-2-1 | a name part in quotes means a name containing it | substring match, case-sensitive | ✅ `Predicate.NameContains` |
| 2-1-3 | some cards get a card name from their text, even during deck construction | a card whose name comes from its text | ✅ `IdentityText.AlsoNamed`; `namesOf` behind every name check, so filters, conditions and deck construction see it |
| 2-2 to 2-2-4-3, 2-2-5-1 | five card categories; "Leader" / "Character" in text means that card in its area | cards in play are matched by `Kind`, cards elsewhere by `Category` | ✅ `CardFilter.kinds`, `Predicate.OfCategory` |
| 2-2-6-1, 2-2-6-2 | "Stage" in text means a Stage card (in play: the Stage area) | effects that choose or target a Stage in play | ✅ `Kind.Stage` in filters and targets (rest and return to hand work on it; K.O. and power changes don't); "Stage card" outside play is `Predicate.OfCategory(Category.Stage)` |
| 2-3, 2-3-1, 2-3-3, 2-3-4, 2-3-5 | six colors; a card has one or more, and a multicolor card counts as every color it has | `colors: Set[Color]`; a Red/Green card is also Green | ✅ `DeckRules.scala` color check, `Predicate.HasColor` |
| 2-3-2, 2-3-3-1 | colors are printed in the hexagon, each color in its own section | how colors are printed: the card data lists them | ➖ `colors` |
| 2-3-6 | "multicolor" in text means a card with several colors | — | ✅ `Predicate.Multicolor` |
| 2-4 to 2-4-3 | a card can have several types, split by "/"; `{Type}` in text means a card with that type | types are a closed `CardType` enum, so a typo can't compile | ✅ `CardType.fromLabel`, `Predicate.HasType` |
| 2-4-3-1 | a type part in quotes means a type containing it | substring match on the printed type label | ✅ `Predicate.TypeContains` |
| 2-4-4 | some cards get types from their text | a card whose types come from its text | ✅ `IdentityText.AlsoType`; `typesOf` behind every type check |
| 2-5 to 2-5-6 | six attributes; a card can have several and counts as all of them; only Leaders and Characters have them; `<Attribute>` in text | `Attribute` enum, `attributes` only on `Leader` and `Character` | ✅ `Predicate.HasAttribute`, `attributesOf` |
| 2-5-7 | some cards get attributes from their text | a card whose attributes come from its text | ✅ `IdentityText.AlsoAttribute`; `attributesOf` behind every attribute check (only Leaders and Characters have attributes, 2-5-5) |
| 2-6 to 2-6-2 | only Leaders and Characters have power | power filters never match Events or Stages; a Stage in play has no power and isn't a "Leader or Character" | ✅ `Filters.cardHolds`, `kindOf`, `powerOf` gives None for a Stage |
| 2-6-3 | effects can change power | power = printed + DON!! + modifiers + permanent effects | ✅ `powerOf` |
| 2-7, 2-7-1, 2-7-5 | the cost to play a card from the hand; only Characters, Events and Stages have one | — | ✅ `costOf` (None for a Leader), `payFromHand` |
| 2-7-2 | Character: reveal it, rest active DON!! equal to its cost, then play it | `PlayCharacter` pays with active DON!!; Characters, Stages and Events are paid the same way | ✅ `payFromHand`, `playCharacter` |
| 2-2-5, 2-7-3 | Event: reveal it, rest DON!! equal to its cost, trash it, then resolve its effect | the Event is already in the trash while its effect asks questions | ✅ `activateEvent` (4f step 1) |
| 2-2-6, 2-7-4 | Stage: reveal it, rest DON!! equal to its cost, play it | paid like a Character | ✅ `playStage` (4f step 3) |
| 2-7-6 | an effect may make a cost greater or less than the written value | cost changes, for playing and in filters | ✅ `Change.Cost`, `PermanentEffect.Cost` on cards in play (`Lookup.cost`); `PermanentEffect.HandCost` on cards in the hand (`handCostOf`), used to pay (`payFromHand`) and by hand filters (`handCardHolds`) |
| 2-8, 2-8-1 | card text describes the card's effects | — | ✅ abilities, permanent effects, keywords and [Trigger] are card data (`Ability`, `Permanent`, `Keyword`, `trigger`) |
| 2-8-2 | text on a Leader, Character or Stage only works in its own area | abilities and permanent effects only come from cards in play ([On K.O.] is the stated exception) | ✅ `cardsInPlay` (Leader, Characters, the Stage) |
| 2-8-3 | text resolves from the top down | — | ✅ `Effect.All`, abilities in their order |
| 2-8-4 to 2-8-4-2 | explanatory notes in parentheses don't affect play | reminder text isn't card data | ➖ `CardText` writes its own text from the data |
| 2-8-5 | a card without text can be called "no base effect" in text | — | ✅ `Predicate.NoBaseEffect`, `hasNoText` (no abilities, permanent effects, keywords, [Trigger] or deck-construction text) |
| 2-9, 2-9-1, 2-9-3 | the Life value; only Leaders have one | — | ✅ `Leader.life` |
| 2-9-2, 2-9-2-1 | at the start, Life cards come face-down from the top of the deck, so the deck's top card ends at the bottom of life | — | ✅ `PregameSteps.scala` (see 5-2-1-7) |
| 2-9-4 | an effect may raise the Life value | — | ✅ `PermanentEffect.LifeValue`; `lifeValueOf` places that many Life cards at the start (`placeLife`) |
| 2-10 to 2-10-2 | the counter value: power added in the Counter Step; only Characters have one | — | ✅ `Character.counter` |
| 2-10-3, 2-10-4 | an effect may change a card's counter value; a card with several counters uses only the highest | — | ✅ `PermanentEffect.CounterBonus`, `PermanentEffect.ExtraCounter`; `counterOf` takes the highest counter, used in the Counter Step |
| 2-11 to 2-11-2 | [Trigger] can be activated instead of adding the life card to hand | a `trigger` on Characters, Events and Stages | ✅ `triggerOf`, `takeLife` (4f step 4) |
| 2-12 to 2-13-1, 2-15 to 2-17-1 | copyright, rarity, block symbol, illustration and illustrator don't affect play | — | ➖ not in the card data |
| 2-14, 2-14-1 | the card number, used to build decks | — | ✅ `Card.id`, deck lists (`DeckList`) |
| 2-14-2 | at most 4 cards with the same card number | `Card.id` must stay the card number (alternate arts share it) | ✅ counted by `Card.id` in `DeckRules.scala` |
| 2-14-3 | a card number can be referred to in card text | — | ✅ `Predicate.CardNumber` |

### Chapter 3: Game areas

| Rule | Says | What it means for the engine | Implemented? |
|---|---|---|---|
| 3-1, 3-1-1, 3-1-3 | the areas: deck, DON!! deck, hand, trash, Leader, Character, Stage, cost and Life areas, one of each per player | — | ✅ `Player`; DON!! are counts, so the DON!! deck is `maxDon - don` |
| 3-1-2, 3-1-2-1 | the Leader, Character, Stage and cost areas are "the field"; "if you have" in text means on the field | — | ✅ `CardsInPlay` and the DON!! counts; `Condition.CountAtLeast` counts cards in play |
| 3-1-4 | how many cards each area holds is open to both players at any time | a secret area is still counted in every view | ✅ `Cards.Hidden(count)`, `viewFor` |
| 3-1-5 | open areas are seen by both players, secret areas aren't | events say which cards both players saw (the trash is open); each player gets a view with the open areas in full and the secret ones counted | ✅ `TrashedFromDeck` lists the cards; `viewFor` hides hands, decks and life; `secretPart` hides the cards in questions |
| 3-1-6 | a card that leaves the Character or Stage area is a new card; effects on it don't carry over | new instance id if it comes back; its modifiers, DON!! and [Once Per Turn] use are gone | ✅ `dropStaleModifiers`, instance ids never reused, `OnceKey` uses the instance |
| 3-1-6-1 | a DON!! card that moves loses every effect on it | — | ✅ DON!! are counts, so no effect applies to a DON!! card |
| 3-1-7 | cards placed together: the owner decides their order | a question per card for the order, while 2 or more are left, identical ones too (C10) | ✅ `Question.PlaceCards`, `DeckEffects.placeNext` |
| 3-1-8 | the other player can't see that order | events carry only the count; the other player's view of the question too | ✅ `PlacedOnDeck` has no order; `SecretQuestion.PlaceCards` only the count |
| 3-2, 3-2-1 | each player's deck goes in their deck area at the start | — | ✅ `Setup.newGame` |
| 3-2-2 | the deck is secret; nobody checks or reorders it unless told to | only effects look at or reorder the deck | ✅ no action reads the deck; only deck effects change its order; a view only counts it, for both players (`viewFor`) |
| 3-2-3 | several deck cards move one at a time | bottom and top placement go one card at a time | ✅ `placeNext` |
| 3-2-4 | shuffling a deck when an effect says so | randomness through the seed, like the mulligan | ✅ `Effect.ShuffleDeck` through `withRng`; `DeckShuffled` names no cards |
| 3-3 to 3-3-3 | the DON!! deck: open to both players; several DON!! move one at a time | — | ✅ a count (`maxDon - don`), in every view; moving several is one change |
| 3-4, 3-4-1 | drawn cards go to the hand | — | ✅ `draw` |
| 3-4-2, 3-4-3 | the hand is secret to everyone but its owner | the hand's owner chooses cards from it; only the owner's view shows it | ✅ `ZoneEffects.startMove`; `viewFor`: `Cards.Shown` for the owner, `Cards.Hidden` for the opponent |
| 3-5 to 3-5-2 | the trash is open | the effect's player chooses from either trash | ✅ `ZoneEffects.startMove` |
| 3-6 to 3-6-3 | the Leader area: each player's Leader, face-up, for the whole game; no effect or rule moves it | the Leader, Characters and the Stage are all a card in play of the same shape (`InPlay`): rested, DON!! given; effects on it with a duration are `Modifier`s | ✅ `InPlay[C]`, `findInPlay`, `updateInPlay`, `allInPlay` |
| 3-7 to 3-7-3 | the Character area: open, face-up; putting a Character there is "playing" it | — | ✅ `Player.board`, open in every view; `CharacterPlayed` |
| 3-7-4 | a played card can't attack the turn it's played, unless its text says otherwise | `playedThisTurn` keeps a new Character from attacking; [Rush] and [Rush: Character] are the exceptions | ✅ `attackers`, `targetsFor`; reset in refresh |
| 3-7-5 | a card placed in the Character area enters active unless the effect says otherwise | played Characters are active, by action or by effect (including a [Trigger]) | ✅ `placeCharacter(rested = false)` by default |
| 3-7-6, 3-7-6-1 | at most 5 Characters; to play a 6th, trash one of yours first | `PlayCharacter(id, replacing)`; playing by effect asks which to trash | ✅ `playCharacter`, `placeCharacter`, `playOne` |
| 3-7-6-1-1 | that trash is rule processing, so no effect applies | it isn't a K.O.: no [On K.O.] | ✅ trashed directly, no `CharacterKOd` event |
| 3-8 to 3-8-5-1 | one Stage area; a Stage enters active; a new Stage trashes the old one first | `Player.stage`; replacing a Stage is a rule trash, not a K.O. | ✅ `placeStage` (4f step 3) |
| 3-9 to 3-9-3 | the cost area holds DON!!: open; the player chooses which DON!! pay a cost; new DON!! come in active unless an effect says otherwise | — | ✅ `don`, `activeDon`, open in every view; active DON!! are alike, so paying needs no choice; DON!! −X asks where from (`Question.ReturnDon`); `DonAdded` says rested or not |
| 3-10 to 3-10-2 | life is a secret area: face-down, nobody checks or reorders it; a card leaves from the top | damage takes the top card; a view only counts life, the owner's too | ✅ `takeLife`, `Zone.Life` moves take the top card; `viewFor` shows face-down Life cards as hidden, the owner's too |
| 3-10-2-1, 3-10-3 | Life cards can be added face-up; effects can look at Life cards | face-up Life cards are open information; looking at Life | ✅ `InLife(card, faceUp)`; `Destination.LifeTop(faceUp)`; a face-up card is open in every view; `Effect.LookAtLife` asks the looker to place each card at the top or bottom (`Question.ArrangeLife`), and each keeps its side |

### Chapter 4: Basic game terms

| Rule | Says | What it means for the engine | Implemented? |
|---|---|---|---|
| 4-1 to 4-1-2 | effects are card text; keyword effects are effects too | — | ✅ `Ability`, `Keyword` |
| 4-2 to 4-2-1-1 | "player" is whoever possesses the card; "owner" is its original holder | — | ✅ a card's effects are its controller's, and sides in text are relative to them (`Side`); a card that moves goes to its owner's area |
| 4-2-2 | after the game, every card goes back to its owner | — | ➖ outside the game |
| 4-3 to 4-3-2 | the turn player and the non-turn player | — | ✅ `GameState.turn`; `Condition.YourTurn`, `Condition.OpponentsTurn` |
| 4-4 to 4-4-1-2 | cards in play are active or rested | "rested" only exists in play, so it never matches a card in hand or trash | ✅ `CardInPlay.rested`, `Filters.cardHolds` |
| 4-4-2 | DON!! given to a card are neither active nor rested | — | ✅ `InPlay.attachedDon` is counted apart from the cost area's active and rested DON!! (`restedInCost`) |
| 4-5 to 4-5-3 | drawing: the top card of the deck to the hand, unrevealed, X times; 0 does nothing | — | ✅ `draw`, `Effect.Draw`; `CardsDrawn` gives only the count |
| 4-5-4 to 4-5-4-3, 4-8-2 | "draw up to X cards": the player may stop after each card | a question per card, like adding DON!! "up to" | ✅ `Effect.Draw(n, upTo = true)`: a "you may" before each card; nothing is asked once the deck is empty |
| 4-6-1 | damage can also be dealt by an effect | effect damage goes through the same life-card processing, [Trigger] included | ✅ `Effect.DealDamage`: `takeLife` as in battle, [Trigger] included; at 0 Life the damaged player loses (9-2-1-1); the rest of the effect stays its controller's (`Effect.Resume`) |
| 4-6, 4-6-2 to 4-6-3-1 | damage moves the top life card once per point; a life card with [Trigger] taken this way may activate it, unless it can't go to the hand | a question for every life card, with a [Trigger] or not, so a pause doesn't give the card away (C10); "activate" only for a card with one | ✅ `Question.LifeCard` (4f step 4; every card since Phase 6 step 1); no effect or replacement stops a Life card going to the hand yet (replacements cover K.O.s and removals), so 4-6-3-1 can't come up |
| 4-7, 4-7-1 | playing a card: paying its cost and activating or playing it from the hand | — | ✅ `payFromHand` (Characters, Stages, Events) |
| 4-7-2 | "cannot be played" means it can't be paid for and played from the hand | — | ✅ `Effect.ForbidPlayer` with `PlayerCant.PlayCards`; `payFromHand` refuses it (`GameError.CantBePlayed`), so it's never a legal action; playing by an effect without paying isn't affected |
| 4-8, 4-8-1 | "up to X": choose between 0 and X right before the effect is processed | — | ✅ `Selection` with min 0, asked while the effect resolves |
| 4-9 to 4-9-2-2 | "base" power or cost: the printed value, which some effects set | — | ✅ `Change.SetBasePower`, `SetBaseCost`, `PermanentEffect.BasePower`, `BaseCost`: the highest set value wins (`Lookup.basePower`, `baseCost`); `Predicate.BasePowerAtMost`, `BaseCostAtMost` |
| 4-10, 4-10-1 | if an "if" clause fails, what follows it in that text fails too | `Effect.If(conditions, effect)` | ✅ `Triggers.resolve` |
| 4-10-2 | a failed "then" clause doesn't stop the next one | `All` carries on after a failed part | ✅ `Triggers.resolveList` |
| 4-11 to 4-11-2 | "remove" means moving a card from its area to another | a word for moving a card | ➖ the moves the engine has: `KO`, `ReturnToHand`, `Move` |
| 4-12 to 4-12-2 | « Set Power to 0 »: lower power by its current amount for a while, nothing if already negative | — | ✅ `Effect.SetPowerToZero`: a −(its power when applied) modifier, nothing if it's 0 or less |

### Chapter 5: Game setup

| Rule | Says | What it means for the engine | Implemented? |
|---|---|---|---|
| 5-1, 5-1-1 | before the game, each player prepares a Leader, a deck and a DON!! deck | — | ✅ `ValidDeck`; the DON!! deck is the Leader's `maxDon` |
| 5-1-2 | 1 Leader, a 50-card deck, 10 DON!! | a game only starts with a `ValidDeck` | ✅ `ValidDeck.from`, `DeckRules.scala` |
| 5-1-2-1 | the deck holds Characters, Events and Stages | `DeckCard` union type: a Leader in the deck doesn't compile | ✅ the type system |
| 5-1-2-2 | only cards of the Leader's colors | every color of the card must be on the Leader | ✅ `DeckRules.scala` |
| 5-1-2-3 | at most 4 cards with the same card number | count by `Card.id` | ✅ `DeckRules.scala` |
| 5-1-2-4 to 5-1-2-4-2 | card text can replace the deck rules: the deck can, or can't, contain a number of some cards | a card's own copy limit (or any number) replaces the 4; a Leader's text can exclude cards | ✅ `DeckRule` (`CopyLimit`, `CantInclude`), `copyLimit`, `excludedBy` in `deckErrors` (4g step 4) |
| 5-2 to 5-2-1-3 | present a legal deck, shuffle it, place the Leader face-up | — | ✅ `Setup.newGame` takes two `ValidDeck`s, shuffles both through the seed and places the Leaders |
| 5-2-1-4, 5-2-1-4-1, 5-2-1-5 | someone is picked to choose going first or second | a seeded coin flip, then `GoFirst` / `GoSecond` | ✅ `PregameSteps.scala` |
| 5-2-1-5-1, 5-2-1-5-2 | "At the start of the game" Leader effects, the chooser's first; a deck they change is shuffled | — | ✅ `Timing.StartOfGame` on Leaders; `chooseOrder` pauses setup at `Pregame.StartOfGame` with `GameStarting` (the chooser's triggers first, `firstToAct`); `finishStartOfGame` shuffles a deck that changed, then deals |
| 5-2-1-6, 5-2-1-6-1 | draw 5; first player first, each may redraw once (return, reshuffle, draw 5) | `Mulligan` / `KeepHand`; the shuffle goes through the seed | ✅ `PregameSteps.scala`, `withRng` |
| 5-2-1-7 | life = top cards of the deck, so the deck's top card ends at the bottom of life | life order matters for which card is taken first | ✅ `PregameSteps.scala` |
| 5-2-1-8 | the first player starts their turn | — | ✅ `startGame` |

### Chapter 6: Game progression

| Rule | Says | What it means for the engine | Implemented? |
|---|---|---|---|
| 6-1 to 6-1-2 | Refresh → Draw → DON!! → Main → End | one `step` runs from Refresh to Main; the End Phase resolves, then the turn passes | ✅ `enterPhase`, `finishTurn` |
| 6-2-1 | effects "until the start of your next turn" end | needs a new duration | ✅ `Duration.UntilYourNextTurn` becomes `Expiry.StartOfTurn(n)` when applied; the Refresh Phase of turn n removes it (`expire`) |
| 6-2-2 | "at the start of your turn" effects activate | would listen to `TurnStarted` | ✅ `Timing.StartOfYourTurn`, `StartOfOpponentsTurn` from `TurnStarted`; the Refresh Phase pauses for them, then `finishRefresh` does 6-2-3 and 6-2-4 |
| 6-2, 6-2-3, 6-2-4 | given DON!! go back to the cost area; everything rested becomes active | refresh resets DON!! and rested flags, the Stage's too | ✅ `finishRefresh`, after 6-2-1 and 6-2-2; a card that "won't become active" (`Restriction.BecomeActive`) stays rested |
| 6-3, 6-3-1 | draw 1; the first player skips it on their first turn | — | ✅ `enterPhase(Draw)` |
| 6-4, 6-4-1 to 6-4-3 | add 2 DON!! (1 on the first player's first turn), fewer if the DON!! deck runs out | capped at the Leader's `maxDon`; effects that add DON!! use the same rule | ✅ `addDonFromDeck`, `DonAdded` |
| 6-5, 6-5-2, 6-5-2-1 | in the Main Phase, play cards, activate effects, give DON!! and battle, in any order, as often as wanted; then the End Phase | — | ✅ `mainStep`, `legalActions`; `EndTurn` enters the End Phase |
| 6-5-1 | "at the start of the Main Phase" effects activate | a new timing at the start of the Main Phase | ✅ `Timing.StartOfYourMainPhase`, `StartOfOpponentsMainPhase` from `MainPhaseStarted`, before the player acts |
| 6-5-3, 6-5-3-1 | in Main: play Characters and Stages, activate [Main] Events | one action per kind of card | ✅ `PlayCharacter`, `PlayStage`, `ActivateEvent` |
| 6-5-4, 6-5-4-1 | the turn player activates [Main] and [Activate: Main] effects | `Activate(ref, index)` and `ActivateEvent(cardId)` in the Main Phase | ✅ `Activate.scala`, `EventCards.scala` |
| 6-5-5, 6-5-5-1 to 6-5-5-3 | give an active DON!! to your Leader or a Character: +1000 power during your turn, as often as you like | `AttachDon(target)`; never to a Stage | ✅ `attachDon`, `powerOf` |
| 6-5-5-4 | DON!! on a card that leaves play go back to the cost area rested | — | ✅ on K.O., return to hand and the full-board trash |
| 6-5-6 to 6-5-6-2 | neither player battles on their first turn | no attacks on turns 1 and 2, Rush included | ✅ `canAttackThisTurn` |
| 6-6 to 6-6-1-1 | End Phase: [End of Your Turn] and [End of Your Opponent's Turn] activate | `EndPhase` event | ✅ `collectTriggers` |
| 6-6-1-1-1 | each of them only activates once | collected once per End Phase | ✅ `collectTriggers` |
| 6-6-1-1-2 | [End of Your Turn] first, then [End of Your Opponent's Turn] | turn player's group first | ✅ `collectTriggers` order |
| 6-6-1-1-3, 6-6-1-1-4 | each player orders their own end-of-turn effects | an order question when it matters | ✅ `Question.OrderTriggers` |
| 6-6-1-2, 6-6-1-3 | then "during this turn" effects end | expire after the End Phase triggers | ✅ `expire` of `Expiry.EndOfTurn` in `finishTurn` |
| 6-6-1-4 | the turn passes to the other player | also clears [Once Per Turn] uses | ✅ `finishTurn` |

### Chapter 7: Card attacks and battles

| Rule | Says | What it means for the engine | Implemented? |
|---|---|---|---|
| 7-1, 7-1-1, 7-1-1-1, 7-1-1-2 | rest an active Leader or Character to attack the opponent's Leader or a rested Character | `Attack(attacker, target)` | ✅ `attackActions`, `attackWith` |
| 7-1-1-3 | [When Attacking] and [On Your Opponent's Attack] activate | the battle waits in the Attack step while they resolve | ✅ `BattleStep.Attack`, `endAttackStep` |
| 7-1-1-4 | attacker or target moved in the Attack Step: go to the End of the Battle | no Block or Counter Step, no damage | ✅ `endAttackStep` moves to `BattleStep.EndOfBattle`, so the battle still ends normally (7-1-5); `bothStillThere` |
| 7-1-2, 7-1-2-1 | Block Step: one [Blocker] per battle | blocking moves straight on to the Counter Step | ✅ `block`, `blockers` |
| 7-1-2-2 | activating [Blocker] fires [On Block] | `Blocked` event | ✅ `collectTriggers` |
| 7-1-2-3 | attacker or target moved in the Block Step: go to the End of the Battle | checked once the [On Block] effects have resolved; no Counter Step then | ✅ `BattleStep.EndOfBlock`, `endBlockStep` (to `BattleStep.EndOfBattle`), `bothStillThere` (R8, fixed) |
| 7-1-3 to 7-1-3-1-1 | Counter Step: trash Characters with a counter value for power this battle | `Counter(cardId, target)`, any number of times | ✅ `counterActions`, `playCounter` (`GameEvent.CounterUsed`) |
| 7-1-3-1-2 | pay for and trash a [Counter] Event | `ActivateEvent` in the Counter Step, paid with the defender's active DON!! | ✅ `activateEvent`, `counterActions` (4f step 2) |
| 7-1-3-1-3 | attacker or target moved by the end of the Counter Step: no Damage Step | — | ✅ `resolveBattle` finds no power and moves to `BattleStep.EndOfBattle` without damage |
| 7-1-4 to 7-1-4-1-1 | Damage Step: the attacker wins on equal or higher power; a Leader takes 1 damage | — | ✅ `resolveBattle`, `damageLeader` |
| 7-1-4-1-1-1 | 0 life when damage is determined: the attacker wins | checked once, before any card moves | ✅ `damageLeader` |
| 7-1-4-1-1-2 | otherwise the top life card goes to the hand, or its [Trigger] is activated | one life card at a time, so a [Trigger] can pause the damage | ✅ `takeLife` |
| 7-1-4-1-1-3 | 2 or more damage repeats the life card move | Double Attack against 1 life takes it but doesn't win | ✅ `damageLeader` |
| 7-1-4-1-2 | a Character that loses is K.O.'d | the battle waits while [On K.O.] resolves | ✅ `koCharacter`, `BattleStep.EndOfBattle` |
| 7-1-4-2 | a weaker attacker loses and nothing happens | — | ✅ `resolveBattle` |
| 7-1-5, 7-1-5-1, 7-1-5-3 to 7-1-5-5 | End of the Battle: "during this battle" effects end | — | ✅ `closeBattle` (`BattleEnded`, `BattleStep.Ended`), then `endBattle`: `expire` of `Expiry.EndOfBattle` |
| 7-1-5-2 | "at the end of the battle" and "if this … battles" effects activate | a new timing at the End of the Battle | ✅ `Timing.EndOfThisBattle` on the cards that battled and delayed `Effect.Later(Moment.EndOfThisBattle, …)`, from `BattleEnded`, while "during this battle" effects still apply |

### Chapter 8: Activating and resolving effects

| Rule | Says | What it means for the engine | Implemented? |
|---|---|---|---|
| 8-1, 8-1-1, 8-1-3 | an effect is what a card's text and cost command; four kinds: auto, activate, permanent, replacement | definitions; each kind has its own row | ➖ auto: `Timing`; activate: [Activate: Main], [Main]; permanent: `Permanent`; replacement: not supported (8-1-3-4) |
| 8-1-2 | "may": the player can decline; otherwise do as much as possible | "you may" becomes a yes/no question | ✅ `Effect.May`, `Question.YesNo` |
| 8-1-3-1 to 8-1-3-1-2 | auto effects activate every time their event happens | events go in, triggers come out | ✅ `collectTriggers`, the trigger queue |
| 8-1-3-1-3 | if the source moved before activation, it doesn't activate | — | ✅ checked in `activate` |
| 8-1-3-2 to 8-1-3-2-2 | activate effects: [Activate: Main] and [Main], in the turn player's Main Phase, some with costs or conditions | — | ✅ `Timing.ActivateMain`, `Timing.Main`, `activatable`, `usableNow` |
| 8-1-3-3 to 8-1-3-3-2, 8-1-3-3-4 | permanent effects apply while valid, some only with conditions | calculated in `powerOf` from both players' cards | ✅ `permanentPower` |
| 8-1-3-3-3 | "under the rules" permanent effects work even from a secret area | — | ✅ deck-construction text (`DeckRule`, 5-1-2-4) and the names, types and attributes a card also has (`IdentityText`, 2-1-3) are read wherever the card is; a negation doesn't touch them |
| 8-1-3-3-5 | the order permanent effects are applied in when they affect each other | — | ✅ `permanentsApplied`: the turn player's effects, then the other player's, each reading the others' results, repeated until nothing changes; an effect never reads its own result, so a single self-referring effect settles (read literally, step III would never end for one) |
| 8-1-3-4 to 8-1-3-4-7 | replacement effects ("instead") | must act before an event happens, not after | ✅ `PermanentEffect.Replace` for K.O.s (in battle, by an effect, by the opponent's effect) and removals by the opponent's effect; every K.O. and return goes through `happen`: only possible ones offered (8-1-3-4-5), the card's own first, then the turn player's, then the other's (8-1-3-4-2), declinable (8-1-3-4-1), never twice (8-1-3-4-3), carried out as the owner's (8-1-3-4-7), a return to hand replaceable in turn (8-1-3-4-6) |
| 8-1-4 to 8-1-4-2 | continuous effects last a stated time | `Modifier(owner, target, amount, until)` | ✅ `Duration` in card text (this battle, this turn, until the start of your next turn, until the end of your opponent's next turn) becomes a fixed `Expiry` when applied (`expiryOf`); power, keywords and "can't" are all `Modifier`s |
| 8-2, 8-2-1 to 8-2-4 | effects that make other effects valid or invalid | — | ✅ `Effect.Negate`, `PermanentEffect.Negate` (all effects, or one timing); `effectChanges` and `abilityNow`: an invalid ability isn't queued or activated, no choice, no cost (8-2-1-1); invalid permanent effects don't apply, invalid keywords are gone; "valid only if" is an effect's own conditions (8-2-1-2); not "no base effect" (8-2-2); what resolved stays (8-2-3); a keyword gained after the negation stays (8-2-4) |
| 8-3, 8-3-1 | the text before ":" is the activation cost | `Ability.cost: List[Cost]` | ✅ `Costs.scala` |
| 8-3-1-1 | several costs are paid in order from the top | pay each cost, then the effect | ✅ `Effect.WithCost` pays them in order before the effect |
| 8-3-1-2, 8-3-1-7, 8-3-2-2 | costs or conditions added, or a cost replaced, by other effects | — | ✅ `PermanentEffect.ExtraCost`, `ExtraCondition`, `CostInstead` for one timing of the targeted cards; `abilityNow` adds them: added costs after the printed one, added conditions checked too, and with a replaced cost the player chooses which way to pay among those they can (`payWith`) |
| 8-3-1-3 | if any part can't be paid, none of it can | an unpayable ability isn't activated; nobody is asked if the public counts show it (DON!!, hand size, the card rested), otherwise "you may" is asked with only No, so the other player can't tell what the hand holds (C10) | ✅ `canPay` = `canPayByCounts` + `enoughInHand` (shared resources counted together); `canSayYes` |
| 8-3-1-3-1 | a cost that becomes unpayable while being paid: pay as much as possible, and the effect after the colon doesn't happen | each cost is checked just before it's paid; one that falls short is paid as far as possible, the costs after it too, and the effect is dropped | ✅ `Effect.WithCost`; `payCost` pays as much as it can (R9, fixed) |
| 8-3-1-4 | costs can be optional ("you may"); not paying means no effect | "you may [cost]:" asks first | ✅ `withCost` |
| 8-3-1-5 | ① means rest that many active DON!! | — | ✅ `Cost.RestDon` |
| 8-3-1-6 | DON!! −X means return X DON!! from the field to the DON!! deck | the player picks where each comes from when it matters | ✅ `Cost.DonMinus`, `Question.ReturnDon` |
| 8-3-1-8 | "when ..." is an effect's activation timing; some keywords have one | — | ✅ `Timing` |
| 8-3-2, 8-3-2-1, 8-3-2-3 to 8-3-2-5 | [DON!! xX], [Your Turn], [Opponent's Turn] are conditions, and all must hold | `Ability.conditions` | ✅ `conditionMet` |
| 8-3-3 | an "if" clause stops what follows while it isn't met | — | ✅ `Effect.If` |
| 8-4, 8-4-1 to 8-4-1-5 | to activate: check conditions, pay costs, activate, resolve | the same path for auto and [Activate: Main] abilities | ✅ `withCost`, `activateAbility` |
| 8-4-2 | activating an Event: trash it, then do its effect | — | ✅ `activateEvent` (4f step 1) |
| 8-4-3 | an effect of a card in the Leader, Character or Stage area is carried out there | — | ✅ `cardsInPlay`, `activateAbility` |
| 8-4-4 | choices are made while the effect resolves | the engine stops with a question and the rest of the work | ✅ `Pending` and `Continuation` |
| 8-4-4-1 | choose as many as possible up to the number; "up to" also allows 0 | a minimum and a maximum on each choice | ✅ `Question.ChooseTargets`, `Question.ChooseCards` |
| 8-4-4-2 | from a secret area a player may choose nothing | hand and deck choices always allow 0; they're asked whenever the area has cards, even with nothing to choose (only Done), and never made for the player (C10) | ✅ `startSearch`, `startMove`, `payCost` |
| 8-4-4-3 | no stated target: the card itself, or the effect's player | `Target.This` | ✅ `Triggers.fixedTargets` |
| 8-4-4-4 | choosing cards from the deck: look at their faces | — | ✅ `Question.Search` shows the decider the cards looked at |
| 8-4-5 | auto effects on a card moving to an area only activate if that area is open | matters once there are "when a card is trashed"-style timings | ✅ the only move timing is [On K.O.]; a card a replacement sends to the hand or deck instead (`MovedFromField`) doesn't activate it, one sent to the trash does |
| 8-4-6 | an effect takes into account the continuous and permanent effects already applied | — | ✅ power and conditions are read from the state when the effect resolves (`powerOf`, `conditionMet`) |
| 8-5 to 8-5-4 | using an Event is "card activation", not "effect activation" | an `EventActivated` event for "when you activate an Event"; the card can be used even if its effect's cost can't be paid | ✅ `EventActivated` (4f step 1); nothing listens to it yet |
| 8-6, 8-6-1 | effects due at the same time: the turn player's first | one trigger group per player, turn player first | ✅ `collectTriggers`, `enqueue` |
| 8-6-1-1 | effects caused while resolving wait for the effects already due | new groups go to the back of the queue | ✅ `enqueue` |
| 8-6-2 | effects due during damage wait until all damage is done | the queue never resolves while a decision is pending | ✅ tested in `LifeTriggerTest` (4f step 4) |
| 8-6-2-1 | a [Trigger] pauses damage processing | damage becomes resumable, one life card at a time | ✅ `Effect.ContinueDamage` after the [Trigger] in its continuation (4f step 4) |
| 8-6-3 | effects caused by activating a card or effect wait until it has resolved | — | ✅ tested in `PlayEffectTest` and `ActivateTest` |

### Chapter 9: Rule processing

| Rule | Says | What it means for the engine | Implemented? |
|---|---|---|---|
| 9-1 to 9-1-2 | rule processing happens at once, even in the middle of an effect | defeat is checked during resolution, and nothing resolves after the game is over | ✅ `checkDefeat` after every action and after each draw or deck effect while resolving |
| 9-2 to 9-2-1-2 | defeat: damage at 0 life, or 0 cards in the deck; everyone who meets one loses | both decks empty at once is a draw | ✅ `checkDefeat`, `damageLeader` |

### Chapter 10: Keyword effects and keywords

| Rule | Says | What it means for the engine | Implemented? |
|---|---|---|---|
| 10-1, 10-2 | section headings: keyword effects, keywords | — | ➖ each keyword has its own row |
| 10-1-1, 10-1-1-1 | [Rush]: can attack the turn it's played | — | ✅ `attackers` |
| 10-1-2, 10-1-2-1 | [Double Attack]: 2 damage to the Leader | — | ✅ `resolveBattle` |
| 10-1-3, 10-1-3-1 | [Banish]: the life card is trashed, and its [Trigger] doesn't activate | — | ✅ `takeLife(banish = true)` trashes it without the [Trigger] question |
| 10-1-4, 10-1-4-1 | [Blocker]: rest it in the Block Step to become the target | — | ✅ `blockers`, `block`; an effect can forbid activating it on a card (`Restriction.Block`) or for a player (`PlayerCant.ActivateBlocker`, its condition read in the Block Step): `cantActivateBlocker` |
| 10-1-5, 10-1-5-1 to 10-1-5-3 | [Trigger]: reveal it and activate it instead of taking the card, or don't; the card is in no area while it resolves, then trashed | a question per life card (every one, Phase 5); a place outside every zone that the 50-card count includes; "Play this card" is the "unless otherwise specified" | ✅ `LifeTriggers.scala`, `Player.resolving`, `Zone.NoArea`; `Effect.PlayThis` (4f steps 4 and 5) |
| 10-1-6, 10-1-6-1 | [Rush: Character]: can attack the opponent's Characters the turn it's played | a Character played this turn may attack, but only rested Characters, never the Leader; [Rush] on the same card wins | ✅ `attackers`, `targetsFor` |
| 10-1-7, 10-1-7-1 | [Unblockable]: the opponent can't block it | — | ✅ `blockers` |
| 10-2-1 to 10-2-1-2 | K.O.: trashed by a battle or an effect, into the owner's trash | — | ✅ `koCharacter`, `Effect.KO` |
| 10-2-1-3 | a card trashed any other way isn't K.O.'d | no [On K.O.] for a rule trash | ✅ `CharacterKOd` only comes from `koCharacter` |
| 10-2-2, 10-2-2-1 | [Activate: Main]: in the Main Phase, not in battle | listed only when conditions, cost and [Once Per Turn] allow it | ✅ `activateActions`, `usableNow` |
| 10-2-3, 10-2-3-1, 10-2-3-1-1 | [Main] Events: Main Phase, not in battle (or when a [Trigger] says so) | `ActivateEvent` only in the Main Phase with no battle open; a [Trigger] can activate it without paying (10-2-3-1-1) | ✅ `activateEvent` (4f step 1), `Effect.ActivateThisMain` (4f step 5) |
| 10-2-4, 10-2-4-1 | [Counter] Events: only in the opponent's Counter Step | in a battle `ActivateEvent` is the defender's; the Block Step and the Main Phase refuse a [Counter] | ✅ `battleStep`, `activateEvent` (4f step 2) |
| 10-2-4-1-1, 10-2-4-1-2 | an effect (e.g. a [Trigger]) may activate a [Counter], only if it says "activate [Counter]" | — | ✅ `Effect.ActivateThisCounter`, like `ActivateThisMain` (`activateTriggerEvent`); each activates only its own timing |
| 10-2-5, 10-2-5-1 | [When Attacking]: when you declare an attack | `AttackDeclared` event | ✅ `collectTriggers` |
| 10-2-6, 10-2-6-1 | [On Play]: when the card is played | `CharacterPlayed` event, also when played by an effect | ✅ `collectTriggers`, `placeCharacter` |
| 10-2-7, 10-2-7-1, 10-2-8, 10-2-8-1 | [End of Your Turn] / [End of Your Opponent's Turn] | — | ✅ `EndPhase` event |
| 10-2-9, 10-2-9-1 | [DON!! xX]: at least X DON!! given to this card | — | ✅ `Condition.DonAtLeast` |
| 10-2-10, 10-2-10-1 | DON!! −X: return X DON!! from the Leader, Character and cost areas to the DON!! deck | a cost; where each DON!! comes from is the player's choice when it matters | ✅ `Cost.DonMinus`, `Question.ReturnDon` (see 8-3-1-6) |
| 10-2-11, 10-2-11-1, 10-2-12, 10-2-12-1 | [Your Turn] / [Opponent's Turn] | — | ✅ `Condition.YourTurn`, `Condition.OpponentsTurn` |
| 10-2-13, 10-2-13-1, 10-2-13-3 | [Once Per Turn]: once per turn; afterwards neither the effect nor its cost again | a used ability isn't queued, listed or activated | ✅ `GameState.usedOnce` |
| 10-2-13-2 | each card with the effect gets its own use | the key is card instance and ability | ✅ `OnceKey` |
| 10-2-13-4 | a card that leaves and comes back can use it again | a new instance id is a new key | ✅ `OnceKey` |
| 10-2-13-5 | if paying fails partway, it still counts as used | used on Yes, before paying | ✅ `Question.YesNo.once` |
| 10-2-14, 10-2-14-1 | "Trash": choose a card from your hand and put it in the trash | a cost or an effect choosing from the hand; the hand's owner chooses | ✅ `Cost.TrashFromHand`, `Move(Hand → Trash)` |
| 10-2-15, 10-2-15-1 | [On Block]: when you activate [Blocker] | — | ✅ `Blocked` event |
| 10-2-16, 10-2-16-1 | [On Your Opponent's Attack]: after the attacker's [When Attacking] | — | ✅ `collectTriggers` order |
| 10-2-17 to 10-2-17-2 | [On K.O.]: conditions checked on the field, then it resolves from the trash | the card is kept as it was on the field | ✅ `CharacterKOd(owner, card)`, `TriggerSource.KOd` |

### Chapter 11: Other

| Rule | Says | What it means for the engine | Implemented? |
|---|---|---|---|
| 11-1 to 11-1-1-3 | infinite loops | a loop must end or be declared | ✅ `positionOf` compares states with instance ids renamed in order (`model/Ids.scala`, derived from each type's shape); every decision this turn is kept (`GameState.loops`): from a position seen before, a choice leading where it led before isn't legal unless every choice does (11-1-1-2), compared as the deciding player sees it (C10); each player stops a loop at their own decisions, the fewer of the two (11-1-1-3); a position reached again through forced decisions only, or a step whose auto effects come back to the same position with no decision, is a draw (11-1-1-1, `GameEvent.InfiniteLoop`) |
| 11-2, 11-2-1 | a card moved from one secret area to another is revealed | a deck card going to the hand is shown | ✅ `RevealedToHand` event |
| 11-2-2 | a card revealed by an effect or cost is unrevealed again afterwards | — | ✅ a view shows a revealed card only in its event; afterwards the hand is only counted |
| 11-3, 11-3-1 | looking at secret cards is for the effect's player only | the other player's view of a search shows only how many cards | ✅ `LookedAtTop` names the player; `SecretQuestion.Search` only the count |
| 11-3-2 | looked-at cards stay in the deck | the 50-card count holds at every step | ✅ `Question.Search` holds a copy; the deck doesn't change until the end |
| 11-3-3 | cards looked at with no instruction go back to their area as they were | — | ✅ a search leaves the cards not taken in the deck and places them as its text says (`placeRemaining`) |

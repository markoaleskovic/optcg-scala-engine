# OPTCG Engine

A headless, deterministic rules engine for the One Piece Card Game, written in Scala 3.

The engine is a **pure state transition function**:

```scala
def step(state: GameState, action: Action): Either[GameError, GameState]
```

Nothing happens until a player submits an action. The engine has no game loop, no I/O and no hidden randomness. Any loop (the text driver, the tests, a future bot or UI) lives *outside* it. The same seed and the same actions always produce the same final state.

| | |
|---|---|
| Language / build | Scala 3.9.0, scala-cli (pinned in `project.scala`) |
| Dependencies | none at runtime; munit 1.0.0 for tests |
| Size | ~510 lines of engine/driver code, ~480 lines of tests (48 tests) |
| Status | Phases 0–3 done (vanilla game playable end to end). Phase 4 (effects) next. |

```mermaid
flowchart LR
  P0["Phase 0<br/>Model + setup ✅"] --> P1["Phase 1<br/>Vanilla skeleton ✅"] --> P2["Phase 2<br/>Combat + counters ✅"] --> P3["Phase 3<br/>Tests + driver ✅"] --> P4["Phase 4<br/>Effects ⏳"]
```

---

## Contents

1. [Running it](#running-it)
2. [Design principles](#design-principles)
3. [Architecture](#architecture)
4. [Data model](#data-model)
5. [How the engine works](#how-the-engine-works)
6. [What has been done, phase by phase](#what-has-been-done-phase-by-phase)
7. [Testing](#testing)
8. [Known problems and rule deviations](#known-problems-and-rule-deviations)
9. [Phase 4 plan: effects](#phase-4-plan-effects)
10. [Critical constraints and risks](#critical-constraints-and-risks)
11. [Beyond Phase 4](#beyond-phase-4)

---

## Running it

```sh
scala-cli run . -- 7      # play a hot-seat game with seed 7 (default seed: 11)
scala-cli test .          # run the test suite
```

The driver prints the board and a numbered list of every legal action. Type a number to choose an action, or `q` (or Ctrl-D) to quit. During a battle, the prompt and the hand shown switch to the defender. At the end, the driver prints the seed and the full action history, which together reproduce the game exactly.

---

## Design principles

These are deliberate choices, and the tests are there to lock them in.

1. **Functional core, imperative shell.** All game logic is made of pure functions over immutable `case class`es. Only the driver (`optcg.driver.Main`) does I/O.
2. **One entry point.** Every change to the game goes through `step(state, action)`. `legalActions(state)` lists exactly the actions `step` will accept.
3. **Explicit randomness.** The only randomness is the `seed: Long` passed to `Setup.newGame` and stored in `GameState.seed`. Nothing uses an ambient RNG.
4. **Errors are values.** Illegal actions return `Left(GameError.…)`. The engine never throws for bad input.
5. **No effect libraries** (Cats Effect, ZIO, …) and no sbt. It uses plain Scala 3 with scala-cli.

---

## Architecture

```mermaid
flowchart TB
  user(["Player at the terminal"])

  subgraph shell["optcg.driver: imperative shell"]
    main["Main.scala<br/>@main play, gameLoop, readChoice<br/>(stdin / stdout)"]
    render["Render.scala<br/>render, describe, showCard<br/>(pure string building)"]
    decks["SampleDecks.scala<br/>50-card red deck"]
  end

  subgraph core["Functional core: pure and deterministic"]
    engine["optcg.engine<br/>step, legalActions, enterPhase,<br/>Setup.newGame, Action, GameError"]
    model["optcg.model<br/>GameState, Player, Card,<br/>CardInPlay, CardRef, Battle, enums"]
  end

  tests["src/test: munit suites<br/>(package optcg.engine)"]

  user <-->|"numbers in, board out"| main
  main --> render
  main --> decks
  main -->|"step(state, action)"| engine
  render --> engine
  engine --> model
  decks --> model
  tests --> engine
```

Dependencies point one way only: `driver → engine → model`. The model knows nothing about rules, and the engine knows nothing about terminals.

### File map

| Package | File | Contents |
|---|---|---|
| `optcg.model` | `Card.scala` | `Card` (sealed: `Leader`, `Character`, `Event`, `Stage`), `Deck`, `Status`, `CardInPlay`, `CardRef` |
| | `Enums.scala` | `Color`, `Phase`, `PlayerId`, `GameResult` |
| | `GameState.scala` | `GameState`, `Battle` |
| | `Player.scala` | `Player` |
| `optcg.engine` | `Engine.scala` | `step`, `mainStep`, `battleStep`, `legalActions`, play/attack/DON/counter/battle logic, `powerOf`, `actingPlayer` |
| | `Phases.scala` | `enterPhase` (turn structure), `updatePlayer`/`updateActive`/`updateOpponent`, `opponent` |
| | `Setup.scala` | `shuffle`, `draw`, `Setup.newGame` |
| | `Action.scala` | `Action` enum: `EndTurn`, `PlayCharacter`, `Attack`, `AttachDon`, `Counter`, `NoCounter` |
| | `GameError.scala` | `GameError` enum |
| `optcg.driver` | `Main.scala`, `Render.scala`, `SampleDecks.scala` | text driver |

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
  }
  class Player {
    leader: Leader
    hand: List~Card~
    deck: List~Card~
    life: List~Card~
    board: List~CardInPlay~
    trash: List~Card~
    don: Int
    activeDon: Int
    leaderRested: Boolean
    leaderDon: Int
  }
  class Battle {
    attacker: CardRef
    target: CardRef
    counterPower: Int
  }
  class CardInPlay {
    instanceId: String
    card: Character
    rested: Boolean
    playedThisTurn: Boolean
    attachedDon: Int
    statuses: Set~Status~
  }
  class Card {
    <<sealed trait>>
    id: String
    name: String
    colors: Set~Color~
  }
  class Leader {
    life: Int
    power: Int
    maxDon: Int
  }
  class Character {
    cost: Int
    power: Int
    counter: Int
  }
  class Event {
    cost: Int
  }
  class Stage {
    cost: Int
  }
  class CardRef {
    <<enum>>
    Leader
    Char(instanceId)
  }

  GameState *-- "2" Player
  GameState o-- "0..1" Battle
  Player *-- "0..5" CardInPlay
  Player --> Leader
  CardInPlay --> Character
  Battle --> CardRef
  Card <|-- Leader
  Card <|-- Character
  Card <|-- Event
  Card <|-- Stage
```

Notes on the model:

- **DON!! is stored as counts, not cards.** `don` is how many DON!! the player has in play, and `activeDon` is how many are still unspent this turn. DON!! attached to cards is held in `leaderDon` and `CardInPlay.attachedDon`. The DON!! deck is implicit: `leader.maxDon - don`. Attached DON!! goes back automatically because Refresh sets `activeDon = don` and clears the attachments.
- **Only cards on the board have identity.** A card played from hand gets a unique `instanceId` (`"c0"`, `"c1"`, …) minted from `nextInstanceId`. Cards in hand, deck, life and trash are plain card definitions, and actions refer to them by card id (`PlayCharacter("SCOUT")`).
- **`CardRef`** refers to a card in play from a player's point of view: their `Leader`, or a `Char(instanceId)`. Which player is meant comes from context (the turn player or their opponent).
- **`turnCount`** counts both players' turns. Turn 1 is P1's first turn, turn 2 is P2's first turn, and attacks are allowed from turn 3.

---

## How the engine works

### `step`: action dispatch

```mermaid
flowchart TD
  A["step(state, action)"] --> B{"game over?"}
  B -->|yes| E1["Left(GameOver)"]
  B -->|no| C{"phase == Main?"}
  C -->|no| E2["Left(WrongPhase)"]
  C -->|yes| D{"battle open?"}

  D -->|None| MS["mainStep"]
  MS -->|EndTurn| P["enterPhase(End, state)"]
  MS -->|PlayCharacter| PC["playCharacter<br/>pay cost, mint instanceId, add to board"]
  MS -->|Attack| AW["attackWith<br/>rest attacker, open Battle"]
  MS -->|AttachDon| AD["attachDon<br/>activeDon - 1, attach to Leader or Char"]
  MS -->|"Counter / NoCounter"| E3["Left(NoBattle)"]

  D -->|"Some(battle)"| BS["battleStep"]
  BS -->|Counter| PCo["playCounter<br/>trash card, counterPower += counter"]
  BS -->|NoCounter| RB["resolveBattle"]
  BS -->|"anything else"| E4["Left(BattlePending)"]

  RB -->|"atk < dfn"| N["no effect"]
  RB -->|"atk >= dfn, target Leader"| DL["damageLeader<br/>top life card to hand,<br/>or attacker wins if life is empty"]
  RB -->|"atk >= dfn, target Char"| KO["koCharacter<br/>character to trash"]
```

Each handler validates with a `for` comprehension over `Either`. The first failing `Either.cond(...)` short-circuits and becomes the returned `GameError`.

### Turn structure

```mermaid
stateDiagram-v2
  [*] --> Refresh: Setup.newGame (turnCount 0)
  Refresh --> Draw: turnCount + 1, un-rest everything, return DON
  Draw --> Don: draw 1 card (turn 1 skips the draw)
  Draw --> GameOver: deck is empty when drawing
  Don --> Main: add 1 DON on turn 1, 2 after, capped at maxDon
  Main --> Main: PlayCharacter, AttachDon, Attack and battle
  Main --> GameOver: leader hit with no life left
  Main --> End: EndTurn
  End --> Refresh: turn passes to the opponent
  GameOver --> [*]
```

`enterPhase` is a recursive function. Refresh → Draw → Don → Main runs **in a single call**, and only Main stops and waits for input. `EndTurn` therefore goes straight to the opponent's Main phase in one `step`.

### Battle and the counter step

```mermaid
sequenceDiagram
  actor A as Attacker (turn player)
  participant E as Engine
  actor D as Defender

  A->>E: Attack(attacker, target)
  E->>E: check turn > 2, attacker active and not new, target is Leader or a rested Char
  E->>E: rest attacker, battle = Some(Battle(attacker, target))
  loop zero or more counters
    E-->>D: legalActions = Counter(id) for each distinct counter card, plus NoCounter
    D->>E: Counter(cardId)
    E->>E: trash the card, counterPower += card.counter
  end
  D->>E: NoCounter
  E->>E: battle = None, compare attacker power with target power + counterPower
  alt attacker wins and target is the Leader
    E->>E: top life card to hand (or attacker wins the game if life is empty)
  else attacker wins and target is a Character
    E->>E: KO the character into the trash
  else defender wins
    E->>E: nothing happens
  end
  E-->>A: back in Main, the attacker acts again
```

Power is calculated by `powerOf`: base power + 1000 per attached DON!!, with the DON!! bonus applying **only during the owner's turn**. Ties go to the attacker. `actingPlayer(state)` is the defender while a battle is open, and the turn player otherwise.

### Legal actions

`legalActions(state)` builds the full list of actions `step` accepts:

- **No battle open:** `playActions` (affordable characters in hand, deduplicated, board < 5) ++ `donActions` (attach to Leader or any own character, if `activeDon > 0`) ++ `attackActions` (every attacker × target pair, from turn 3) ++ `EndTurn`.
- **Battle open:** `counterActions`, which is one `Counter(id)` per distinct character in the defender's hand with counter > 0, plus `NoCounter`.
- **Game over:** `Nil`.

### Setup and the seed

```mermaid
flowchart LR
  s0["seed (from caller)"] --> sh1["shuffle P1 deck<br/>draw 5 hand, then leader.life life cards"] --> s2["seed2"]
  s2 --> sh2["shuffle P2 deck<br/>same"] --> s3["seed3"] --> gs["GameState.seed"]
  gs -.->|"not used yet"| fut["future mid-game randomness"]
```

`shuffle` builds a `scala.util.Random(seed)`, shuffles, and returns the next seed using `rng.nextLong()`. The RNG object never escapes, so `shuffle` is still a pure function of its inputs. `Setup.newGame` finishes with `enterPhase(Refresh, …)`, so the state it returns is already P1's turn 1 Main phase.

### The driver loop

```mermaid
flowchart TD
  start["play(args)<br/>seed = first arg, or 11"] --> ng["Setup.newGame(red, red, seed)"] --> loop
  loop["gameLoop(state, history, seed)"] --> r["println(render(state))"] --> over{"state.result?"}
  over -->|"Some(Winner)"| fin["print winner, seed and action history"]
  over -->|None| menu["print numbered legalActions"] --> rc["readChoice"]
  rc -->|"invalid input"| rc
  rc -->|"q or EOF"| quit["Quit."]
  rc -->|"index i"| st["step(state, legal(i))"]
  st -->|"Right(next)"| loop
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
**How:** an attack doesn't resolve immediately. It **opens a `Battle`** stored in `GameState.battle` and returns. This was the engine's first *pending decision*: while the battle is open, `step` sends actions to `battleStep`, and `legalActions` offers only the defender's counter choices. `NoCounter` closes the battle and calls `resolveBattle`. Counter cards are trashed, and their value is added to `Battle.counterPower`.

### Phase 3: Driver and tests (`70efbe7`, `3ea6a3c`)
**What:** 48 munit tests and the hot-seat text driver.
**How:**
- The tests share an `EngineSuite` base class with fixtures. `newGame` gives a real game, while `player`, `inPlay` and `midGame` build exact mid-game positions by hand. The `run` and `rejected` helpers apply actions.
- `DeterminismTest` plays whole random games driven by a *test-side* seeded RNG and checks the invariants after every step.
- The driver separates pure rendering (`Render.scala`) from I/O (`Main.scala`).
- This phase also moved the code into packages (`optcg.model` / `optcg.engine` / `optcg.driver`), pinned Scala 3.9.0, removed unused errors, and deduplicated `PlayCharacter` in `legalActions`.

---

## Testing

| Suite | Tests | Covers |
|---|---:|---|
| `SetupTest` | 6 | hand/life dealing, first-turn DON!! and draw, same seed → same deal |
| `TurnTest` | 5 | turn passing, refresh, DON!! cap, deck-out loss |
| `PlayCharacterTest` | 5 | cost payment, instance ids, not-in-hand, too expensive, full board |
| `DonTest` | 6 | attaching, +1000 only on owner's turn, DON!! returning after KO |
| `CombatTest` | 13 | attack legality, rest, battle opening, damage, ties, KO, winning |
| `CounterTest` | 9 | counter power, saving the leader, repeated counters, rejection cases |
| `DeterminismTest` | 4 | same seeds → identical games, replay reproduces state, 20 random games all finish |

For each of 20 random games, `DeterminismTest` checks the following after **every** step:
- each player has exactly 50 cards across all zones
- board ≤ 5
- `0 ≤ activeDon ≤ don ≤ maxDon`
- `legalActions` is empty exactly when the game is over
- every action `legalActions` offered was accepted by `step`

---

## Known problems and rule deviations

### Rule deviations in the vanilla game

Check these against the official *Comprehensive Rules* before fixing them.

| # | Rule | Engine today | Official |
|---|---|---|---|
| R1 | Mulligan | not implemented | each player may redraw their opening hand once |
| R2 | Full board | 6th character is rejected (`BoardFull`) | you may trash one of your characters to make room |
| R3 | Deck-out | lose when trying to draw from an empty deck in the Draw phase | lose as soon as your deck has 0 cards |
| R4 | Deck building | no validation | exactly 50 cards, max 4 copies per card number, colors must match the leader. `SampleDecks.red` (16 Scouts) and the test deck break the 4-copy rule |
| R5 | First player | always P1 | decided at random or by choice |
| R6 | Counter target | counter power is added to the `Battle` | counter gives +power to your Leader or one of your Characters for the battle. Same result in a vanilla game, but `powerOf(target)` doesn't include it (matters in Phase 4) |
| R7 | Events and Stages | exist in the model but can't be played. They're dead cards if put in a deck | playable with their effects (Phase 4) |

### Code-level issues

| # | Issue | Why it matters |
|---|---|---|
| C1 | **`GameState.phase` is effectively always `Main`.** Only the `Main` case of `enterPhase` writes the field, and Refresh/Draw/Don/End all run inside a single call. `WrongPhase` can't be reached through the public API. | The engine can't **pause** inside a phase. Phase 4 needs that for "[End of Your Turn]" effects that ask a question, or triggers during Refresh. |
| C2 | **`GameState.seed` is stored but never read after setup.** | Any mid-game randomness (shuffle after a search, random effects) must read *and update* `state.seed`, or determinism breaks silently. |
| C3 | **Replays depend on `scala.util.Random.shuffle`.** The Scala stdlib doesn't guarantee its algorithm across versions. | Pinning Scala 3.9.0 protects you for now. For replays that last across upgrades, use your own PRNG (e.g. SplitMix64) + Fisher–Yates. |
| C4 | **Only board cards have identity.** Hand/deck/life/trash hold card definitions, and actions use card ids. | That's fine while copies are identical. It breaks when a card needs identity outside the board ("return this card to hand, then play it again", once-per-turn tracking, face-up life cards). |
| C5 | **Point of view is hard-coded.** `koCharacter`, `damageLeader` and `playCounter` always act on `opponent(state.turn)`. | Effects that KO your *own* characters, or that act during the opponent's turn, need an explicit `owner: PlayerId`. |
| C6 | **Silent fallbacks.** `powerOf` returns 0 for an unknown instance id, and `showRef` prints the raw id. | Hides bugs. Return an `Option`/`Either`, or fail loudly in tests. |
| C7 | **Statuses never expire.** `Status` has 4 cases, only `CantAttack` is read, and nothing ever removes a status. | Phase 4 needs durations ("until end of turn", "during your opponent's next turn"). |
| C8 | **`legalActions` and `step` validate separately.** | They can drift apart. The tests check *legal ⇒ accepted* but not *illegal ⇒ rejected*. A property test that fires random malformed actions and expects `Left` would close the gap. |
| C9 | **No public API boundary.** Every helper is a public top-level `def` in `optcg.engine`. | The driver could start depending on internals. Consider `private[engine]` for helpers. |
| C10 | **Perfect information.** `GameState` holds everything, including hands and deck order, and the driver shows both boards plus the acting player's hand. | That's fine for hot seat. A bot, a network client or a UI needs a per-player *view* that hides secret information. |
| C11 | **Replay log is `toString` output.** | It's readable but not parseable. A real replay file needs a serializer. |
| C12 | An empty `project/` directory is left over in the root. | Harmless (git ignores empty directories). It can be deleted. |

---

## Phase 4 plan: effects

**Goal:** real cards with abilities work, the game stays deterministic, and every step is tested.

**Rule:** each sub-step leaves the game playable with all tests green. Refactors happen in the sub-step that first needs them, not all up front.

### The three core ideas

**1. Effects are data, interpreted by the engine.** A card's text becomes values:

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

**2. One general pending decision.** `Battle` already pauses the game waiting for a player, so generalize it:

```scala
enum Pending:
  case Battle(...)                                    // today's battle, grown into steps
  case ChooseTargets(chooser: PlayerId, candidates: List[CardRef], upTo: Int, andThen: TargetedEffect)
  case YesNo(chooser: PlayerId, effect: Effect)
```

`andThen` stores the rest of the effect as data, so resolution can pause and continue on the next `step`. `legalActions` and `actingPlayer` then just read the pending decision.

**3. Modifiers with durations.** "+2000 power this turn" becomes `Modifier(target, amount, expires)` stored in the state. `powerOf` adds up the active modifiers, and phase transitions remove expired ones. The DON!! bonus and counter power (R6) can both be expressed as modifiers.

### Planned effect pipeline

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

### Planned battle steps (from 4b)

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
| **4a** | Keywords: **Rush**, **Double Attack**, **Banish** | `enum Keyword` and `keywords: Set[Keyword] = Set.empty` on `Character`. Rush: `attackers` allows `playedThisTurn` when the card has Rush (the turn ≤ 2 rule still applies). Double Attack: deal damage twice. Banish: the life card goes to the trash, not the hand. | none | one suite per keyword. Check the official ruling for Double Attack against 1 remaining life. |
| **4b** | **Blocker** and battle steps | `Battle` gets a `step` field (Block → Counter). In the Block step the defender may rest an active Blocker to become the new target. New actions are `Block(instanceId)` and `NoBlock`. | `actingPlayer`/`legalActions` switch on the battle step | blocker redirects the attack, rested blockers can't block, `CantBlock` status |
| **4c** | Triggered abilities with **no choices** ([On Play] draw, [When Attacking] +1000) | `abilities: List[Ability]` on cards, the `Timing`/`Effect` ADTs, `resolve`, and an event → trigger → queue pipeline. | Modifiers with durations (C7, R6). Pausable phases (C1) for end-of-turn triggers. | each effect in isolation, plus each timing firing exactly once |
| **4d** | **Choices**: "K.O. up to 1 …", "you may …" | the general `Pending`. Pick targets one at a time (`Select(ref)`, then `DoneSelecting`) instead of listing every subset. | `Battle` moves into `Pending`. Owner-aware helpers (C5). | resolution pauses and continues, invalid choices are rejected, determinism with choices |
| **4e** | **Costs and conditions**: DON!! ×N, DON!! −N, Once Per Turn, [Activate: Main], trash-as-cost | `Cost` and `Condition` ADTs, checked in `legalActions` *and* `step`. Once Per Turn uses a used-abilities set keyed by instance id, cleared each turn. DON!! −N lowers `don` (back to the DON!! deck). | Instance ids in every zone (C4) if a cost refers to a specific card | cost can't be paid → ability not offered. Once-per-turn resets. |
| **4f** | **Events**, **Stages**, life **[Trigger]** | `PlayEvent` with [Main] in Main and [Counter] in the counter step. A stage slot on `Player`, where a new stage replaces the old one. When a life card is taken, a `YesNo` pending lets the player activate its [Trigger] instead of adding it to hand. | R7 | each card type end to end, Banish skips Trigger |
| **4g** | **Card database and loader** | start with hand-written cards in a Scala `CardDb` object (no dependency). Later, a JSON file read with a library at the edge (driver). The engine only ever receives `Deck` values. Add a pure `validateDeck` (R4). | none | each real card's abilities against its text. Deck validation. |

Do **4a first**. It adds new rules without new machinery. **4d is the hardest step**, and the design of `Pending` should be settled before writing it.

---

## Critical constraints and risks

**Constraints the design must keep:**

1. **State stays plain, comparable data.** Don't put functions, mutable collections or `Random` instances in `GameState` or `Card`. `DeterminismTest` relies on `==`.
2. **Ordering is always explicit.** Don't let `Set`/`Map` iteration order decide anything in the game (which trigger runs first, which card is chosen). Use `List`, or sort explicitly. Today `Set`s are only used for membership checks (`colors`, `statuses`).
3. **The seed is threaded through every random operation.** Read `state.seed`, use it, and write the new seed back (C2). If one function uses an ambient RNG, replays break.
4. **Every question to a player is a `Pending` value.** The engine never "asks" in the middle of a function. It stores the question and the rest of the work, then returns.
5. **`legalActions` lists exactly what `step` accepts.** It's the contract that drivers, bots and the random-playout tests all depend on.

**Risks in Phase 4:**

| Risk | Mitigation |
|---|---|
| **The number of legal actions blows up.** "Choose up to 3 of 8" has 93 subsets, and listing them all makes `legalActions` huge. | Choose one at a time (`Select`, then `DoneSelecting`). |
| **Simultaneous triggers.** Several abilities fire on the same event. | The turn player's effects resolve first, in an order they choose. Make that order choice a `Pending` too. |
| **Replacement effects** ("if this would be K.O.'d, … instead") have to act *before* an event happens, not after. | Split actions into "would happen" and "happened" events. Design this in 4c even if it's only implemented later. |
| **Effect loops.** Two abilities that keep triggering each other. | Keep the `maxSteps` cap in random playouts, and assert the game still finishes. |
| **Hidden information.** Search effects ("look at the top 5, reveal up to 1") give one player private choices about deck contents. | Hide secret cards in per-player views (C10). Shuffles afterwards use the seed (C2). |
| **Rule accuracy.** Card rulings and errata change over time. | Name tests after the rule they check, and keep a version on card data. |
| **Card data rights.** Real card names and text belong to the game's publisher. | Fine for a personal project. Don't redistribute card text or images if the project is ever published. |
| **Performance** with `List` (`:+` is O(n)). | Irrelevant for humans and the current tests. Only revisit if a search-based bot needs millions of steps. Measure first. |

---

## Beyond Phase 4

None of this is committed to; it's a list of ideas.

- **Vanilla rule fixes R1–R5.** Mulligan, trash-to-play on a full board, deck-out timing, deck validation, first-player choice. They're small and can be done any time, even before Phase 4.
- **Replay files:** seed + serialized action list, loaded back by the driver.
- **A simple bot:** random or greedy over `legalActions`, with its own seeded RNG, like `DeterminismTest` already uses.
- **Per-player views** (C10), needed for any bot, network play or UI.
- **Other front ends:** a web UI or network server, built as new imperative shells around the same `step` function.

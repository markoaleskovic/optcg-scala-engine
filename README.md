# OPTCG Engine
[Note] I do not really expect this to be actually used anywhere, this was mostly a personal project that helped me understand Scala and have more fun with it.

A headless rules engine for the One Piece Card Game, written in Scala 3. It knows the rules and nothing else: no graphics, no network, no accounts. It's meant to be built on, by GUIs, bots, servers and other tools, in any language.

You start a game from two deck lists and a seed. The engine tells you who must act, what each player can see and which actions are legal. You send one back, and it tells you what happened.

- **Legal moves are listed for you.** Every view has the complete list of legal actions; a client picks one and never needs to know the rules.
- **Hidden information stays hidden.** Each player gets their own view. Opponents' hands, decks and face-down life cards aren't in it.
- **Deterministic.** The same decks, seed and actions always give the same game, so a list of actions is a replay.
- **Pure.** Nothing happens until an action is submitted: no game loop, no clock, no hidden randomness.
- **Follows the rulebook.** It implements the Comprehensive Rules v1.2.1, and the code cites the rule numbers it follows.

**Status:** the rules, the effect system and the API work. The catalog currently holds a small set of original example cards; real sets are next. The API may still change.

## Quick start

You need [scala-cli](https://scala-cli.virtuslab.org/), which fetches the right Scala version and the dependencies itself.

```sh
scala-cli run .                                  # play in the terminal, two players on one screen
scala-cli run . -- 7 decks/a.txt decks/b.txt     # with a seed and your own deck lists
scala-cli test .                                 # run the tests
```

## Using the engine

| You're writing | Use |
|---|---|
| anything outside the JVM (Python, JavaScript, C#, …) | the [JSON protocol](#json-protocol): run the engine as a process and talk to it over stdin and stdout |
| Scala | the [`Game` API](#scala): the same thing as plain function calls |

Both are in the `optcg.api` package and work the same way. To get one file that does both, build a jar (running it needs Java 17 or newer):

```sh
scala-cli --power package . --assembly --main-class optcg.api.stdio -o optcg.jar
java -jar optcg.jar       # speaks the JSON protocol
```

### JSON protocol

Send one JSON object per line; each gets exactly one line back. One connection speaks for both players and receives both views, so **a server between two people must pass each of them only their own view**.

| Request | Reply |
|---|---|
| `{"type":"Start","seed":7,"p1":"…","p2":"…"}` | `Update`, or `Invalid` listing every problem in both deck lists |
| `{"type":"Act","player":"P1","seq":4,"action":{…}}` | `Update`, or `Refused` |
| `{"type":"Show"}` | the current `Update` again, without events |
| `{"type":"Cards"}` | every card the engine knows, in full |

`p1` and `p2` are [deck lists](#decks-and-cards) as text. A new `Start` replaces the current game. When running many games, add `"cacheValues":true` to `Start`: same results, much faster.

A complete bot in Python:

```python
import json, random, subprocess

engine = subprocess.Popen(["java", "-jar", "optcg.jar"],
                          stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)

def send(request):
    engine.stdin.write(json.dumps(request) + "\n")
    engine.stdin.flush()
    return json.loads(engine.stdout.readline())

deck = open("decks/sample-red.txt").read()
update = send({"type": "Start", "seed": 7, "p1": deck, "p2": deck})

while update["views"]["P1"]["result"] is None:
    player = update["views"]["P1"]["acting"]
    moves = [a for a in update["views"][player]["legal"] if a["type"] != "Concede"]
    update = send({"type": "Act", "player": player, "seq": update["seq"],
                   "action": random.choice(moves)})

print(update["views"]["P1"]["result"])     # {'type': 'Winner', 'id': 'P1'}
```

#### Updates

```
{"type":"Update", "seq":5, "events":[…], "views":{"P1":{…}, "P2":{…}}}
```

- **`seq`** counts accepted actions. Send back the one you last saw, so a late or repeated action is refused instead of hitting a newer state.
- **`events`** are what the last action caused, in order (`CharacterPlayed`, `AttackDeclared`, `LeaderDamaged`, …). Both players may see all of them: use them for logs and animations.
- **`views`** are the game as each player sees it.

The parts of a view a client uses most:

| Field | Meaning |
|---|---|
| `acting` | the player who must act now |
| `legal` | this player's legal actions; when it isn't their move, only conceding |
| `players` | both sides: `leader`, `board`, `stage`, `hand`, `deck`, `life`, `trash`, `don`, `activeDon` |
| `players.….power`, `cost`, `keywords` | current values of the cards in play, with every effect applied |
| `turn`, `phase`, `turnCount`, `battle` | where the game is |
| `pending` | the decision being asked for, such as choosing a target or answering "you may" |
| `result` | `null` until the game ends |

A hand or deck is `{"type":"Shown","cards":[…]}` or `{"type":"Hidden","count":6}`. A face-down life card is `null`.

#### Actions

An action is an object with a `"type"`. Take one from `legal` and send it back unchanged:

```json
{"type":"PlayCharacter","cardId":"R-19","replacing":null}
{"type":"Attack","attacker":"char:c0","target":"leader"}
{"type":"Counter","cardId":"R-14","target":"leader"}
{"type":"Select","owner":"P2","ref":"char:c2"}
{"type":"EndTurn"}
```

Effects that need several choices ask one at a time, so every action stays small. All of them, with comments, are in [`Action.scala`](src/main/scala/optcg/engine/Action.scala).

Cards are written as their card number (`"R-19"`), which `Cards` describes in full. A card in play is `"leader"`, `"char:c0"` or `"stage:c7"`: which player's it is comes from where it appears.

#### When something is wrong

| Reply | Meaning |
|---|---|
| `{"type":"Refused","reason":{"type":"Stale","seq":5}}` | your `seq` is out of date; 5 is the current one |
| `{"type":"Refused","reason":{"type":"NotLegal"}}` | not one of that player's legal actions |
| `{"type":"Invalid","problems":[…]}` | not a request, a bad deck list, or no game yet |
| `{"type":"Error","message":"…"}`, or `Refused` with `Broken` | a bug in the engine, please report it |

In every case the game is unchanged and goes on.

### Scala

`Game` is immutable: `submit` returns the next game, and the old one stays valid, which makes it easy to keep history or try out moves.

```scala
//> using scala 3.9.0
//> using jar optcg.jar

import optcg.api.{Accepted, Game}
import optcg.cards.{DeckList, Sets}
import optcg.engine.Action
import scala.io.Source

@main def bot(deckFile: String): Unit =
  val rng     = scala.util.Random(1)
  val catalog = Sets.catalog.fold(e => sys.error(e.toString), identity)
  val text    = Source.fromFile(deckFile).mkString
  val deck    = DeckList.load(text, catalog).fold(e => sys.error(e.toString), identity)

  @annotation.tailrec
  def play(game: Game): Game =
    if game.result.isDefined then game
    else
      val me    = game.acting
      val moves = game.view(me).legal.filter { case Action.Concede(_) => false; case _ => true }
      game.submit(me, moves(rng.nextInt(moves.size)), game.seq) match
        case Right(Accepted(next, events)) => play(next)
        case Left(rejected)                => sys.error(rejected.toString)

  println(play(Game.start(deck, deck, seed = 7)).result)
```

The rest of the engine is private to it: clients only see `optcg.api`, the card catalog, and the types that views, actions and events are made of.

## Decks and cards

A deck list is plain text, one `countxCARDNUMBER` per line, the Leader included, in the format deck builders export for simulators:

```
1xLDR-R
2xR-01
2xE-01
```

Lists are checked against the deck construction rules when a game starts. [`decks/sample-red.txt`](decks/sample-red.txt) is a complete one.

Cards are Scala data, not scripts: abilities are built from the engine's effects, so a card can't do anything the rules code doesn't know. To add a set, write one like [`ExampleSet.scala`](src/main/scala/optcg/cards/ExampleSet.scala) and list it in [`Sets.scala`](src/main/scala/optcg/cards/Sets.scala).

## How it's built

```mermaid
flowchart LR
  clients["GUIs, bots, servers"] -->|"JSON lines or Scala"| api["optcg.api<br/>the way in"]
  terminal["optcg.driver<br/>terminal game"] --> api
  api --> engine["optcg.engine<br/>the rules"]
  cards["optcg.cards<br/>card catalog, deck lists"] --> engine
  engine --> model["optcg.model<br/>game state, cards, effects"]
```

At its core the engine is one function, from a state and an action to a new state or an error. All input and output is in the thin layers around it.

## Disclaimer

An unofficial fan project, not affiliated with or endorsed by Bandai or the owners of One Piece. It contains no card images or card text.

package optcg.api

import optcg.model.*
import optcg.model.PlayerId.{P1, P2}
import optcg.engine.*
import optcg.cards.Sets
import com.github.plokhotnyuk.jsoniter_scala.core.*
import java.nio.file.{Files, Path}
import scala.deriving.Mirror
import scala.compiletime.constValueTuple

// The names of an enum's cases, from the compiler
inline def caseNames[A](using m: Mirror.SumOf[A]): Set[String] =
  constValueTuple[m.MirroredElemLabels].toList.map(_.toString).toSet

// The JSON form of what crosses the API (Phase 7 step 3)
class JsonTest extends EngineSuite:

  // The test cards by number, as a catalog would look them up: the deck's and the fixtures'
  val testCards: List[Card] = (mixedDeck.leader :: mixedDeck.cards ++ List(vanilla, counter1k, counter2k, big)).distinct
  val byNumber: Map[String, Card] = testCards.map(c => c.id -> c).toMap

  test("one definition per test card number"):
    assertEquals(byNumber.size, testCards.size)

  val json = GameJson(byNumber.get)
  import json.given

  def roundTrip[A: JsonValueCodec](a: A): String =
    val text = writeToString(a)
    assertEquals(readFromString[A](text), a, text)
    text

  // An object with only a "type": a case without fields of an enum that also has cases with fields.
  // An enum with only plain cases is a string instead (PlainEnum), so it never shows up here.
  val bareObject = raw"""\{"type":"(\w+)"\}""".r
  // When a new name shows up here: if its enum has only plain cases, give it a PlainEnum (Json.scala);
  // otherwise add the name to this list.
  val bareAllowed = Set(
    "EndTurn", "NoBlock", "NoCounter", "Yes", "No", "DoneSelecting",  // Action
    "GoFirst", "GoSecond", "Mulligan", "KeepHand",
    "CostActive", "CostRested",                                       // DonSource
    "Draw",                                                           // GameResult
    "This", "YourLeader",                                             // Target, PermanentEffect
    "YourTurn", "OpponentsTurn",                                      // Condition
    "Multicolor", "NoBaseEffect",                                     // Predicate
    "Trash", "All", "ShuffleDeck",                                    // Effect, Negation
    "Hand", "DeckBottom",                                             // Destination
    "EndOfBattle",                                                    // Expiry
    "RestThis")                                                       // Cost

  test("every view, action and event of 20 random games reads back equal"):
    var bare = Set.empty[String]
    for seed <- 1L to 20L do
      val rng = scala.util.Random(seed)
      @annotation.tailrec
      def loop(s: GameState, steps: Int): Unit =
        for who <- PlayerId.values do
          bare ++= bareObject.findAllMatchIn(roundTrip(viewFor(s, who))).map(_.group(1))
        val moves = choices(s)
        if moves.nonEmpty && steps < 3000 then
          val a = moves(rng.nextInt(moves.size))
          roundTrip(a)
          val o = stepWithEvents(s, a).fold(e => fail(s"$a refused: $e"), identity)
          o.events.foreach(e => bare ++= bareObject.findAllMatchIn(roundTrip(e)).map(_.group(1)))
          loop(o.state, steps + 1)
      loop(freshGame(seed), 0)
    assert(bare.subsetOf(bareAllowed), s"an enum with only plain cases needs a PlainEnum given: ${bare -- bareAllowed}")

  test("real cards: a game with the sample deck, through the catalog"):
    val catalog = Sets.catalog.fold(e => fail(s"$e"), identity)
    val real = GameJson(catalog.byNumber.get)
    import real.given
    val played = randomPlayout(gameSeed = 5L, agentSeed = 6L, deck = sampleDeck)
    for s <- played.states.take(400); who <- PlayerId.values do
      val v = viewFor(s, who)
      assertEquals(readFromString[PlayerView](writeToString(v)), v)

  test("the shape: plain enums and card references are strings, cards are their numbers, every field is written"):
    assertEquals(writeToString[Action](Action.Attack(CardRef.Leader, CardRef.Char(InstanceId("c3")))),
                 """{"type":"Attack","attacker":"leader","target":"char:c3"}""")
    assertEquals(writeToString[Action](Action.PlayCharacter("VAN")), """{"type":"PlayCharacter","cardId":"VAN","replacing":null}""")
    assertEquals(writeToString[Action](Action.Select(P2, CardRef.Stage(InstanceId("c7")))), """{"type":"Select","owner":"P2","ref":"stage:c7"}""")
    // a missing field with a default is fine when reading
    assertEquals(readFromString[Action]("""{"type":"PlayCharacter","cardId":"VAN"}"""), Action.PlayCharacter("VAN"))
    val v = writeToString(viewFor(midGame(p1 = player(hand = List(vanilla))), P1))
    assert(v.contains(""""hand":{"type":"Shown","cards":["VAN"]}"""), v)
    assert(v.contains(""""power":{"leader":5000}"""), v)
    assert(v.contains(""""players":{"P1":"""), v)

  // Every Action case once: the list is checked against the enum, so a new case fails until added
  val everyAction: List[Action] = List(
    Action.Concede(P1), Action.EndTurn, Action.PlayCharacter("VAN", Some(InstanceId("c2"))), Action.PlayStage("ST1"),
    Action.Attack(CardRef.Leader, CardRef.Char(InstanceId("c3"))), Action.AttachDon(CardRef.Leader),
    Action.Activate(CardRef.Stage(InstanceId("c4")), 1), Action.ActivateEvent("E1"), Action.Counter("K1", CardRef.Leader),
    Action.Block(InstanceId("c5")), Action.NoBlock, Action.NoCounter, Action.Yes, Action.No,
    Action.Select(P2, CardRef.Char(InstanceId("c6"))), Action.DoneSelecting, Action.ResolveFirst(1), Action.Pick(2),
    Action.PlaceNext(0), Action.PlaceLife(1, onTop = true), Action.ChooseOption(0),
    Action.ReturnDon(DonSource.Given(CardRef.Leader)), Action.ReturnDon(DonSource.CostActive),
    Action.GoFirst, Action.GoSecond, Action.Mulligan, Action.KeepHand)

  test("the action list has every Action case"):
    val labels = caseNames[Action]
    assertEquals(everyAction.map(_.productPrefix).toSet, labels)

  // Golden files: the exact JSON clients rely on. A renamed field or case fails here; if the change is
  // meant, rerun with UPDATE_GOLDEN=1 and the files are written again (then check the diff).
  def golden(name: String, lines: List[String]): Unit =
    val path = Path.of(s"src/test/golden/$name")
    val text = lines.mkString("", "\n", "\n")
    if sys.env.contains("UPDATE_GOLDEN") then
      Files.createDirectories(path.getParent)
      Files.writeString(path, text)
    else
      assert(Files.exists(path), s"$path is missing: run the tests with UPDATE_GOLDEN=1")
      assertNoDiff(text, Files.readString(path))

  // A fixed position, built by hand: P1 attacks P2's Leader; P2 holds a counter card
  val counterStep: GameState = run(midGame(p2 = player(hand = List(counter2k), board = List(inPlay("c1")))),
                                   Action.Attack(CardRef.Leader, CardRef.Leader))

  test("golden: actions"):
    golden("actions.json", everyAction.map(writeToString(_)))

  test("golden: views"):
    golden("views.json", PlayerId.values.toList.map(who => writeToString(viewFor(counterStep, who))))

  test("golden: events"):
    // a counter, then the damage taken anyway and the life card added to the hand
    val countered = events(counterStep, Action.Counter("K2", CardRef.Leader), Action.NoCounter)
    val damaged = events(counterStep, Action.NoCounter, TakeLife)
    golden("events.json", (countered ++ damaged).map(writeToString(_)))

  test("bad input is an error, not a crash"):
    def refused(text: String): Unit =
      intercept[JsonReaderException](readFromString[Action](text))
    refused("not json")
    refused("""{"type":"Fly"}""")
    refused("""{"type":"Attack","attacker":"leader","target":"hand:3"}""")
    refused("""{"type":"Select","owner":"P3","ref":"leader"}""")
    refused("""{"type":"PlayCharacter","cardID":"VAN"}""")           // a misspelled field isn't skipped
    refused("""{"type":"PlayCharacter","cardId":"VAN","extra":1}""")
    // a case without fields ignores what follows its "type", however deep, without overflowing the stack
    assertEquals(readFromString[Action]("""{"type":"EndTurn","extra":""" + "[" * 100000 + "]" * 100000 + "}"), Action.EndTurn)
    intercept[JsonReaderException](readFromString[PlayerView](
      writeToString(viewFor(midGame(p1 = player(hand = List(vanilla))), P1)).replace("\"VAN\"", "\"NOPE\"")))

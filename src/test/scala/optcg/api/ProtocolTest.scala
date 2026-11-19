package optcg.api

import optcg.model.*
import optcg.model.PlayerId.{P1, P2}
import optcg.engine.*
import optcg.cards.{Catalog, Sets}
import com.github.plokhotnyuk.jsoniter_scala.core.*
import java.nio.file.{Files, Path}

// The stdio protocol (Phase 7 step 4), driven through Protocol.handle and serve, with no process
class ProtocolTest extends munit.FunSuite:

  val catalog: Catalog = Sets.catalog.fold(e => fail(s"catalog errors: $e"), identity)
  val deck: String = Files.readString(Path.of("decks/sample-red.txt"))
  val fresh: Session = Session(catalog)

  def reply(s: Session, line: String): String = Protocol.handle(s, line)._2

  // A line sent and its reply read back, as a client in Scala would
  def send(s: Session, line: String): (Session, Reply) =
    val (next, text) = Protocol.handle(s, line)
    import s.json.given
    (next, readFromString[Reply](text))

  def request(r: Request): String = writeToString(r)
  def start(seed: Long): String = request(Request.Start(seed, deck, deck))

  def updated(r: Reply): Reply.Update = r match
    case u: Reply.Update => u
    case other           => fail(s"expected an Update, got $other")

  def problems(r: Reply): List[String] = r match
    case Reply.Invalid(ps) => ps
    case other             => fail(s"expected Invalid, got $other")

  test("Cards: every card of the catalog, in full"):
    val (_, r) = send(fresh, """{"type":"Cards"}""")
    assertEquals(r, Reply.Cards(Definitions(catalog.cards)))

  test("Start: a new game at seq 0, with both views"):
    // written by hand, as a client in another language would
    def quoted(text: String) = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"").replace("\r", "\\r").replace("\n", "\\n") + "\""
    val (s, r) = send(fresh, s"""{"type":"Start","seed":7,"p1":${quoted(deck)},"p2":${quoted(deck)}}""")
    val u = updated(r)
    assertEquals((u.seq, u.events), (0, Nil))
    val g = s.game.getOrElse(fail("no game"))
    assertEquals(u.views, Map(P1 -> g.view(P1), P2 -> g.view(P2)))

  test("Start with bad deck lists: every problem, per player, and no game"):
    val (s, r) = send(fresh, request(Request.Start(1, "4xOP99-999\n", "")))
    val ps = problems(r)
    assert(ps.exists(_.startsWith("p1: line 1: OP99-999")), ps)
    assert(ps.contains("p2: no Leader in the list"), ps)
    assertEquals(s.game, None)

  test("Act or Show before any Start: Invalid"):
    assertEquals(problems(send(fresh, request(Request.Act(P1, 0, Action.GoFirst)))._2), List("no game yet: send Start first"))
    assertEquals(problems(send(fresh, """{"type":"Show"}""")._2), List("no game yet: send Start first"))

  test("lines that aren't requests: Invalid, and the session is unchanged"):
    val (s, _) = send(fresh, start(7))
    for line <- List("hello", "", "{}", """{"type":"Fly"}""", """{"type":"Act","player":"P1"}""",
                     """{"type":"Start","seed":7,"p1":"","p2":"","p3":""}""", """{"type":"Start","seed":"x","p1":"","p2":""}""") do
      val (after, r) = send(s, line)
      assert(problems(r).head.startsWith("not a request: "), s"$line: $r")
      assert(!problems(r).head.contains("buf:"), "no hex dump in the message")
      assertEquals(after, s)
    // a request without fields ignores what follows its "type" (jsoniter, see Json.scala)
    assertEquals(send(s, """{"type":"Show","please":true}""")._2, send(s, """{"type":"Show"}""")._2)

  test("a stale or illegal Act is refused, and the next good one works"):
    val (s, r) = send(fresh, start(7))
    val u = updated(r)
    val acting = u.views(P1).acting
    val move = u.views(acting).legal.head
    assertEquals(send(s, request(Request.Act(acting, 5, move)))._2, Reply.Refused(Rejected.Stale(0)))
    assertEquals(send(s, request(Request.Act(opponent(acting), 0, move)))._2, Reply.Refused(Rejected.NotLegal))
    val (s2, r2) = send(s, request(Request.Act(acting, 0, move)))
    assertEquals(updated(r2).seq, 1)
    // Show repeats the current position without events
    assertEquals(send(s2, """{"type":"Show"}""")._2, updated(r2).copy(events = Nil))

  // A random bot that knows only the replies: it picks among the acting player's legal actions,
  // never conceding, and sends its choice back with the seq. Returns the lines it sent.
  def botGame(s0: Session, seed: Long): (Session, List[String], Reply.Update) =
    val rng = scala.util.Random(seed)
    @annotation.tailrec
    def loop(s: Session, u: Reply.Update, sent: List[String]): (Session, List[String], Reply.Update) =
      val who = u.views(P1).acting
      val moves = u.views(who).legal.filterNot(_.isInstanceOf[Action.Concede])
      if u.views(P1).result.isDefined || moves.isEmpty || sent.size > 5000 then (s, sent.reverse, u)
      else
        val line = request(Request.Act(who, u.seq, moves(rng.nextInt(moves.size))))
        val (next, r) = send(s, line)
        loop(next, updated(r), line :: sent)
    val first = start(seed)
    val (s, r) = send(s0, first)
    loop(s, updated(r), List(first))

  test("a random bot plays 20 games to the end in one session, through the protocol only"):
    val ends = (1L to 20L).foldLeft(fresh) { (s, seed) =>
      val (after, sent, last) = botGame(s, seed)
      assert(last.views(P1).result.isDefined, s"seed $seed didn't finish")
      assertEquals(last.seq, sent.size - 1, s"seed $seed") // every Act was accepted
      after
    }
    assert(ends.game.exists(_.result.isDefined))

  test("the input lines are the replay: the same lines give the same replies"):
    val (_, sent, _) = botGame(fresh, 3)
    def replies = sent.foldLeft((fresh, List.empty[String])) { case ((s, out), line) =>
      val (next, text) = Protocol.handle(s, line)
      (next, text :: out)
    }._2
    assertEquals(replies, replies)

  test("serve answers every line; a bug in handle is answered with Error, and the session goes on"):
    val out = List.newBuilder[String]
    val broken: (Session, String) => (Session, String) = (s, line) =>
      if line == "boom" then throw IllegalStateException("bug") else Protocol.handle(s, line)
    val end = serve(fresh, Iterator(start(7), "boom", """{"type":"Show"}"""), out += _, broken)
    val replies = out.result()
    assertEquals(replies.size, 3)
    assertEquals(replies(1), """{"type":"Error","message":"IllegalStateException: bug"}""")
    assertEquals(replies(2), replies(0)) // the game from before the bug, shown again
    assert(end.game.isDefined)

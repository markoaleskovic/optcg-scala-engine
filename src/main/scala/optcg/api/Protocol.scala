package optcg.api

import optcg.model.*
import optcg.engine.*
import optcg.cards.{Catalog, DeckList, describeDeckProblem}
import com.github.plokhotnyuk.jsoniter_scala.core.*

// The stdio protocol (Phase 7): one JSON object per line in, exactly one JSON line out for each.
// One client speaks for both players (self-play, a bot harness), so every Act names its player and
// every Update holds both views. A new Start replaces the game, so one process plays many games.
// The engine is deterministic and Start carries the seed and both deck lists, so a session's input
// lines are its replay (C11).

enum Request:
  case Cards                                   // every card of the catalog, in full
  case Start(seed: Long, p1: String, p2: String, cacheValues: Boolean = false) // deck lists as text ("4xOP12-108" per line)
  case Act(player: PlayerId, seq: Int, action: Action)
  case Show                                    // the current Update again, without events

enum Reply:
  case Cards(cards: Definitions)
  case Update(seq: Int, events: List[GameEvent], views: Map[PlayerId, PlayerView])
  case Refused(reason: Rejected)   // a well-formed Act that the game didn't take
  case Invalid(problems: List[String]) // a line that isn't a request, a bad deck list, or no game yet
  case Error(message: String)      // only from the shell (Stdio), after a bug

// What the protocol keeps between lines: the catalog that deck lists and cards come from, the codecs
// that read cards back through it, and the game
final case class Session private (catalog: Catalog, json: GameJson, game: Option[Game]):
  def withGame(g: Game): Session = copy(game = Some(g))

object Session:
  def apply(catalog: Catalog): Session = Session(catalog, GameJson(catalog.byNumber.get), None)

object Protocol:

  // One line in: the session after it and the reply line. Pure: the same session and line always
  // give the same answer.
  def handle(s: Session, line: String): (Session, String) =
    val (next, reply) = parse(line).fold(problem => (s, Reply.Invalid(List(problem))), answer(s, _))
    (next, write(s, reply))

  def parse(line: String): Either[String, Request] =
    try Right(readFromString[Request](line, quiet))
    catch case e: JsonReaderException => Left(s"not a request: ${e.getMessage}")

  def write(s: Session, reply: Reply): String =
    import s.json.given
    writeToString(reply)

  // jsoniter appends a hex dump of the input to its messages; a client only needs the message
  val quiet: ReaderConfig = ReaderConfig.withAppendHexDumpToParseException(false)

  def answer(s: Session, request: Request): (Session, Reply) = request match
    case Request.Cards => (s, Reply.Cards(Definitions(s.catalog.cards)))

    case Request.Start(seed, p1, p2, cacheValues) =>
      def load(who: String, text: String) = DeckList.load(text, s.catalog).left.map(_.map(e => s"$who: ${describeDeckProblem(e)}"))
      (load("p1", p1), load("p2", p2)) match
        case (Right(d1), Right(d2)) =>
          val g = Game.start(d1, d2, seed, cacheValues)
          (s.withGame(g), update(g, Nil))
        case (r1, r2) => (s, Reply.Invalid(r1.left.getOrElse(Nil) ++ r2.left.getOrElse(Nil)))

    case Request.Act(player, seq, action) => s.game match
      case None    => (s, noGame)
      case Some(g) => g.submit(player, action, seq) match
        case Right(acc)   => (s.withGame(acc.game), update(acc.game, acc.events))
        case Left(reason) => (s, Reply.Refused(reason))

    case Request.Show => (s, s.game.fold(noGame)(update(_, Nil)))

  val noGame: Reply = Reply.Invalid(List("no game yet: send Start first"))

  def update(g: Game, events: List[GameEvent]): Reply =
    Reply.Update(g.seq, events, PlayerId.values.toList.map(p => p -> g.view(p)).toMap)

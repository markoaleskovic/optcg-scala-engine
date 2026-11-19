package optcg.driver

import optcg.model.*
import optcg.engine.*
import optcg.cards.{Sets, describeCatalogProblem}
import optcg.api.Game
import scala.io.StdIn.readLine

// scala-cli run . -- [seed] [deck file] [deck file]   (see DeckFiles.scala)
@main def play(args: String*): Unit =
  val start = for
    a       <- parseArgs(args).left.map(List(_))
    catalog <- Sets.catalog.left.map(_.map(describeCatalogProblem))
    decks   <- readDecks(a, catalog)
  yield (a, decks)
  start match
    case Left(problems) =>
      println("Can't start the game:")
      problems.foreach(p => println(s"  $p"))
    case Right((a, (deck1, deck2))) =>
      val replay = s"seed ${a.seed}, P1 ${a.p1Deck}, P2 ${a.p2Deck}"
      println(s"New game: $replay")
      gameLoop(Game.start(deck1, deck2, a.seed), Vector.empty, replay, shownTo = None, lastEvents = Nil)

// Hot seat: each screen is one player's view (C10), the player who acts now. When that changes, a
// pass screen first scrolls the last player's hand away; the new player then sees the events of the
// last step again (events hold nothing secret). A real front end decides itself who gets which view.
// The driver is a client like any other: it plays through Game (optcg.api) and only sees views.
@annotation.tailrec
def gameLoop(game: Game, history: Vector[Action], replay: String, shownTo: Option[PlayerId], lastEvents: List[String]): Unit =
  val v = screenFor(game)
  val viewer = v.viewer
  val changed = shownTo.exists(_ != viewer)
  if changed && !passTo(viewer) then println("Quit.")
  else
    if changed then lastEvents.foreach(println)
    println(render(v))
    game.result match
      case Some(GameResult.Winner(id)) =>
        println(s"\n$id wins on turn ${v.turnCount}!")
        println(s"Replay: $replay, actions $history")
      case Some(GameResult.Draw) =>
        println(s"\nDraw on turn ${v.turnCount}!")
        println(s"Replay: $replay, actions $history")
      case None =>
        v.legal.zipWithIndex.foreach((a, i) => println(s"  ${i+1}) ${describe(v, a)}"))
        readChoice(v.legal.size, s"$viewer> ") match
          case None => println("Quit.")
          case Some(i) =>
            game.submit(viewer, v.legal(i), game.seq) match
              case Right(next) =>
                val after = next.game.view(viewer)
                val lines = next.events.map(e => s"  · ${describeEvent(after, e)}")
                lines.foreach(println)
                gameLoop(next.game, history :+ v.legal(i), replay, Some(viewer), lines)
              case Left(err) =>
                println(s"BUG: legal action rejected: $err") // legalActions and step disagree
                gameLoop(game, history, replay, Some(viewer), Nil)

// The view on screen: the player who acts now, who is the one answering any question
def screenFor(game: Game): PlayerView = game.view(game.acting)

// Scroll the screen clear and wait for the next player; false if the input ended or they quit
def passTo(player: PlayerId): Boolean =
  println(passScreen(player))
  Option(readLine()).exists(_.trim != "q")

def passScreen(player: PlayerId): String =
  "\n" * 60 + s"--- Pass to $player, then press Enter (q to quit) ---"


@annotation.tailrec
def readChoice(n: Int, prompt: String): Option[Int] =
  Option(readLine(prompt)).map(_.trim) match
    case None | Some("q") => None
    case Some(s) =>
      s.toIntOption.filter(i => i >= 1 && i <= n) match
        case Some(i) => Some(i - 1)
        case None => println(s"Enter 1-$n, or q to quit"); readChoice(n, prompt)

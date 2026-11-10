package optcg.driver

import optcg.model.*
import optcg.engine.*
import optcg.cards.Sets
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
      gameLoop(Setup.newGame(deck1, deck2, a.seed), Vector.empty, replay)

@annotation.tailrec
def gameLoop(state: GameState, history: Vector[Action], replay: String): Unit =
  println(render(state))
  state.result match
    case Some(GameResult.Winner(id)) =>
      println(s"\n$id wins on turn ${state.turnCount}!")
      println(s"Replay: $replay, actions $history")
    case Some(GameResult.Draw) =>
      println(s"\nDraw on turn ${state.turnCount}!")
      println(s"Replay: $replay, actions $history")
    case None =>
      val legal = legalActions(state)
      legal.zipWithIndex.foreach((a, i) => println(s"  ${i+1}) ${describe(state, a)}"))
      readChoice(legal.size, s"${actingPlayer(state)}> ") match
        case None => println("Quit.")
        case Some(i) =>
          stepWithEvents(state, legal(i)) match
            case Right(next) =>
              next.events.foreach(e => println(s"  · ${describeEvent(next.state, e)}"))
              gameLoop(next.state, history :+ legal(i), replay)
            case Left(err) =>
              println(s"BUG: legal action rejected: $err") //legalaction and step disagree
              gameLoop(state, history, replay)


@annotation.tailrec
def readChoice(n: Int, prompt: String): Option[Int] =
  Option(readLine(prompt)).map(_.trim) match
    case None | Some("q") => None
    case Some(s) =>
      s.toIntOption.filter(i => i >= 1 && i <= n) match
        case Some(i) => Some(i - 1)
        case None => println(s"Enter 1-$n, or q to quit"); readChoice(n, prompt)

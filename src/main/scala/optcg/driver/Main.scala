package optcg.driver

import optcg.model.*
import optcg.engine.*
import scala.io.StdIn.readLine

@main def play(args: String*): Unit =
  val seed = args.headOption.flatMap(_.toLongOption).getOrElse(11L)
  ValidDeck.from(SampleDecks.red) match
    case Left(errors) => println(s"Illegal deck: ${errors.mkString(", ")}")
    case Right(deck) =>
      println(s"New game, seed $seed")
      gameLoop(Setup.newGame(deck, deck, seed), Vector.empty, seed)

@annotation.tailrec
def gameLoop(state: GameState, history: Vector[Action], seed: Long): Unit =
  println(render(state))
  state.result match
    case Some(GameResult.Winner(id)) =>
      println(s"\n$id wins on turn ${state.turnCount}!")
      println(s"Replay: seed $seed, actions $history")
    case Some(GameResult.Draw) =>
      println(s"\nDraw on turn ${state.turnCount}!")
      println(s"Replay: seed $seed, actions $history")
    case None => 
      val legal = legalActions(state)
      legal.zipWithIndex.foreach((a, i) => println(s"  ${i+1}) ${describe(state, a)}"))
      readChoice(legal.size, s"${actingPlayer(state)}> ") match
        case None => println("Quit.")
        case Some(i) =>
          stepWithEvents(state, legal(i)) match
            case Right(next) =>
              next.events.foreach(e => println(s"  · ${describeEvent(next.state, e)}"))
              gameLoop(next.state, history :+ legal(i), seed)
            case Left(err) =>
              println(s"BUG: legal action rejected: $err") //legalaction and step disagree
              gameLoop(state, history, seed)


@annotation.tailrec
def readChoice(n: Int, prompt: String): Option[Int] =
  Option(readLine(prompt)).map(_.trim) match
    case None | Some("q") => None
    case Some(s) =>
      s.toIntOption.filter(i => i >= 1 && i <= n) match
        case Some(i) => Some(i - 1)
        case None => println(s"Enter 1-$n, or q to quit"); readChoice(n, prompt)

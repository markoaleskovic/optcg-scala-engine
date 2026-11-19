package optcg.driver

import optcg.model.*
import optcg.engine.ValidDeck
import optcg.cards.{Catalog, DeckList, describeDeckProblem}
import java.nio.file.{Files, Path}
import scala.util.Try

// Starting a game from deck files. Reading files is the driver's job: the engine only ever gets
// ValidDecks, and the deck lists only ever name cards from the catalog.

val DefaultDeck = "decks/sample-red.txt"

// The command line: an optional seed (a number) and up to two deck files. One file: both players
// use it; two: P1's, then P2's; none: the sample deck.
case class GameArgs(seed: Long, deckFiles: List[String]):
  def p1Deck: String = deckFiles.headOption.getOrElse(DefaultDeck)
  def p2Deck: String = deckFiles.lift(1).getOrElse(p1Deck)

val Usage = "usage: scala-cli run . -- [seed] [deck file] [deck file]"

def parseArgs(args: Seq[String]): Either[String, GameArgs] =
  val (numbers, files) = args.partition(_.toLongOption.isDefined)
  if numbers.size > 1 || files.size > 2 then Left(Usage)
  else Right(GameArgs(numbers.headOption.flatMap(_.toLongOption).getOrElse(11L), files.toList))

// A deck file through the catalog and the deck checks, or every problem, readably
def readDeck(path: String, catalog: Catalog): Either[List[String], ValidDeck] =
  Try(Files.readString(Path.of(path))).toEither.left.map(_ => List(s"can't read the file $path"))
    .flatMap(text => DeckList.load(text, catalog).left.map(_.map(describeDeckProblem)))

// Both players' decks, or every problem with each file, each line prefixed with its file
def readDecks(args: GameArgs, catalog: Catalog): Either[List[String], (ValidDeck, ValidDeck)] =
  val files = List(args.p1Deck, args.p2Deck).distinct // the same file is read once
  val read = files.map(f => readDeck(f, catalog).left.map(_.map(e => s"$f: $e")))
  read match
    case List(Right(both))          => Right((both, both))
    case List(Right(p1), Right(p2)) => Right((p1, p2))
    case _                          => Left(read.collect { case Left(problems) => problems }.flatten)

package optcg.driver

import optcg.model.*
import optcg.engine.{DeckError, MaxCopies, ValidDeck}
import optcg.cards.{Catalog, CatalogError, DeckList, DeckListError}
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

def describeDeckProblem(e: DeckListError | DeckError): String = e match
  case DeckListError.BadLine(n, text)         => s"line $n: \"$text\" isn't countxCARDNUMBER (like 4xOP12-108)"
  case DeckListError.UnknownCard(n, number)   => s"line $n: $number isn't in the card catalog"
  case DeckListError.NoLeader                 => "no Leader in the list"
  case DeckListError.SeveralLeaders(numbers)  => s"more than one Leader: ${numbers.mkString(", ")}"
  case DeckListError.LeaderCount(n, count)    => s"line $n: the Leader is listed $count times; it must be 1"
  case DeckError.WrongSize(n)                 => s"the deck has $n cards; it must have 50 (5-1-2)"
  case DeckError.WrongColor(id, colors)       =>
    s"$id is ${colors.toList.sortBy(_.ordinal).map(_.toString.toLowerCase).mkString("/")}, not the Leader's color (5-1-2-2)"
  case DeckError.TooManyCopies(id, n, max)    =>
    if max == MaxCopies then s"$n copies of $id; at most $max (5-1-2-3)"
    else s"$n copies of $id; its text allows at most $max (5-1-2-4)"
  case DeckError.NotAllowed(id, leader)       => s"$id can't be in a deck with the Leader $leader (its text, 5-1-2-4)"

def describeCatalogProblem(e: CatalogError): String = e match
  case CatalogError.DuplicateCardNumber(number, sets) => s"$number is in the catalog twice (sets ${sets.mkString(", ")})"
  case CatalogError.BadCardNumber(number, set)        => s"$number (set $set) doesn't look like a card number"

// Both players' decks, or every problem with each file, each line prefixed with its file
def readDecks(args: GameArgs, catalog: Catalog): Either[List[String], (ValidDeck, ValidDeck)] =
  val files = List(args.p1Deck, args.p2Deck).distinct // the same file is read once
  val read = files.map(f => readDeck(f, catalog).left.map(_.map(e => s"$f: $e")))
  read match
    case List(Right(both))          => Right((both, both))
    case List(Right(p1), Right(p2)) => Right((p1, p2))
    case _                          => Left(read.collect { case Left(problems) => problems }.flatten)

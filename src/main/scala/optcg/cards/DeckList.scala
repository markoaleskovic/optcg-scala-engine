package optcg.cards

import optcg.model.*
import optcg.engine.{DeckError, ValidDeck}

// Deck lists as text, in the format of the first simulator and the deck builders that export to it:
// one "countxCARDNUMBER" per line, e.g.
//   1xOP12-061
//   4xOP16-064
// Only card numbers are read; every card comes from the catalog, so an unknown number is an error,
// never a made-up card. The Leader is the line whose card is a Leader, wherever it is.

enum DeckListError:
  case BadLine(line: Int, text: String)            // not "countxCARDNUMBER" with a count of 1 or more
  case UnknownCard(line: Int, cardNumber: String)  // not in the catalog
  case NoLeader                                    // no line is a Leader
  case SeveralLeaders(cardNumbers: List[String])   // more than one Leader
  case LeaderCount(line: Int, count: Int)          // a Leader listed more (or less) than once

object DeckList:
  private val Line = """(\d+)\s*[xX]\s*(\S+)""".r

  // A card number without its art variant: "OP01-016_p1" is OP01-016 with another art. The engine
  // doesn't care about art, and copies count by card number (2-14-2).
  def baseNumber(written: String): String = written.takeWhile(_ != '_').toUpperCase

  // The deck a list describes, or every problem with it, in line order
  def parse(text: String, catalog: Catalog): Either[List[DeckListError], Deck] =
    val lines = text.split("\r?\n").toList.zipWithIndex.map((l, i) => (i + 1, l.trim)).filter(_._2.nonEmpty)
    val read: List[Either[DeckListError, (Int, Int, Card)]] = lines.map { (n, l) =>
      l match
        case Line(count, written) if count.toInt > 0 =>
          val number = baseNumber(written)
          catalog.find(number).map(card => (n, count.toInt, card)).toRight(DeckListError.UnknownCard(n, number))
        case _ => Left(DeckListError.BadLine(n, l))
    }
    val lineErrors = read.collect { case Left(e) => e }
    val entries    = read.collect { case Right(e) => e }
    val leaders    = entries.collect { case (n, count, l: Leader) => (n, count, l) }
    val leaderErrors = leaders match
      case Nil if lineErrors.isEmpty => List(DeckListError.NoLeader) // an unknown line might be the Leader
      case Nil                       => Nil
      case List((n, count, _))       => Option.when(count != 1)(DeckListError.LeaderCount(n, count)).toList
      case several                   => List(DeckListError.SeveralLeaders(several.map(_._3.id).distinct))
    (lineErrors ++ leaderErrors, leaders) match
      case (Nil, List((_, _, leader))) =>
        Right(Deck(leader, entries.flatMap {
          case (_, count, card: (Character | Event | Stage)) => List.fill(count)(card)
          case _                                             => Nil // the Leader
        }))
      case (errors, _) => Left(errors)

  // Parse, then check deck construction (5-1-2): every problem of either kind
  def load(text: String, catalog: Catalog): Either[List[DeckListError | DeckError], ValidDeck] =
    parse(text, catalog).flatMap(ValidDeck.from)

  // The same format back: the Leader, then each card number once, in the order it first appears
  def write(deck: Deck): String =
    val counts = deck.cards.map(_.id).distinct.map(id => s"${deck.cards.count(_.id == id)}x$id")
    (s"1x${deck.leader.id}" :: counts).mkString("", "\n", "\n")

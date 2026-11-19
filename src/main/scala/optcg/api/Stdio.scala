package optcg.api

import optcg.cards.{Sets, describeCatalogProblem}
import scala.util.control.NonFatal

// The stdio shell (Phase 7): read a line, Protocol.handle it, print the reply, flush. Everything else
// is in the pure Protocol; stdout carries only replies (problems starting up go to stderr).
//   scala-cli run . --main-class optcg.api.stdio
@main def stdio(): Unit =
  Sets.catalog match
    case Left(problems) =>
      problems.foreach(p => System.err.println(s"catalog: ${describeCatalogProblem(p)}"))
      sys.exit(1)
    case Right(catalog) =>
      serve(Session(catalog), Iterator.continually(scala.io.StdIn.readLine()).takeWhile(_ != null), reply =>
        Console.out.println(reply)
        Console.out.flush())

// Answers each line in turn. An exception from `handle` is a bug: it's answered with Error and the
// session stays as it was before that line, so one bad step doesn't end a long run.
def serve(start: Session, lines: Iterator[String], write: String => Unit,
          handle: (Session, String) => (Session, String) = Protocol.handle): Session =
  lines.foldLeft(start) { (s, line) =>
    val (next, reply) =
      try handle(s, line)
      catch case NonFatal(e) => (s, Protocol.write(s, Reply.Error(s"${e.getClass.getSimpleName}: ${e.getMessage}")))
    write(reply)
    next
  }

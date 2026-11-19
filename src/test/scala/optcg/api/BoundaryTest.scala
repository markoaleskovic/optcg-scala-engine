package optcg.api

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*

// C9: outside optcg, a client reaches the engine only through optcg.api. In optcg.engine only the
// types that views, actions and events are made of are public; every function and every internal
// type is private[optcg]. A new top-level definition fails here until it's made private or listed.
class BoundaryTest extends munit.FunSuite:

  val publicInEngine = Set(
    "enum Action", "enum GameError", "enum DeckError", "final case class ValidDeck", "object ValidDeck",
    "val DeckSize", "val MaxCopies",
    "enum Cards", "case class SideView", "case class PlayerView", "enum PendingView", "enum SecretQuestion")

  val definition = raw"^(inline def|def|extension|val|var|object|enum|case class|final case class|class|trait|sealed trait|type|opaque type|given)\s+(\w+)".r

  test("optcg.engine's public top-level definitions are only the client-facing types"):
    val files = Files.list(Path.of("src/main/scala/optcg/engine")).iterator.asScala.filter(_.toString.endsWith(".scala")).toList
    assert(files.nonEmpty)
    val public = for
      f    <- files
      line <- Files.readAllLines(f).asScala
      m    <- definition.findPrefixMatchOf(line)
    yield s"${m.group(1)} ${m.group(2)}"
    assertEquals(public.toSet, publicInEngine)

package optcg.driver

import optcg.model.*
import optcg.engine.*

// The deck the text driver plays: legal, and random games with it run cleanly to the end
class SampleDeckTest extends EngineSuite:

  // The sample deck file, through the catalog and the deck checks, as the driver reads it
  val sample: Deck = optcg.cards.Sets.catalog.flatMap(c => readDeck(DefaultDeck, c).left.map(_.mkString("; ")))
    .fold(e => fail(s"sample deck: $e"), _.deck)

  test("the sample deck is a legal deck"):
    assert(sample.cards.size == 50)

  test("random games with the sample deck finish, accept every listed action and keep all 50 cards"):
    val decisions = scala.collection.mutable.Set[String]()
    // 30 games: the rarest decision (a full board while playing by effect) needs that many with this deck
    // (seed 29 is the first to reach it)
    for seed <- 1L to 30L do
      val rng = scala.util.Random(seed * 13)
      @annotation.tailrec
      def loop(s: GameState, steps: Int): GameState =
        val legal = legalActions(s)
        if legal.isEmpty || steps >= 5000 then s
        else
          s.pending.foreach(p => decisions += p.question.getClass.getSimpleName)
          val a = legal(rng.nextInt(legal.size))
          step(s, a) match
            case Right(next) =>
              for id <- PlayerId.values do
                val p = next.players(id)
                assertEquals(p.hand.size + p.deck.size + p.life.size + p.board.size + p.trash.size + p.stage.size + p.resolving.size, 50, s"seed $seed")
              loop(next, steps + 1)
            case Left(err) => fail(s"seed $seed: legal action $a was rejected with $err")
      val end = loop(freshGame(seed, sample), 0)
      assert(isOver(end), s"seed $seed did not finish")
    // the deck exercises every kind of decision
    assertEquals(decisions.toSet, Set("YesNo", "ChooseTargets", "OrderTriggers", "Search", "PlaceCards",
                                      "ChooseCards", "ChooseTrashToPlay", "ReturnDon", "LifeCard"))

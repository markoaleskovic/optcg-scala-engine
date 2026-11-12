package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}

// The main guard for per-player views (C10): a view must not depend on anything its viewer can't
// see. For every state of many random games and both players, everything the viewer can't see is
// scrambled, and their view must stay exactly the same, `legal` included. What the viewer can't see
// is written down here on its own, from the rules, not taken from viewFor or secretPart:
// - the opponent's hand, deck and life: mixed together, each keeping its size (3-4-3, 3-2-2, 3-10-2)
// - the viewer's own deck and life: mixed together (3-2-2, 3-10-2)
// - the seed
// - the secret cards inside a question the opponent answers: the cards looked at (11-3-1), the
//   cards being placed and their order (3-1-8), the hand they choose from and the choice so far,
//   their life card (C10), the cards still to play from their hand
class ViewScrambleTest extends EngineSuite:

  // Split `cards` into lists of the given sizes
  def splitInto(cards: List[Card], sizes: List[Int]): List[List[Card]] =
    sizes.foldLeft((cards, List.empty[List[Card]])) { case ((left, acc), n) => (left.drop(n), acc :+ left.take(n)) }._2

  // Some selection over `n` items, unrelated to the real one: which cards match is secret too
  def someSelection(n: Int, rng: scala.util.Random): Selection[Int] =
    val candidates = (0 until n).filter(_ => rng.nextBoolean()).toList
    Selection(candidates, 0, rng.nextInt(n + 1))

  def scramble(state: GameState, viewer: PlayerId, rng: scala.util.Random): GameState =
    val foe = opponent(viewer)
    val (f, m) = (state.players(foe), state.players(viewer))
    // face-down Life cards are hidden (3-10-2); face-up ones are open (3-10-2-1) and stay where they are
    def faceDown(p: Player) = p.life.filterNot(_.faceUp).map(_.card)
    def withFaceDown(p: Player, cards: List[Card]): List[InLife] =
      p.life.foldLeft((cards, List.empty[InLife])) { case ((left, acc), l) =>
        if l.faceUp then (left, acc :+ l) else (left.drop(1), acc :+ l.copy(card = left.head)) }._2
    val foeZones = splitInto(rng.shuffle(f.hand ++ f.deck ++ faceDown(f)), List(f.hand.size, f.deck.size, faceDown(f).size))
    val myZones  = splitInto(rng.shuffle(m.deck ++ faceDown(m)), List(m.deck.size, faceDown(m).size))
    val foeNow = f.copy(hand = foeZones(0), deck = foeZones(1), life = withFaceDown(f, foeZones(2)))
    val pool = rng.shuffle(foeNow.hand ++ foeNow.deck ++ faceDown(foeNow))
    def others(n: Int): List[Card] = rng.shuffle(pool).take(n)
    // the opponent's question, with its secret cards swapped for others
    val pending = state.pending.map {
      case p if p.decider == viewer => p
      case p => p.copy(question = p.question match
        case q: Question.Search      => q.copy(looked = others(q.looked.size), sel = someSelection(q.looked.size, rng))
        case q: Question.PlaceCards  => q.copy(remaining = others(q.remaining.size), placed = others(q.placed.size))
        case q: Question.ChooseCards if q.from == Zone.Hand =>
          q.copy(cards = foeNow.hand, sel = someSelection(foeNow.hand.size, rng))
        case q: Question.ChooseTrashToPlay if q.from == Zone.Hand =>
          q.copy(toPlay = rng.shuffle(pool.collect { case c: Character => c }).take(q.toPlay.size))
        case q: Question.LifeCard    => q.copy(card = others(1).headOption.getOrElse(q.card))
        case q: Question.ArrangeLife => // the face-down cards looked at are secret; face-up ones are open
          def swap(cs: List[InLife]) = cs.map(l => if l.faceUp then l else l.copy(card = others(1).headOption.getOrElse(l.card)))
          q.copy(remaining = swap(q.remaining), top = swap(q.top), bottom = swap(q.bottom))
        case open                    => open)
    }
    state.copy(seed = rng.nextLong(), pending = pending, players = state.players
      .updated(foe, foeNow)
      .updated(viewer, m.copy(deck = myZones(0), life = withFaceDown(m, myZones(1)))))

  // Every state of random games with the test deck and with the sample deck (which reaches every kind
  // of question), each paired with a seeded scrambler
  lazy val states: Vector[GameState] =
    ((1L to 20L).map(g => randomPlayout(g, g * 17)) ++ (1L to 30L).map(g => randomPlayout(g, g * 13, deck = sampleDeck)))
      .flatMap(_.states).toVector

  test("no view depends on anything its player can't see: scrambling it changes nothing"):
    val rng = scala.util.Random(2026L)
    var changed = 0
    for (s, i) <- states.zipWithIndex; viewer <- PlayerId.values do
      val other = scramble(s, viewer, rng)
      if other != s then changed += 1
      assertEquals(viewFor(other, viewer), viewFor(s, viewer), s"state $i, viewer $viewer")
    // the scramble really changes something almost every time, or the test proves nothing
    assert(changed > states.size * 2 * 9 / 10, s"only $changed of ${states.size * 2} scrambles changed the state")

  test("the random games reach the secret questions, seen from the other side"):
    val reached = states.flatMap(s => s.pending.flatMap(p => viewFor(s, opponent(p.decider)).pending)).collect {
      case PendingView.Secret(_, what) => what.getClass.getSimpleName
    }.toSet
    // a full-board play from the hand is rare (the test deck's T10 plays from the hand) and comes and
    // goes as the test deck changes; the next test builds one, so it's covered whatever the games do
    assert(Set("Search", "PlaceCards", "ChooseCards", "LifeCard").subsetOf(reached), reached.toString)

  test("a full-board play from the hand: scrambling it changes nothing either"):
    val cheap = Character("CH", "Cheap", Set(Color.Red), cost = 2, power = 3000)
    val playTwo = Character("EFF", "Effect", Set(Color.Red), cost = 1, power = 2000, abilities = List(
      Ability(Timing.OnPlay, Effect.Move(Zone.Hand, Destination.Field(rested = false), 2, upTo = true))))
    val start = midGame(p1 = player(hand = List(playTwo, cheap, cheap, big), board = List.tabulate(4)(i => inPlay(s"p1$i"))))
    val s = run(start, Action.PlayCharacter("EFF"), Action.Pick(0), Action.Pick(1))
    assert(s.pending.exists(_.question.isInstanceOf[Question.ChooseTrashToPlay]))
    val rng = scala.util.Random(7L)
    for _ <- 1 to 50; viewer <- PlayerId.values do
      assertEquals(viewFor(scramble(s, viewer, rng), viewer), viewFor(s, viewer))

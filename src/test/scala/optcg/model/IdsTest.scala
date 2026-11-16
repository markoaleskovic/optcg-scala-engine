package optcg.model

import optcg.engine.*
import PlayerId.{P1, P2}

// Instance ids in a state (model/Ids.scala): found in order, renamed everywhere, and nowhere but in an
// InstanceId. The loop rule compares states through this (11-1-1-2).
class IdsTest extends EngineSuite:

  def upper(id: InstanceId) = InstanceId("ID-" + id.text.toUpperCase)
  def texts(ids: List[InstanceId]) = ids.map(_.text)

  test("an InstanceId is the id; a CardRef and a card in play hold one, a Leader ref none"):
    assertEquals(texts(Ids.of[InstanceId].ids(InstanceId("a"))), List("a"))
    assertEquals(texts(Ids.of[CardRef].ids(CardRef.Char("a"))), List("a"))
    assertEquals(Ids.of[CardRef].ids(CardRef.Leader), Nil)
    assertEquals(Ids.of[CardRef].rename(CardRef.Stage("s"), upper), CardRef.Stage("ID-S"))
    assertEquals(Ids.of[CardInPlay].rename(inPlay("a", card = big, rested = true, don = 2), upper),
                 inPlay("ID-A", card = big, rested = true, don = 2))

  test("card numbers and names are never renamed, even when they look like an id"):
    val odd = Character("c7", "c7", Set(Color.Red), cost = 1, power = 1000)
    val s = midGame(p1 = player(hand = List(odd), board = List(inPlay("c7", card = odd))))
    val renamed = Ids.of[GameState].rename(s, upper)
    assertEquals((p1(renamed).hand, p1(renamed).board), (List(odd), List(inPlay("ID-C7", card = odd))))

  test("derived for case classes and enums: every field and case, in order, nested too"):
    val m = Modifier(P1, CardRef.Char("a"), Change.Power(1000), Expiry.EndOfTurn(3))
    assertEquals(texts(Ids.of[Modifier].ids(m)), List("a"))
    val nested: Effect = Effect.All(List(
      Effect.Happen(Happening.KO(Chosen(P2, CardRef.Char("x")), inBattle = false, Some(P1)), Nil),
      Effect.Resume(Continuation(P1, CardRef.Char("y"), List(Effect.GiveDonTo(Chosen(P1, CardRef.Char("z")), 1, upTo = false)))),
      Effect.Draw(1)))
    assertEquals(texts(Ids.of[Effect].ids(nested)), List("x", "y", "z"))
    assertEquals(texts(Ids.of[Effect].ids(Ids.of[Effect].rename(nested, upper))), List("ID-X", "ID-Y", "ID-Z"))
    assertEquals(Ids.of[Effect].rename(Effect.Draw(2), upper), Effect.Draw(2)) // nothing to rename: equal

  test("the players are read in a fixed order, and a Set's ids don't decide the names"):
    val a = midGame(p1 = player(board = List(inPlay("a"))), p2 = player(board = List(inPlay("b"))))
    assertEquals(texts(Ids.of[GameState].ids(a).distinct), List(LeaderId, "a", "b"))
    assertEquals(Ids.of[GameState].ids(a.copy(players = Map(P2 -> p2(a), P1 -> p1(a)))).distinct, List(LeaderId, "a", "b"))
    val used = a.copy(usedOnce = Set(OnceKey(P1, CardRef.Char("gone1"), 0), OnceKey(P1, CardRef.Char("a"), 0)))
    assertEquals(texts(Ids.of[GameState].ids(used).distinct), List(LeaderId, "a", "b"))
    assertEquals(Ids.of[GameState].rename(used, upper).usedOnce,
                 Set(OnceKey(P1, CardRef.Char("ID-GONE1"), 0), OnceKey(P1, CardRef.Char("ID-A"), 0)))

  // The claim the loop rule rests on: every id is an InstanceId. If a new field ever held one as a plain
  // String, renaming would leave it behind, and this finds it.
  test("in random games, renaming reaches every instance id in the state"):
    var withIds = 0
    for seed <- 1L to 6L do
      val played = randomPlayout(gameSeed = seed, agentSeed = seed * 5)
      for s <- played.states do
        if Ids.of[GameState].ids(s).exists(_.text.matches("c\\d+")) then withIds += 1
        val renamed = Ids.of[GameState].rename(s.copy(loops = Nil), upper)
        val left = """\bc\d+\b""".r.findAllIn(renamed.toString).toList.distinct
        assertEquals(left, Nil, s"seed $seed, turn ${s.turnCount}, pending ${s.pending.map(_.question)}")
    assert(withIds > 500, s"only $withIds states had minted ids")

  test("positions: the same game with other ids is the same position, and a position is its own position"):
    for seed <- 1L to 3L do
      val played = randomPlayout(gameSeed = seed, agentSeed = seed * 5)
      for s <- played.states.grouped(7).map(_.head) do
        val other = Ids.of[GameState].rename(s, upper).copy(nextInstanceId = s.nextInstanceId + 50)
        assertEquals(positionOf(other), positionOf(s))
        assertEquals(positionOf(positionOf(s)), positionOf(s))

package optcg.engine

import optcg.model.*

class RngTest extends EngineSuite:

  // Golden values: if any of these change, every recorded replay breaks.
  // Only update them on purpose, together with a note that old replays are invalid.

  test("SplitMix64 matches the reference output for seed 0"):
    val (a, s1) = Rng.nextLong(0L)
    val (b, s2) = Rng.nextLong(s1)
    val (c, _)  = Rng.nextLong(s2)
    assertEquals(List(a, b, c), List(0xE220A8397B1DCDAFL, 0x6E789E6AA1B965F4L, 0x06C45D188009454FL))

  test("shuffle output is pinned"):
    assertEquals(Rng.shuffle((1 to 10).toList, 42L)._1, List(7, 10, 1, 5, 3, 8, 6, 4, 9, 2))

  // Properties

  test("shuffle is a permutation and advances the seed"):
    val xs = (1 to 50).toList
    val (shuffled, next) = Rng.shuffle(xs, 7L)
    assertEquals(shuffled.sorted, xs)
    assertNotEquals(shuffled, xs)
    assertNotEquals(next, 7L)

  test("shuffling 0 or 1 cards is safe"):
    assertEquals(Rng.shuffle(Nil, 1L)._1, Nil)
    assertEquals(Rng.shuffle(List("a"), 1L)._1, List("a"))

  test("nextInt stays in range and hits every value"):
    val draws = Iterator.iterate((0, 123L)) { case (_, s) => Rng.nextInt(6, s) }.drop(1).take(600).map(_._1).toList
    assert(draws.forall(d => d >= 0 && d < 6))
    assertEquals(draws.toSet, (0 until 6).toSet)

  test("withRng hands out a value and stores the advanced seed in the state"):
    val s = midGame()
    val (coin, after) = withRng(s)(Rng.nextBoolean)
    assertEquals((coin, after.seed), Rng.nextBoolean(s.seed))
    assertEquals(after.copy(seed = s.seed), s)

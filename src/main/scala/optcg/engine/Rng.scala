package optcg.engine

import optcg.model.*

// The engine's own PRNG: SplitMix64 (Steele, Lea & Flood, 2014).
// scala.util.Random doesn't promise a stable algorithm across Scala/JDK versions;
// this one is fixed forever, so a seed + action log replays identically on any version.
// Every function is pure: it takes a seed and returns (value, nextSeed).
private[optcg] object Rng:
  private val Gamma = 0x9E3779B97F4A7C15L

  private def mix(z0: Long): Long =
    val z1 = (z0 ^ (z0 >>> 30)) * 0xBF58476D1CE4E5B9L
    val z2 = (z1 ^ (z1 >>> 27)) * 0x94D049BB133111EBL
    z2 ^ (z2 >>> 31)

  def nextLong(seed: Long): (Long, Long) =
    val next = seed + Gamma
    (mix(next), next)

  def nextBoolean(seed: Long): (Boolean, Long) =
    val (r, next) = nextLong(seed)
    (r < 0, next) // top bit

  // Uniform in [0, bound). Rejects the few values that would make `%` biased.
  @annotation.tailrec
  def nextInt(bound: Int, seed: Long): (Int, Long) =
    require(bound > 0, s"bound must be positive, was $bound")
    val (r, next) = nextLong(seed)
    val bits = (r >>> 33).toInt // 31 random bits, 0 until 2^31
    val value = bits % bound
    if bits - value + (bound - 1) < 0 then nextInt(bound, next) // overflow = biased tail, draw again
    else (value, next)

  // Fisher–Yates: walk from the end, swapping each slot with a random earlier (or same) slot
  def shuffle[A](xs: List[A], seed: Long): (List[A], Long) =
    val (shuffled, next) = (xs.length - 1 to 1 by -1).foldLeft((xs.toVector, seed)) {
      case ((v, s), i) =>
        val (j, s2) = nextInt(i + 1, s)
        (v.updated(i, v(j)).updated(j, v(i)), s2)
    }
    (shuffled.toList, next)

// The one door for randomness during a game: reads state.seed and writes the advanced
// seed back, so no caller can forget to (that would silently break determinism).
//   val (deck, s2) = withRng(state)(Rng.shuffle(cards, _))
private[optcg] def withRng[A](state: GameState)(draw: Long => (A, Long)): (A, GameState) =
  val (a, next) = draw(state.seed)
  (a, state.copy(seed = next))

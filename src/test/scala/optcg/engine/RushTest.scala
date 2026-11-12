package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}

// [Rush] 10-1-1-1: can attack during the turn it's played
class RushTest extends EngineSuite:

  val rusher = Character("RUSH", "Rusher", Set(Color.Red), cost = 2, power = 6000, keywords = Set(Keyword.Rush))

  def playedRusher(turnCount: Int = 3, turn: PlayerId = P1): (GameState, CardRef) =
    val hand = player(hand = List(rusher))
    val s = run(midGame(p1 = hand, p2 = hand, turn = turn, turnCount = turnCount), Action.PlayCharacter("RUSH"))
    (s, CardRef.Char(s.players(turn).board.head.instanceId))

  test("a Rush character can attack the turn it's played"):
    val (s, ref) = playedRusher()
    assert(attacks(s).contains(Action.Attack(ref, CardRef.Leader)))
    val hit = run(s, Action.Attack(ref, CardRef.Leader), Action.NoCounter, TakeLife)
    assertEquals(p2(hit).life.size, 4)

  test("Rush doesn't lift the first-turn rule (6-5-6-1)"):
    for (turnCount, turn) <- List((1, P1), (2, P2)) do
      val (s, ref) = playedRusher(turnCount, turn)
      assertEquals(attacks(s), Nil)
      assertEquals(rejected(s, Action.Attack(ref, CardRef.Leader)), GameError.CantAttackYet)

  test("a Rush character still attacks only once"):
    val (s, ref) = playedRusher()
    val after = run(s, Action.Attack(ref, CardRef.Leader), Action.NoCounter, TakeLife)
    assertEquals(rejected(after, Action.Attack(ref, CardRef.Leader)), GameError.IllegalAttacker(ref))

  test("Rush doesn't override \"can't attack\" (1-3-3)"):
    val stuck = inPlay("p1a", card = rusher, playedThisTurn = true)
    val s = midGame(p1 = player(board = List(stuck)))
      .copy(modifiers = List(Modifier(P1, CardRef.Char("p1a"), Change.Cant(Restriction.Attack), Expiry.EndOfTurn(3))))
    assertEquals(rejected(s, Action.Attack(CardRef.Char("p1a"), CardRef.Leader)),
                 GameError.IllegalAttacker(CardRef.Char("p1a")))

  test("without Rush a new character still has to wait"):
    val s = run(midGame(p1 = player(hand = List(vanilla))), Action.PlayCharacter("VAN"))
    assertEquals(attacks(s).collect { case Action.Attack(a: CardRef.Char, _) => a }, Nil)

  // --- [Rush: Character] 10-1-6-1: the turn it's played, it may attack the opponent's Characters only ---

  val charRusher = Character("RC", "Char Rusher", Set(Color.Red), cost = 2, power = 6000, keywords = Set(Keyword.RushCharacter))

  def playedCharRusher(card: Character = charRusher, turnCount: Int = 3, turn: PlayerId = P1): (GameState, CardRef) =
    // both players hold the card and have a rested Character, so either can be the turn player
    def side(id: String) = player(hand = List(card), board = List(inPlay(id, rested = true)))
    val s = run(midGame(p1 = side("p1r"), p2 = side("p2r"), turn = turn, turnCount = turnCount), Action.PlayCharacter(card.id))
    (s, CardRef.Char(s.players(turn).board.last.instanceId)) // the card just played comes last

  test("[Rush: Character] attacks a rested Character the turn it's played, but not the Leader (10-1-6-1)"):
    val (s, ref) = playedCharRusher()
    assertEquals(attacks(s).collect { case Action.Attack(`ref`, t) => t }, List(CardRef.Char("p2r")))
    assertEquals(rejected(s, Action.Attack(ref, CardRef.Leader)), GameError.IllegalTarget(CardRef.Leader))
    val won = run(s, Action.Attack(ref, CardRef.Char("p2r")), Action.NoCounter)
    assertEquals(p2(won).board, Nil) // 6000 against 3000: K.O.'d

  test("[Rush: Character] with no rested Character to attack: nothing to attack yet"):
    val s = run(midGame(p1 = player(hand = List(charRusher))), Action.PlayCharacter("RC"))
    assertEquals(attacks(s).collect { case Action.Attack(a: CardRef.Char, _) => a }, Nil)

  test("from the next turn on, a [Rush: Character] card attacks like any other"):
    val (s0, ref) = playedCharRusher()
    val later = run(s0, Action.EndTurn, Action.EndTurn)
    assert(attacks(later).contains(Action.Attack(ref, CardRef.Leader)))

  test("[Rush: Character] doesn't lift the first-turn rule (6-5-6-1)"):
    for (turnCount, turn) <- List((1, P1), (2, P2)) do
      val (s, ref) = playedCharRusher(turnCount = turnCount, turn = turn)
      val foeChar = if turn == P1 then "p2r" else "p1r"
      assertEquals(rejected(s, Action.Attack(ref, CardRef.Char(foeChar))), GameError.CantAttackYet)

  test("with both [Rush] and [Rush: Character], [Rush] wins: the Leader too"):
    val both = charRusher.copy(keywords = Set(Keyword.Rush, Keyword.RushCharacter))
    val (s, ref) = playedCharRusher(both)
    assert(attacks(s).contains(Action.Attack(ref, CardRef.Leader)))

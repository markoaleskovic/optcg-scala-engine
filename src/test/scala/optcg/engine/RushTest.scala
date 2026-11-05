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
    val hit = run(s, Action.Attack(ref, CardRef.Leader), Action.NoCounter)
    assertEquals(p2(hit).life.size, 4)

  test("Rush doesn't lift the first-turn rule (6-5-6-1)"):
    for (turnCount, turn) <- List((1, P1), (2, P2)) do
      val (s, ref) = playedRusher(turnCount, turn)
      assertEquals(attacks(s), Nil)
      assertEquals(rejected(s, Action.Attack(ref, CardRef.Leader)), GameError.CantAttackYet)

  test("a Rush character still attacks only once"):
    val (s, ref) = playedRusher()
    val after = run(s, Action.Attack(ref, CardRef.Leader), Action.NoCounter)
    assertEquals(rejected(after, Action.Attack(ref, CardRef.Leader)), GameError.IllegalAttacker(ref))

  test("Rush doesn't override CantAttack"):
    val stuck = inPlay("p1a", card = rusher, playedThisTurn = true).copy(statuses = Set(Status.CantAttack))
    val s = midGame(p1 = player(board = List(stuck)))
    assertEquals(rejected(s, Action.Attack(CardRef.Char("p1a"), CardRef.Leader)),
                 GameError.IllegalAttacker(CardRef.Char("p1a")))

  test("without Rush a new character still has to wait"):
    val s = run(midGame(p1 = player(hand = List(vanilla))), Action.PlayCharacter("VAN"))
    assertEquals(attacks(s).collect { case Action.Attack(a: CardRef.Char, _) => a }, Nil)

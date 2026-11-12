package optcg.engine

import optcg.model.*
import PlayerId.{P1, P2}
import GameEvent.*

// Events for the turn structure and damage: what a GUI, network client or AI sees
class EventTest extends EngineSuite:

  test("a new turn: TurnStarted, the Draw Phase draw, then DON!! added"):
    assertEquals(events(midGame(p2 = player(don = 6, activeDon = 0)), Action.EndTurn),
                 List(EndPhase(P1), TurnStarted(P2, 4), CardsDrawn(P2, 1), DonAdded(P2, 2), MainPhaseStarted(P2)))

  test("DonAdded reports what was really added, and nothing at the cap"):
    assertEquals(events(midGame(p2 = player(don = 9)), Action.EndTurn).collect { case d: DonAdded => d }, List(DonAdded(P2, 1)))
    assert(!events(midGame(p2 = player(don = 10)), Action.EndTurn).exists(_.isInstanceOf[DonAdded]))

  test("the first turn: no draw for the first player, 1 DON!!"):
    val fresh = freshGame()
    val first = actingPlayer(fresh)
    assertEquals(events(fresh, Action.GoFirst, Action.KeepHand, Action.KeepHand),
                 List(GameStarting(first), TurnStarted(first, 1), DonAdded(first, 1), MainPhaseStarted(first)))

  test("a hit on the leader: LeaderDamaged with the number of life cards"):
    val s0 = run(midGame(), Action.Attack(CardRef.Leader, CardRef.Leader))
    assertEquals(events(s0, Action.NoCounter, TakeLife),
                 List(LeaderDamaged(P2, 1, banished = false), BattleEnded(P1, CardRef.Leader, CardRef.Leader)))

  test("Double Attack takes 2, one card at a time; Banish is reported; 1 life gives 1 card"):
    // `answers`: the life-card questions to answer ([Banish] asks none)
    def hitWith(keywords: Set[Keyword], life: Int, answers: Int): List[GameEvent] =
      val atk = Character("ATK", "Attacker", Set(Color.Red), cost = 4, power = 6000, keywords = keywords)
      val s0 = run(midGame(p1 = player(board = List(inPlay("p1a", card = atk))), p2 = player(life = life)),
                   Action.Attack(CardRef.Char("p1a"), CardRef.Leader))
      events(s0, (Action.NoCounter +: List.fill(answers)(TakeLife))*).filterNot(_.isInstanceOf[BattleEnded])
    // one event per life card: damage moves them one at a time (7-1-4-1-1-3), so a [Trigger] can pause it
    assertEquals(hitWith(Set(Keyword.DoubleAttack), 5, answers = 2), List.fill(2)(LeaderDamaged(P2, 1, banished = false)))
    assertEquals(hitWith(Set(Keyword.DoubleAttack, Keyword.Banish), 5, answers = 0), List.fill(2)(LeaderDamaged(P2, 1, banished = true)))
    assertEquals(hitWith(Set(Keyword.DoubleAttack), 1, answers = 1), List(LeaderDamaged(P2, 1, banished = false)))

  test("the winning hit at 0 life reports 0 life cards"):
    val s0 = run(midGame(p2 = player(life = 0)), Action.Attack(CardRef.Leader, CardRef.Leader))
    assertEquals(events(s0, Action.NoCounter), List(LeaderDamaged(P2, 0, banished = false)))

package optcg.engine

import optcg.model.*

// Infinite loops (11-1). A loop shows as the game coming back to exactly the same state (11-1-1-2): the
// same cards in the same areas, the same questions, the same effects waiting. Instance ids don't count:
// a replayed card is a new card (3-1-6) but the same card, so `positionOf` names ids by where they first
// appear. The seed counts: with a shuffle in between, what follows isn't the same.
//
// - Each decision this turn is kept in `GameState.loops`: the position it was made in, the position it
//   led to, and whether it was forced: at most one choice that doesn't restart a loop.
// - From a position reached before, a choice that leads where it led before would restart the loop
//   (the engine is deterministic), so it isn't allowed, unless every choice does: then the player is
//   forced (11-1-1-2). "The same" here is as the deciding player sees it (sightFor), so what they may
//   do never depends on cards they can't see (C10). A player stops a loop by choosing otherwise, and
//   how many times it goes round before that is theirs to decide by their answers. With both players able to stop it, each stops it
//   at their own decisions, which is the fewer of the two numbers (11-1-1-3).
// - When the game comes back to a position and every decision since it was forced, it goes round
//   forever: no player can stop it, and the game is a draw (11-1-1-1). The same inside one step, where
//   auto effects keep causing each other with no decision at all (resolveTriggers).

// The state as 11-1-1-2 compares it: instance ids renamed in order of first appearance, without the id
// counter and this turn's decisions
private[optcg] def positionOf(state: GameState): GameState =
  val s = state.copy(loops = Nil, nextInstanceId = 0)
  val ids = Ids.of[GameState]
  val names = ids.ids(s).distinct.zipWithIndex.toMap
  ids.rename(s, id => InstanceId(names.get(id).fold("gone")(i => s"#$i"))) // "gone": only in a Set, a card no longer in play

private[optcg] def isConcede(a: Action): Boolean = a.isInstanceOf[Action.Concede]

// What the loop rule leaves of `legal` here (11-1-1-2): the choices that don't restart a loop, or all
// of them if none is left. `forced`: the player has no real choice, because only one choice is left
// or every choice restarts a loop. Conceding is always there (1-2-3) and isn't a way to stop a loop.
private[optcg] case class LoopChoices(allowed: List[Action], forced: Boolean)

private[optcg] def loopChoices(state: GameState, legal: List[Action]): LoopChoices =
  def all = LoopChoices(legal, forced = legal.count(!isConcede(_)) <= 1)
  if state.loops.isEmpty then all
  else
    val me = actingPlayer(state)
    val here = positionOf(state)
    lazy val mine = sightFor(here, me)
    // what the decider sees, compared first by a glance (cheap), then in full
    def seenHere(p: GameState) = actingPlayer(p) == me && glance(p) == glance(here) && sightFor(p, me) == mine
    val ledTo = state.loops.filter(l => seenHere(l.from)).map(l => sightFor(l.to, me))
    if ledTo.isEmpty then all
    else
      def restarts(a: Action) = !isConcede(a) && playStep(state, a).exists(o => ledTo.contains(sightFor(positionOf(o.state), me)))
      val fresh = legal.filterNot(restarts)
      fresh.count(!isConcede(_)) match
        case 0 => LoopChoices(legal, forced = true) // every choice restarts it
        case n => LoopChoices(fresh, forced = n == 1)

private[optcg] def loopAllowed(state: GameState, legal: List[Action]): List[Action] = loopChoices(state, legal).allowed

// A few things every player sees: two positions that differ here look different to everyone
private[optcg] def glance(s: GameState): Any =
  (s.turn, s.phase, s.battle, s.pending.map(_.decider),
   PlayerId.values.toList.map { id =>
     val p = s.players(id)
     (p.leader, p.board, p.stage, p.trash, p.don, p.activeDon, p.hand.size, p.deck.size, p.life.size)
   })

// After a decision: keep it, then end the game in a draw if no player can stop the loop it's in (11-1-1-1).
// A new turn starts a new list: turns don't repeat.
// The last time the game was at this position is the shortest way round: if even that had a real
// choice in it, so has every longer one.
private[optcg] def recordDecision(state: GameState, forced: Boolean, o: Outcome): Outcome =
  if isOver(o.state) then o
  else
    val from = positionOf(state)
    val to   = positionOf(o.state)
    val loops = if o.state.turnCount != state.turnCount then Nil else state.loops :+ LoopStep(from, to, forced)
    val next = o.state.copy(loops = loops)
    val i = loops.lastIndexWhere(_.from == to)
    if i >= 0 && loops.drop(i).forall(_.forced) then Outcome(endlessLoop(next), o.events :+ GameEvent.InfiniteLoop)
    else Outcome(next, o.events)

// 11-1-1-1: a draw, and nothing else happens: what was waiting is dropped and an open battle closed,
// as at any end of the game
private[optcg] def endlessLoop(state: GameState): GameState =
  endBattle(state.copy(result = Some(GameResult.Draw), queue = Nil, pending = None))

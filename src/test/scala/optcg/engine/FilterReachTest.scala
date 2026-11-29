package optcg.engine

import optcg.model.*

// The random games (EngineSuite's pool) reach the mechanics of these filters and bans, so the
// invariants checked over those games cover them too
class FilterReachTest extends EngineSuite:

  test("random games reach banned Blockers, HasKeyword and Other choices, and counts of other cards"):
    val states = (1L to 20L).flatMap(g => randomPlayout(g, g * 17).states)
    def asksAbout(p: Predicate)(s: GameState): Boolean = s.pending.exists(_.question match
      case Question.ChooseTargets(_, effect) => targetOf(effect) match
        case Target.Choose(f, _, _) => f.where.contains(p)
        case _                      => false
      case _ => false)
    val banned = states.count(s => s.restrictions.exists(_.what.isInstanceOf[PlayerCant.ActivateBlocker]) &&
      PlayerId.values.exists(p => s.players(p).board.exists(c =>
        hasKeyword(s, p, CardRef.Char(c.instanceId), Keyword.Blocker) && cantActivateBlocker(s, p, c))))
    val counted = states.count(s => s.battle.isDefined && current(s).applied.exists(a =>
      a.source match
        case r @ CardRef.Char(_) => cardAt(s, Chosen(a.controller, r)).exists(_.permanents.exists(_.effect match
          case PermanentEffect.PowerPerCount(_, _, _, _) => true
          case _                                         => false)) && (a.effect match
          case PermanentEffect.Power(Target.This, n) => n > 0
          case _                                     => false)
        case _ => false))
    val reached = Map("banned" -> banned, "keyword" -> states.count(asksAbout(Predicate.HasKeyword(Keyword.Blocker))),
                      "other" -> states.count(asksAbout(Predicate.Other)), "counted" -> counted)
    assert(reached.values.forall(_ > 0), reached)

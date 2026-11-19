package optcg.engine

import optcg.model.*

// Replacement effects (8-1-3-4): "if <a card> would be K.O.'d / removed from the field, <...> instead".
// Every K.O. (in battle or by an effect) and every return to hand by an effect goes through `happen`,
// which offers the replacements that could replace it before it happens:
// - only replacements that can be carried out are offered (8-1-3-4-5), and none that was already
//   applied or declined for this card (8-1-3-4-1, 8-1-3-4-3)
// - the affected card's own replacement first, then the turn player's, then the other player's; a player
//   with several chooses which (8-1-3-4-2)
// - "you may ... instead" can be declined (8-1-3-4-1); then the next replacement, or it happens
// - what replaces it is the replacement owner's effect (8-1-3-4-7); sending the card to the hand
//   is a removal of its own, which other replacements may replace in turn (8-1-3-4-6)

private[optcg] def happen(state: GameState, h: Happening, used: List[ReplacementKey]): Outcome =
  val card = affected(h)
  val prohibited = h match // a "can't" isn't a replacement: it simply doesn't happen (1-3-3)
    case Happening.KO(c, true, _)  => cant(state, c.owner, c.ref, Restriction.BeKOdInBattle)
    case Happening.KO(c, false, _) => cant(state, c.owner, c.ref, Restriction.BeKOdByEffects)
    case Happening.Return(_, _)    => false
  if cardAt(state, card).isEmpty || prohibited then Outcome(state)
  else replacementsFor(state, h, used) match
    case Nil        => happenNow(state, h)
    case candidates =>
      val own = candidates.filter(k => Chosen(k.owner, k.source) == card)
      val group =
        if own.nonEmpty then own
        else List(state.turn, opponent(state.turn)).map(p => candidates.filter(_.owner == p)).find(_.nonEmpty).getOrElse(Nil)
      val applying = group.map(k => ChoiceOption(None, applied(k, h, used :+ k)))
      if group.size == 1 && !group.head.r.optional then resolve(state, group.head.owner, group.head.source, applying.head.effect)
      else
        val decline = Option.when(group.forall(_.r.optional))(ChoiceOption(None, Effect.Happen(h, used ++ group)))
        ask(state, group.head.owner, Question.ChooseOption(applying ++ decline), Continuation(group.head.owner, group.head.source, Nil))

private[optcg] def affected(h: Happening): Chosen = h match
  case Happening.KO(c, _, _)  => c
  case Happening.Return(c, _) => c

// It happens, as it would have without replacements
private[optcg] def happenNow(state: GameState, h: Happening): Outcome = h match
  case Happening.KO(c, _, _) => c.ref match
    case CardRef.Char(id) => koCharacter(state, c.owner, id) // [On K.O.] fires for the card's owner
    case CardRef.Leader | CardRef.Stage(_) => Outcome(state) // only Characters are K.O.'d (10-2-1-2)
  case Happening.Return(c, _) => returnToHand(state, c.owner, c.ref)

// The replacement effects that could replace `h` now: valid (their card in play, conditions met, as
// permanent effects), covering this card and cause, not used yet, and possible to carry out
private[optcg] def replacementsFor(state: GameState, h: Happening, used: List[ReplacementKey]): List[ReplacementKey] =
  val look = current(state)
  look.applied.collect { case Applied(owner, source, PermanentEffect.Replace(r), None) => ReplacementKey(owner, source, r) }
    .distinct.filterNot(used.contains).filter(k => covers(state, look, k, h) && possible(state, k))

private[optcg] def covers(state: GameState, look: Lookup, k: ReplacementKey, h: Happening): Boolean =
  def targets(t: Target, c: Chosen) = fixedTargets(state, k.owner, k.source, t, look).contains(c)
  (k.r.when, h) match
    case (Situation.KOd(t, cause), Happening.KO(c, inBattle, by)) =>
      targets(t, c) && (cause match
        case KOCause.Any             => true
        case KOCause.Battle          => inBattle
        case KOCause.Effect          => !inBattle
        case KOCause.OpponentsEffect => by.exists(_ != c.owner))
    case (Situation.RemovedByOpponent(t), Happening.KO(c, false, Some(by))) => by != c.owner && targets(t, c)
    case (Situation.RemovedByOpponent(t), Happening.Return(c, by))          => by != c.owner && targets(t, c)
    case _ => false

// 8-1-3-4-5: a replacement that can't be carried out can't be applied. For "you may", only what both
// players can check decides whether it's offered; if just the hand can't pay, the question still comes
// and that answer isn't legal (canSayYes), so being asked doesn't give the hand away (C10). A mandatory
// one asks nothing, so it's checked in full.
private[optcg] def possible(state: GameState, k: ReplacementKey): Boolean = k.r.instead match
  case Instead.Pay(costs) =>
    if k.r.optional then canPayByCounts(state, k.owner, Some(k.source), costs) else canPay(state, k.owner, Some(k.source), costs)
  case Instead.SendTo(_)  => true

// What happens instead, as the replacement owner's effect (8-1-3-4-7)
private[optcg] def applied(k: ReplacementKey, h: Happening, used: List[ReplacementKey]): Effect =
  val card = affected(h)
  val instead = k.r.instead match
    case Instead.Pay(costs) => Effect.WithCost(costs, Effect.All(Nil)) // it doesn't happen
    // to the hand: a removal of its own, which replacements may replace in turn (8-1-3-4-6)
    case Instead.SendTo(Destination.Hand) => Effect.Happen(Happening.Return(card, k.owner), used)
    case Instead.SendTo(to) => Effect.SendFromField(card, to, kod = h.isInstanceOf[Happening.KO])
  Effect.Resume(Continuation(k.owner, k.source, List(instead)))

// A card in play goes to `to` instead of where it would have gone. Still K.O.'d if it was a K.O. (10-2-1),
// but [On K.O.] only activates if it lands in an open area (8-4-5): the trash yes, the hand or deck no.
private[optcg] def sendFromField(state: GameState, card: Chosen, to: Destination, kod: Boolean): Outcome =
  findInPlay(state.players(card.owner), card.ref) match
    case None => Outcome(state)
    case Some(c) =>
      val changes = effectChanges(current(state), card.owner, card.ref) // as on the field, for [On K.O.]
      val left = updatePlayer(state, card.owner) { p =>
        val gone = card.ref match
          case CardRef.Char(id)  => p.copy(board = p.board.filterNot(_.instanceId == id))
          case CardRef.Stage(_)  => p.copy(stage = None)
          case CardRef.Leader    => p
        placeMoved(gone, to, List(c.card))
      }
      (c.card, card.ref) match
        case (ch: Character, CardRef.Char(id)) if kod && to == Destination.Trash =>
          Outcome(left).emit(GameEvent.CharacterKOd(card.owner, InPlay(id, ch, c.rested, c.playedThisTurn, c.attachedDon), changes))
        case _ => Outcome(left).emit(GameEvent.MovedFromField(card.owner, c, to, kod))

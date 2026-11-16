package optcg.engine

import optcg.model.*

enum Action:
  // 1-2-3: either player, at any moment while the game is on, even when it isn't their move; they
  // lose at once. No card can affect, force or replace it (1-2-4): it skips every other rule.
  case Concede(player: PlayerId)
  case EndTurn
  case PlayCharacter(cardId: String, replacing: Option[InstanceId] = None)
  case PlayStage(cardId: String) // to the Stage area, trashing the Stage already there (3-8-5-1)
  case Attack(attacker: CardRef, target: CardRef)
  case AttachDon(target: CardRef)
  case Activate(ref: CardRef, index: Int) // [Activate: Main]: the ability at `index` on one of your cards in play
  case ActivateEvent(cardId: String)      // use an Event from your hand: [Main] in your Main Phase, [Counter] in your opponent's Counter Step
  case Counter(cardId: String, target: CardRef)
  case Block(instanceId: InstanceId) // defender rests a [Blocker] to make it the new target
  case NoBlock                    // defender doesn't block
  case NoCounter // defender is done countering
  // Answers to a pending decision (8-4-4)
  case Yes, No // for "you may ..."
  case Select(owner: PlayerId, ref: CardRef) // choose one more target (in the order picked)
  case DoneSelecting                         // stop choosing, once at least the minimum is chosen
  case ResolveFirst(index: Int)              // which simultaneous trigger resolves next (index into the options)
  case Pick(index: Int)                      // choose a card in a search, hand or trash (index into those cards)
  case PlaceNext(index: Int)                 // put this remaining card in its spot next (index into the remaining)
  case PlaceLife(index: Int, onTop: Boolean) // a Life card looked at goes to the top or the bottom of the Life cards next
  case ChooseOption(index: Int)              // one of the options of "choose one" or "choose a number"
  case ReturnDon(from: DonSource)            // DON!! −X: return one DON!! from here
  // Pregame
  case GoFirst, GoSecond // the flip winner's choice
  case Mulligan, KeepHand

package optcg.engine

import optcg.model.*

enum GameError:
  // step's rules accepted it but legalActions doesn't list it: the two disagree, which is an engine bug.
  // step only does what legalActions lists, so the list is the one source of what's legal.
  case NotLegal
  case RestartsLoop // from exactly the same state, the same choice again would restart a loop (11-1-1-2)
  case WrongPhase(expected: Phase, actual: Phase)
  case CardNotInHand(cardId: String)
  case NotEnoughDon(need: Int, have: Int)
  case IllegalAttacker(attacker: CardRef)
  case IllegalTarget(target: CardRef)
  case CantAttackYet
  case BoardFull
  case BoardNotFull //if for some reason someone tries to replace a card while its not full
  case NoCounterValue(cardId: String) //card has counter 0
  case NoBattle   //calling counter with no open battle
  case BattlePending  // a main phase action while a battle is open
  case WrongBattleStep(current: BattleStep) // e.g. a counter during the Block Step, or a second block
  case IllegalBlocker(blocker: CardRef)     // not an active, usable [Blocker] of the defender
  case DecisionPending // another action while an effect is waiting for a decision
  case NoDecision      // an answer (Yes, No, ...) when nothing is pending, or the wrong kind
  case IllegalSelection(owner: PlayerId, ref: CardRef) // not a candidate, or already chosen
  case SelectionIncomplete(min: Int)                   // DoneSelecting before the minimum
  case NoSuchOption(index: Int)                        // ResolveFirst with an index outside the options
  case NoDonThere(from: DonSource)                     // ReturnDon from a place with no DON!!
  case NoTrigger                                       // Yes to a life card without a [Trigger]
  case CantPayCost                                     // Yes to "you may [cost]" when the hand can't pay it
  case CantBePlayed(cardId: String)                    // an effect forbids playing it from the hand (4-7-2)
  case NoSuchAbility(ref: CardRef, index: Int)         // no [Activate: Main] ability there
  case AbilityUnusable(ref: CardRef, index: Int)       // its conditions, [Once Per Turn] or cost don't allow it now
  case NotAMainEvent(cardId: String)                   // ActivateEvent in the Main Phase with a card that isn't an Event with [Main]
  case NotAStage(cardId: String)                       // PlayStage with a card that isn't a Stage
  case NotACounterEvent(cardId: String)                // ActivateEvent in the Counter Step with a card that isn't an Event with [Counter]
  case SetupPending   // a game action before the game has started
  case NotInSetup     // a pregame action after the game has started
  case GameOver // running out of cards and etc.


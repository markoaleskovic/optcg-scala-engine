enum GameError:
  case NotYourTurn //dont think this can happen but whatever
  case WrongPhase(expected: Phase, actual: Phase)
  case CardNotInHand(cardId: String)
  case NotEnoughDon(need: Int, have: Int)
  case IllegalAttacker(attacker: CardRef)
  case IllegalTarget(target: CardRef)
  case CantAttackYet
  case BoardFull
  case NotImplemented
  case NoCounterValue(cardId: String) //card has counter 0
  case NoBattle   //calling counter with no open battle
  case BattlePending  // a main phase action while a battle is open
  case GameOver // running out of cards and etc.


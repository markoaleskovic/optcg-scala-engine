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
  case GameOver // running out of cards and etc.


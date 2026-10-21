enum GameError:
  case NotYourTurn //dont think this can happen but whatever
  case WrongPhase(expected: Phase, actual: Phase)
  case CardNotInHand(cardId: String)
  case NotEnoughDon(need: Int, have: Int)
  case IllegalTarget(targetId: String)
  case BoardFull
  case NotImplemented
  case GameOver // running out of cards and etc.


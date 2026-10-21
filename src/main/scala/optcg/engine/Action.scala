enum Action:
  case EndTurn
  case PlayCharacter(cardId: String)
  case Attack(attackerId: String, targetId: String)
  //PlayEffect, Counter, PlayStage, PlayEvent, LeaderEffect etc..

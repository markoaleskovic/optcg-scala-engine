enum CardRef:
  case Leader
  case Char(instanceId: String)

enum Action:
  case EndTurn
  case PlayCharacter(cardId: String)
  case Attack(attacker: CardRef, target: CardRef)
  //PlayEffect, Counter, PlayStage, PlayEvent, LeaderEffect etc..

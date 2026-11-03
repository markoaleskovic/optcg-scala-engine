package optcg.engine

import optcg.model.*

enum Action:
  case EndTurn
  case PlayCharacter(cardId: String)
  case Attack(attacker: CardRef, target: CardRef)
  case AttachDon(target: CardRef)
  case Counter(cardId: String)
  case NoCounter // defender is done countering
  //PlayEffect, PlayStage, PlayEvent, LeaderEffect etc..

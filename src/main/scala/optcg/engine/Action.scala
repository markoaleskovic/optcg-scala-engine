package optcg.engine

import optcg.model.*

enum Action:
  case EndTurn
  case PlayCharacter(cardId: String, replacing: Option[String] = None)
  case Attack(attacker: CardRef, target: CardRef)
  case AttachDon(target: CardRef)
  case Counter(cardId: String, target: CardRef)
  case NoCounter // defender is done countering
  // Pregame
  case GoFirst, GoSecond // the flip winner's choice
  case Mulligan, KeepHand
  //PlayEffect, PlayStage, PlayEvent, LeaderEffect etc..

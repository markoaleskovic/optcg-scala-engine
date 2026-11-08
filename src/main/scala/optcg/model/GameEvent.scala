package optcg.model

// Things that happened during a step. The engine uses them to find triggered abilities,
// and returns them to the caller (GUI animations, game log, network updates, AI rewards).
// They are never stored in GameState. They carry no hidden information: a draw says how
// many cards, not which ones.
enum GameEvent:
  case CharacterPlayed(owner: PlayerId, instanceId: String)
  case CardsDrawn(player: PlayerId, count: Int)
  case AttackDeclared(player: PlayerId, attacker: CardRef, target: CardRef) // refs from each side's view
  case Blocked(player: PlayerId, instanceId: String)
  case CharacterKOd(owner: PlayerId, card: CardInPlay) // the card as it was on the field (10-2-17-1)
  case EndPhase(player: PlayerId)                      // `player`'s End Phase has started (6-6)
  case TurnStarted(player: PlayerId, turnCount: Int)   // Refresh Phase of a new turn (6-2)
  case DonAdded(player: PlayerId, count: Int)          // DON!! Phase (6-4), only if any were added
  // damage to a Leader (7-1-4-1-1): `lifeCards` moved from life (0 at 0 life, which wins the game),
  // to the trash with [Banish], otherwise to the hand
  case LeaderDamaged(player: PlayerId, lifeCards: Int, banished: Boolean)
  case CardRested(owner: PlayerId, ref: CardRef)                  // rested by an effect (only if it was active)
  case ReturnedToHand(owner: PlayerId, card: CardInPlay)          // the card as it was on the field
  case LookedAtTop(player: PlayerId, count: Int)                  // only the player sees which (11-3-1)
  case RevealedToHand(player: PlayerId, cards: List[Card])        // deck to hand is revealed (11-2-1)
  case TrashedFromDeck(player: PlayerId, cards: List[Card])       // the trash is open (3-1-5)
  case PlacedOnDeck(player: PlayerId, count: Int, to: Placement)  // the order stays hidden (3-1-8)
  // cards chosen from a hand or trash and moved; shown, since they go to or from an open area,
  // or between two secret areas (11-2-1)
  case CardsMoved(owner: PlayerId, cards: List[Card], from: Zone, to: Destination)
  case DonRested(player: PlayerId, count: Int)                  // ① paid (8-3-1-5)
  case DonReturned(player: PlayerId, from: DonSource)           // one DON!! back to the DON!! deck (8-3-1-6)

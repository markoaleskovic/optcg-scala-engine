package optcg.model

// Things that happened during a step. The engine uses them to find triggered abilities,
// and returns them to the caller (GUI animations, game log, network updates, AI rewards).
// They are never stored in GameState. They carry no hidden information: a draw says how
// many cards, not which ones.
enum GameEvent:
  case CharacterPlayed(owner: PlayerId, instanceId: InstanceId)
  case CardsDrawn(player: PlayerId, count: Int)
  case AttackDeclared(player: PlayerId, attacker: CardRef, target: CardRef) // refs from each side's view
  case Blocked(player: PlayerId, instanceId: InstanceId)
  // the card as it was on the field, and what other effects did to its effects there (10-2-17-1)
  case InfiniteLoop // a loop no player can stop: the game is a draw (11-1-1-1)
  case CharacterKOd(owner: PlayerId, card: CardInPlay, changes: EffectChanges = EffectChanges())
  // a replacement effect sent a card from the field somewhere else (8-1-3-4): `kod` if it was a K.O.
  // (still K.O.'d, 10-2-1, but [On K.O.] doesn't activate outside the open trash, 8-4-5). It was in play,
  // so it's named.
  case MovedFromField(owner: PlayerId, card: InPlay[Card], to: Destination, kod: Boolean)
  case EndPhase(player: PlayerId)                      // `player`'s End Phase has started (6-6)
  case TurnStarted(player: PlayerId, turnCount: Int)   // Refresh Phase of a new turn (6-2)
  // DON!! from the DON!! deck: in the DON!! Phase (6-4, active) or by an effect, only if any were added
  case DonAdded(player: PlayerId, count: Int, rested: Boolean = false)
  // damage to a Leader (7-1-4-1-1): `lifeCards` moved from life (0 at 0 life, which wins the game),
  // to the trash with [Banish], otherwise to the hand
  case LeaderDamaged(player: PlayerId, lifeCards: Int, banished: Boolean)
  case CardRested(owner: PlayerId, ref: CardRef)                  // rested by an effect (only if it was active)
  case ReturnedToHand(owner: PlayerId, card: InPlay[Card])          // the card as it was on the field
  case LookedAtTop(player: PlayerId, count: Int)                  // only the player sees which (11-3-1)
  case RevealedToHand(player: PlayerId, cards: List[Card])        // deck to hand is revealed (11-2-1)
  case TrashedFromDeck(player: PlayerId, cards: List[Card])       // the trash is open (3-1-5)
  case PlacedOnDeck(player: PlayerId, count: Int, to: Placement)  // the order stays hidden (3-1-8)
  // cards chosen from a hand or trash and moved; shown, since they go to or from an open area,
  // or between two secret areas (11-2-1)
  case CardsMoved(owner: PlayerId, cards: List[Card], from: Zone, to: Destination)
  case DonRested(player: PlayerId, count: Int)                  // ① paid (8-3-1-5)
  case DonReturned(player: PlayerId, from: DonSource)           // one DON!! back to the DON!! deck (8-3-1-6)
  // an Event was used: it's in the trash and its cost is paid; its effect comes next (2-7-3).
  // "Card activation", which "when you activate an Event" refers to (8-5-2, 8-5-4)
  case EventActivated(player: PlayerId, card: Event)
  // a Character from the hand used as a counter in the Counter Step (7-1-3-1-1): it's in the trash, and
  // `target` gains `amount` power for this battle (its counter as changed by effects, 2-10-3, 2-10-4)
  case CounterUsed(player: PlayerId, card: Character, target: CardRef, amount: Int)
  // a Stage was played to the Stage area ([On Play], 10-2-6-1); `replaced` is the Stage it trashed (3-8-5-1)
  case StagePlayed(owner: PlayerId, instanceId: InstanceId, replaced: Option[Stage])
  // damage: a life card revealed for its [Trigger] instead of going to the hand (10-1-5-1); it
  // leaves the life area but goes nowhere until its [Trigger] is done (10-1-5-3)
  case TriggerRevealed(player: PlayerId, card: Card)
  case TriggerCardTrashed(player: PlayerId, card: Card) // after its [Trigger] (10-1-5-3)
  case DeckShuffled(player: PlayerId)                   // by an effect (3-2-4); nobody sees the new order
  case Conceded(player: PlayerId)                       // 1-2-3: they lose at once
  case MainPhaseStarted(player: PlayerId)               // 6-5-1
  case BattleEnded(player: PlayerId, attacker: CardRef, target: CardRef) // 7-1-5-1; refs from each side, as in AttackDeclared
  case GameStarting(chooser: PlayerId)                  // 5-2-1-5-1: the order is chosen, hands aren't drawn yet
  case CardSetActive(owner: PlayerId, ref: CardRef)     // set active by an effect (only if it was rested)
  case DonGiven(player: PlayerId, to: CardRef, count: Int) // rested DON!! from the cost area, given by an effect
  case DonSetActive(player: PlayerId, count: Int)       // rested DON!! in the cost area set active by an effect
  case LookedAtLife(player: PlayerId, owner: PlayerId, count: Int) // only `player` sees which (11-3-1, 3-10-3)
  case LifeArranged(owner: PlayerId, top: Int, bottom: Int)        // how many went where; not which

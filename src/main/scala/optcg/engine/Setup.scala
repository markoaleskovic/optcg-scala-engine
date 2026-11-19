package optcg.engine

import optcg.model.*

private[optcg] def shuffle[A](cards: List[A], seed: Long): (List[A], Long) = Rng.shuffle(cards, seed)

// A fair coin flip; true = heads
private[optcg] def flip(seed: Long): (Boolean, Long) = Rng.nextBoolean(seed)

private[optcg] def draw[A](deck: List[A], n: Int): (List[A], List[A]) =
  deck.splitAt(n)


private[optcg] object Setup:
  // Shuffles both decks and flips for who chooses the turn order (5-2-1-4).
  // Hands are drawn only after the order is chosen, so the chooser can't see theirs first.
  // Only validated decks are accepted (5-1-2), so a game can't start with an illegal deck.
  // `cacheValues`: faster, for many games in a row (bots, training); see GameState.cacheValues.
  def newGame(deck1: ValidDeck, deck2: ValidDeck, seed: Long, cacheValues: Boolean = false): GameState =
    val (cards1, seed2) = shuffle(deck1.deck.cards, seed)
    val (cards2, seed3) = shuffle(deck2.deck.cards, seed2)
    val (p1Wins, seed4) = flip(seed3)
    val chooser = if p1Wins then PlayerId.P1 else PlayerId.P2

    def fresh(deck: Deck, cards: List[Card]): Player =
      Player(leader = InPlay(LeaderId, deck.leader), hand = Nil, deck = cards, life = Nil, board = Nil, don = 0, activeDon = 0)

    GameState(
      players = Map(PlayerId.P1 -> fresh(deck1.deck, cards1), PlayerId.P2 -> fresh(deck2.deck, cards2)),
      turn = chooser,         // placeholder until the order is chosen
      phase = Phase.Refresh,
      turnCount = 0,          // no turn has started; Refresh makes this turn 1
      nextInstanceId = 0,
      result = None,
      seed = seed4,
      pregame = Some(Pregame.ChooseOrder(chooser)),
      cacheValues = cacheValues
    )

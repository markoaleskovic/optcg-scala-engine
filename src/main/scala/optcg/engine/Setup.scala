package optcg.engine

import optcg.model.*
import scala.util.Random

def shuffle[A](cards: List[A], seed: Long): (List[A], Long) = 
  val rng = Random(seed)
  val shuffled = rng.shuffle(cards)
  (shuffled, rng.nextLong())

def draw[A](deck: List[A], n: Int): (List[A], List[A]) =
  deck.splitAt(n)


object Setup:
  def newGame(deck1: Deck, deck2: Deck, seed: Long): GameState = 
    val (shuffledDeck, seed2) =  shuffle(deck1.cards, seed)
    val (hand, afterHand) = draw(shuffledDeck, 5)
    val (life, remainingDeck) = draw(afterHand, deck1.leader.life)
   
    val player1 = Player(leader = deck1.leader,
                         hand = hand,
                         deck = remainingDeck,
                         life = life,
                         board = Nil,
                         don = 0,
                         activeDon = 0)

    val (shuffledDeck2, seed3) = shuffle(deck2.cards, seed2)
    val (hand2, afterHand2) = draw(shuffledDeck2, 5)
    val (life2, remainingDeck2) = draw(afterHand2, deck2.leader.life)

    val player2 = Player(leader = deck2.leader,
                         hand = hand2,
                         deck = remainingDeck2,
                         life = life2,
                         board = Nil,
                         don = 0,
                         activeDon = 0)
    
    val initial = GameState(
      players = Map(PlayerId.P1 -> player1, PlayerId.P2 -> player2),
      turn = PlayerId.P1,
      phase = Phase.Refresh,
      turnCount = 0,          // no turn has started; Refresh makes this turn 1
      seed = seed3,
      nextInstanceId = 0,
      result = None
    )
    enterPhase(Phase.Refresh, initial)



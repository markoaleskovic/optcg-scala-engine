package optcg.driver

import optcg.model.*
import optcg.engine.*

// Everything here works on one player's view (engine.viewFor), never on the GameState, so the text
// driver can't show a player anything the rules hide from them (C10).

// Sorted by declaration order, so the output never depends on Set iteration order
def showKeywords(ks: Set[Keyword]): String =
  ks.toList.sortBy(_.ordinal).map {
    case Keyword.Rush         => " [Rush]"
    case Keyword.DoubleAttack => " [Double Attack]"
    case Keyword.Banish       => " [Banish]"
    case Keyword.Blocker      => " [Blocker]"
    case Keyword.Unblockable  => " [Unblockable]"
    case Keyword.RushCharacter => " [Rush: Character]"
  }.mkString

def showCard(c: Card): String =
  val identity = showIdentity(c) match
    case ""   => ""
    case text => s" | $text"
  c match
    case ch: Character =>
      s"${ch.name} [${ch.id}] cost ${ch.cost}, power ${ch.power}, counter ${ch.counter}${showKeywords(ch.keywords)}$identity"
    case other => // an Event or Stage shows its kind and cost; a Leader has no cost
      s"${other.name} [${other.id}]${costOf(other).fold("")(cost => s" ${kindName(other)}, cost $cost")}$identity"

// A card's text, one indented line per ability, under its summary line
def textLines(c: Card, indent: String): List[String] = cardText(c).map(indent + "  " + _)


// Display only. A ref or power that can't be found is shown as an obvious marker, never a plausible value.
def missing(id: String): String = s"<missing $id>"

def showRef(p: CardsInPlay, ref: CardRef): String = ref match
  case CardRef.Leader => s"Leader ${p.leader.card.name}"
  case CardRef.Char(id) => p.board.find(_.instanceId == id).map(c => s"${c.card.name} [$id]").getOrElse(missing(id.text))
  case CardRef.Stage(id) => p.stage.filter(_.instanceId == id).map(s => s"Stage ${s.card.name} [$id]").getOrElse(missing(id.text))

def showPower(v: PlayerView, owner: PlayerId, ref: CardRef): String =
  v.players(owner).power.get(ref).fold(missing("power"))(_.toString)

// The question as the viewer sees it in full: always, for the player answering it
def openQuestion(v: PlayerView): Option[PendingView.Open] = v.pending.collect { case p: PendingView.Open => p }


// An action of the viewer's, described from their view (the actions in `v.legal`)
def describe(v: PlayerView, action: Action): String =
  val me = v.players(v.turn)
  val foe = v.players(opponent(v.turn))
  def nameIn(hand: Cards, id: String) = hand.shown.find(_.id == id).map(_.name).getOrElse(missing(id))
  val question = openQuestion(v).map(_.question)
  action match
    case Action.EndTurn           => "End turn"
    case Action.Concede(_)        => "Concede (you lose the game)"
    case Action.PlayCharacter(id, None)      => s"Play ${nameIn(me.hand, id)}"
    case Action.PlayStage(id)     =>
      s"Play the Stage ${nameIn(me.hand, id)}" + me.stage.fold("")(old => s", trashing ${old.card.name}")
    case Action.PlayCharacter(id, Some(old)) => s"Play ${nameIn(me.hand, id)}, trashing ${showRef(me, CardRef.Char(old))}"
    case Action.AttachDon(t)      => s"Attach DON!! to ${showRef(me, t)}"
    case Action.ActivateEvent(id) =>
      // [Main] for the turn player outside a battle, [Counter] for the defender in one
      val user   = v.players(v.acting)
      val timing = if v.battle.isDefined then Timing.Counter else Timing.Main
      user.hand.shown.collectFirst { case e: Event if e.id == id => e }.fold(s"Activate ${missing(id)}") { e =>
        val text = eventAbility(e, timing).fold("")(a => ": " + showAbility(a, "This Event"))
        s"Activate the Event ${e.name}$text"
      }
    case Action.Activate(ref, i)  =>
      val text = abilitiesIn(me, ref).flatMap(_.lift(i)).fold(s"ability ${i + 1}")(showAbility(_, selfName(ref)))
      s"Activate ${showRef(me, ref)}: $text"
    case Action.Attack(a,t)       => s"Attack ${showRef(foe, t)} with ${showRef(me, a)}"
    case Action.Counter(id, t)    => s"Counter with ${nameIn(foe.hand, id)} on ${showRef(foe, t)}"
    case Action.Block(id)         => s"Block with ${showRef(foe, CardRef.Char(id))}"
    case Action.NoBlock           => "Don't block"
    case Action.NoCounter         => "No (more) counters"
    case Action.GoFirst           => "Go first"
    case Action.GoSecond          => "Go second"
    case Action.KeepHand          => "Keep hand"
    case Action.Mulligan          => "Mulligan (redraw 5)"
    case Action.Yes               => openQuestion(v).map(p => (p.question, p.source)) match
      case Some((Question.YesNo(effect, _), source)) => s"Yes: ${showEffect(effect, selfName(source))}"
      case Some((Question.LifeCard(card, _), _)) =>
        s"Yes: reveal ${card.name} and activate its [Trigger]: ${card.trigger.fold("")(showEffect(_, "This card"))}"
      case _                                       => "Yes"
    case Action.No                => question match
      case Some(Question.LifeCard(card, _)) => s"${if card.trigger.isDefined then "No: add" else "Add"} ${card.name} to your hand"
      case _                                      => "No"
    case Action.Select(owner, ref) => question match
      case Some(_: Question.ChooseTrashToPlay) => s"Trash ${showRef(v.players(owner), ref)} to make room"
      case _                                   => s"Choose ${showRef(v.players(owner), ref)} ($owner)"
    case Action.DoneSelecting      => "Done choosing"
    case Action.Pick(i)            => question match
      case Some(q: Question.Search) => q.looked.lift(i).fold(s"Take card ${i + 1}")(c => s"Take ${c.name} [${c.id}] (card ${i + 1} from the top)")
      case Some(q: Question.ChooseCards) => q.cards.lift(i).fold(s"Choose card ${i + 1}")(c => s"Choose ${c.name} [${c.id}] from ${zoneWord(q.from)}")
      case _                        => s"Take card ${i + 1}"
    case Action.PlaceNext(i)       => question match
      case Some(q: Question.PlaceCards) =>
        q.remaining.lift(i).fold(s"Place card ${i + 1} next")(c => s"Place ${c.name} [${c.id}] next (${placeWord(q.to)})")
      case _ => s"Place card ${i + 1} next"
    case Action.ChooseOption(i)    => question match
      case Some(Question.ChooseOption(options)) =>
        options.lift(i).fold(s"Choose option ${i + 1}") { o =>
          o.number.fold(s"Choose: ${showEffect(o.effect, selfName(openQuestion(v).fold(CardRef.Leader)(_.source)))}")(n => s"Choose $n")
        }
      case _ => s"Choose option ${i + 1}"
    case Action.PlaceLife(i, onTop) => question match
      case Some(q: Question.ArrangeLife) =>
        q.remaining.lift(i).fold(s"Place Life card ${i + 1}")(l => s"Place ${l.card.name} at the ${if onTop then "top" else "bottom"} of the Life cards")
      case _ => s"Place Life card ${i + 1} at the ${if onTop then "top" else "bottom"}"
    case Action.ReturnDon(from)    => s"Return a DON!! ${donFromWord(v.players(v.acting), from)}"
    case Action.ResolveFirst(i)    => question match
      case Some(Question.OrderTriggers(options)) =>
        options.lift(i).fold(s"Resolve option $i first")(t => s"Resolve first: ${showTrigger(v, t)}")
      case _ => s"Resolve option $i first"

// When a continuous effect ends, in words
def expiryWords(e: Expiry): String = e match
  case Expiry.EndOfBattle    => "this battle"
  case Expiry.EndOfTurn(t)   => s"until the end of turn $t"
  case Expiry.StartOfTurn(t) => s"until turn $t starts"

// The "can't" effects on one card in play, as flags: "can't attack until turn 5 starts"
def cantFlags(v: PlayerView, owner: PlayerId, ref: CardRef): List[String] =
  v.modifiers.collect { case Modifier(`owner`, `ref`, Change.Cant(r), until) => s"${restrictionWords(r)} ${expiryWords(until)}" }

def renderPlayer(v: PlayerView, id: PlayerId): String =
  val p = v.players(id)
  def keywords(ref: CardRef) = showKeywords(p.keywords.getOrElse(ref, Set.empty)) // printed or gained
  val leaderFlags = (Option.when(p.leader.rested)("rested").toList ++ cantFlags(v, id, CardRef.Leader)).map(f => s" ($f)").mkString
  val leaderLine =
    s"$id ${showRef(p, CardRef.Leader)} ${showPower(v, id, CardRef.Leader)}${keywords(CardRef.Leader)}$leaderFlags"
  val leaderText = (showIdentity(p.leader.card) match { case "" => Nil; case t => List(s"   $t") }) ++ textLines(p.leader.card, " ")
  // face-up Life cards are open (3-10-2-1): "Life 4 (face-up: Lucky, 3rd from the top)"
  val faceUp = p.life.zipWithIndex.collect { case (Some(c), i) => s"${c.name}, ${if i == 0 then "on top" else s"${i + 1}. from the top"}" }
  val lifeText = s"Life ${p.life.size}${if faceUp.isEmpty then "" else faceUp.mkString(" (face-up: ", "; ", ")")}"
  val stats = s" $lifeText Deck ${p.deck.size} Hand ${p.hand.size} Trash ${p.trash.size} DON ${p.activeDon}/${p.don}"
  val board = p.board.map { c => 
    val ref = CardRef.Char(c.instanceId)
    val flags = (List(
      Option.when(c.rested)("rested"),
      Option.when(c.playedThisTurn)("new"),
      Option.when(c.attachedDon > 0)(s"+${c.attachedDon} DON")
    ).flatten ++ cantFlags(v, id, ref)).mkString(", ")
    s"  [${c.instanceId}] ${c.card.name} ${showPower(v, id, ref)}${keywords(ref)} $flags" ::
      textLines(c.card, "  ")
  }.flatten
  val stage = p.stage.toList.flatMap { s =>
    s"  Stage [${s.instanceId}] ${s.card.name}${if s.rested then " (rested)" else ""}" :: textLines(s.card, "  ")
  }
  (leaderLine :: leaderText ++ (stats :: board) ++ stage).mkString("\n")


// One log line per event, read against a view after the step (the K.O. carries its own snapshot).
// Events hold nothing secret (see GameEvent), so any player's view will do.
def describeEvent(after: PlayerView, e: GameEvent): String =
  def name(owner: PlayerId, ref: CardRef) = showRef(after.players(owner), ref)
  def cards(n: Int) = s"$n card${if n == 1 then "" else "s"}"
  e match
    case GameEvent.CharacterPlayed(owner, id)     => s"$owner plays ${name(owner, CardRef.Char(id))}"
    case GameEvent.CardsDrawn(p, n)               => s"$p draws ${cards(n)}"
    case GameEvent.AttackDeclared(p, a, t)        => s"$p attacks ${name(opponent(p), t)} with ${name(p, a)}"
    case GameEvent.Blocked(p, id)                 => s"$p blocks with ${name(p, CardRef.Char(id))}"
    case GameEvent.InfiniteLoop                   => "An infinite loop no player can stop: the game is a draw"
    case GameEvent.CharacterKOd(owner, card, _)   => s"$owner's ${card.card.name} [${card.instanceId}] is K.O.'d"
    case GameEvent.EndPhase(p)                    => s"$p's End Phase"
    case GameEvent.TurnStarted(p, n)              => s"Turn $n starts: $p"
    case GameEvent.DonAdded(p, n, rested)         => s"$p adds $n DON!!${if rested then ", rested" else ""}"
    case GameEvent.EventActivated(p, e)           => s"$p activates the Event ${e.name}"
    case GameEvent.CounterUsed(p, c, t, n)        => s"$p counters with ${c.name}: +$n power to ${name(p, t)}"
    case GameEvent.TriggerRevealed(p, c)          => s"$p reveals ${c.name} from their life and activates its [Trigger]"
    case GameEvent.TriggerCardTrashed(p, c)       => s"$p's ${c.name} goes to the trash after its [Trigger]"
    case GameEvent.DeckShuffled(p)                => s"$p shuffles their deck"
    case GameEvent.LookedAtLife(p, owner, n)      => s"$p looks at the top ${cards(n)} of ${if p == owner then "their" else s"$owner's"} Life"
    case GameEvent.LifeArranged(owner, t, b)      => s"$owner's Life: $t placed on top, $b at the bottom"
    case GameEvent.Conceded(p)                    => s"$p concedes"
    case GameEvent.MainPhaseStarted(p)            => s"$p's Main Phase"
    case GameEvent.BattleEnded(_, _, _)           => "The battle ends"
    case GameEvent.CardSetActive(owner, ref)      => s"$owner's ${name(owner, ref)} is set active"
    case GameEvent.DonGiven(p, to, n)             => s"$p gives $n rested DON!! to ${name(p, to)}"
    case GameEvent.DonSetActive(p, n)             => s"$p sets $n DON!! active"
    case GameEvent.MovedFromField(owner, c, to, kod) =>
      val where = to match
        case Destination.Hand        => "to their hand"
        case Destination.Trash       => "to the trash"
        case Destination.DeckBottom  => "to the bottom of their deck"
        case Destination.LifeTop(up) => s"to the top of their Life${if up then ", face-up" else ""}"
        case Destination.Field(_)    => "nowhere"
      s"$owner's ${c.card.name} [${c.instanceId}]${if kod then " is K.O.'d and" else ""} goes $where instead"
    case GameEvent.GameStarting(c)                => s"$c chose the turn order; \"At the start of the game\" effects activate"
    case GameEvent.StagePlayed(p, id, replaced)   =>
      s"$p plays ${name(p, CardRef.Stage(id))}" + replaced.fold("")(old => s", trashing ${old.name}")
    case GameEvent.CardRested(owner, ref)         => s"$owner's ${name(owner, ref)} is rested"
    case GameEvent.ReturnedToHand(owner, card)    => s"$owner's ${card.card.name} [${card.instanceId}] returns to hand"
    case GameEvent.LookedAtTop(p, n)              => s"$p looks at the top ${cards(n)} of their deck"
    case GameEvent.RevealedToHand(p, cs)          => s"$p reveals ${cs.map(_.name).mkString(", ")} and adds ${if cs.size == 1 then "it" else "them"} to hand"
    case GameEvent.TrashedFromDeck(p, cs)         => s"$p trashes ${cs.map(_.name).mkString(", ")} from the top of their deck"
    case GameEvent.PlacedOnDeck(p, n, to)         => s"$p places ${cards(n)} ${placeWord(to)}"
    case GameEvent.CardsMoved(p, cs, from, to)    =>
      val where = to match
        case Destination.Hand       => "to hand"
        case Destination.Trash      => "to the trash"
        case Destination.DeckBottom => "to the bottom of their deck"
        case Destination.Field(r)   => if r then "to the field, rested" else "to the field"
        case Destination.LifeTop(up) => s"to the top of their Life${if up then ", face-up" else ""}"
      s"$p moves ${cs.map(_.name).mkString(", ")} from ${zoneWord(from)} $where"
    case GameEvent.DonRested(p, n)                => s"$p rests $n DON!!"
    case GameEvent.DonReturned(p, from)           => s"$p returns a DON!! ${donFromWord(after.players(p), from)} to the DON!! deck"
    case GameEvent.LeaderDamaged(p, 0, _)         => s"$p's Leader takes damage with no life left"
    case GameEvent.LeaderDamaged(p, n, banished)  =>
      s"$p loses ${cards(n)} of life${if banished then " to the trash (Banish)" else " to hand"}"

// "Guard [c3]: [On Block] This Character gains ..." (a K.O.'d source is shown from its snapshot)
def showTrigger(v: PlayerView, t: Trigger): String =
  val (where, self) = t.source match
    case TriggerSource.InPlay(ref) => (showRef(v.players(t.controller), ref), selfName(ref))
    case TriggerSource.KOd(card, _) => (s"${card.card.name} [${card.instanceId}] (K.O.'d)", "This Character")
    case TriggerSource.Delayed(ref) => (s"${showRef(v.players(t.controller), ref)} (delayed)", selfName(ref))
  s"$where: ${showAbility(t.ability, self)}"

def donFromWord(p: CardsInPlay, from: DonSource): String = from match
  case DonSource.CostActive  => "from the cost area (active)"
  case DonSource.CostRested  => "from the cost area (rested)"
  case DonSource.Given(ref)  => s"given to ${showRef(p, ref)}"

def zoneWord(z: Zone): String = z match
  case Zone.Hand   => "hand"
  case Zone.Trash  => "the trash"
  case Zone.NoArea => "its [Trigger]"
  case Zone.Life    => "the top of their Life"
  case Zone.DeckTop => "the top of their deck"

def destinationWord(to: Destination): String = to match
  case Destination.Hand       => "to add to hand"
  case Destination.Trash      => "to trash"
  case Destination.DeckBottom => "to place at the bottom of the deck (in the order chosen)"
  case Destination.Field(_)   => "to play (in the order chosen)"
  case Destination.LifeTop(up) => s"to put on top of the Life cards${if up then " face-up" else ""} (in the order chosen)"

def placeWord(to: Placement): String = to match
  case Placement.Bottom => "at the bottom of the deck"
  case Placement.Top    => "on top of the deck"
  case Placement.Trash  => "in the trash"

// How an effect's text refers to its own card
def selfName(source: CardRef): String = source match
  case CardRef.Leader  => "This Leader"
  case CardRef.Char(_) => "This Character"
  case CardRef.Stage(_) => "This Stage"

def renderPending(v: PlayerView, pending: PendingView): String = pending match
  case p: PendingView.Open            => renderQuestion(v, p)
  case PendingView.Secret(who, what) => renderSecret(who, what)

// What the other player sees of a question that holds secret cards: who decides, and about what
def renderSecret(who: PlayerId, what: SecretQuestion): String =
  def more(n: Int) = if n > 0 then s" (${n} more damage after this)" else ""
  val doing = what match
    case SecretQuestion.Search(n)            => s"is looking at the top $n cards of their deck"
    case SecretQuestion.PlaceCards(n, to)    => s"is choosing the order of $n cards going ${placeWord(to)}"
    case SecretQuestion.ChooseCards(from, n, to) => s"is choosing from their ${zoneWord(from)} of $n cards ${destinationWord(to)}"
    case SecretQuestion.LifeCard(n)          => s"is taking a life card${more(n)}"
    case SecretQuestion.ArrangeLife(owner, n)  => s"is looking at $n of ${owner}'s Life cards and placing them at the top or bottom"
    case SecretQuestion.ChooseTrashToPlay(card, _, _) =>
      s"has a full Character area and is choosing a Character to trash so ${card.name} can be played"
  s"WAITING: $who $doing"

def renderQuestion(v: PlayerView, p: PendingView.Open): String =
  val who = p.decider
  p.question match
    case Question.LifeCard(card, remaining) =>
      val more = if remaining > 0 then s" (${remaining} more damage after this)" else ""
      card.trigger match
        case Some(effect) =>
          s"DECISION for $who: your life card ${card.name} has [Trigger] ${showEffect(effect, "This card")} " +
            s"Activate it instead of adding the card to your hand?$more"
        case None => s"DECISION for $who: your life card ${card.name} goes to your hand$more"
    case Question.YesNo(_, _) =>
      s"DECISION for $who: an effect of ${showRef(v.players(p.controller), p.source)} asks \"you may\""
    case Question.ChooseTargets(sel, effect) =>
      val howMany = if sel.min == sel.max then s"${sel.max}" else s"${sel.min} to ${sel.max}"
      val picked = if sel.chosen.isEmpty then "none yet" else sel.chosen.map(c => showRef(v.players(c.owner), c.ref)).mkString(", ")
      s"DECISION for $who: choose $howMany for \"${showEffect(effect, selfName(p.source))}\" (chosen: $picked)"
    case Question.Search(looked, sel, _) =>
      val cards = looked.zipWithIndex.map { (c, i) =>
        val mark = if sel.chosen.contains(i) then " (taken)" else if sel.candidates.contains(i) then " (can take)" else ""
        s"${i + 1}. ${c.name}$mark"
      }.mkString(", ")
      s"DECISION for $who: top of your deck: $cards. Take up to ${sel.max}, or none"
    case Question.PlaceCards(remaining, placed, to) =>
      val last = if to == Placement.Bottom then "the last one placed ends at the very bottom" else "the last one placed ends on top"
      s"DECISION for $who: choose the order for ${remaining.size} cards going ${placeWord(to)} ($last); placed so far: ${if placed.isEmpty then "none" else placed.map(_.name).mkString(", ")}"
    case q: Question.ReturnDon =>
      s"DECISION for $who: DON!! −${q.remaining}: choose where to return ${if q.remaining == 1 then "a DON!!" else "the next DON!!"} from"
    case q: Question.ChooseTrashToPlay =>
      s"DECISION for $who: your Character area is full; choose a Character to trash so ${q.card.name} can be played (3-7-6-1, not a K.O.)"
    case q: Question.ChooseCards =>
      val howMany = if q.sel.min == q.sel.max then s"${q.sel.max}" else s"${q.sel.min} to ${q.sel.max}"
      val picked = if q.sel.chosen.isEmpty then "none yet" else q.sel.chosen.map(q.cards).map(_.name).mkString(", ")
      s"DECISION for $who: choose $howMany from ${zoneWord(q.from)} ${destinationWord(q.to)} (chosen: $picked)"
    case Question.OrderTriggers(options) =>
      s"DECISION for $who: ${options.size} of your effects trigger at the same time; choose which resolves first"
    case Question.ChooseOption(options) =>
      val what = if options.exists(_.number.isDefined) then "a number" else "one option"
      s"DECISION for $who: an effect of ${showRef(v.players(p.controller), p.source)} asks you to choose $what"
    case q: Question.ArrangeLife =>
      def names(cs: List[InLife]) = if cs.isEmpty then "none" else cs.map(l => s"${l.card.name}${if l.faceUp then " (face-up)" else ""}").mkString(", ")
      s"DECISION for $who: ${q.owner}'s top Life cards: ${names(q.remaining)}. Place each at the top or bottom (top so far: ${names(q.top)}; bottom so far: ${names(q.bottom)})"

def renderBattle(v: PlayerView, b: Battle): String =
  val me = v.players(v.turn)
  val foe = v.players(opponent(v.turn))
  val atk = showPower(v, v.turn, b.attacker)
  val dfn = showPower(v, opponent(v.turn), b.target)
  s"BATTLE (${stepName(v, b)}): ${showRef(me, b.attacker)} $atk vs ${showRef(foe, b.target)} $dfn"

// The battle step as the rules name it (7-1). EndOfBattle is the engine's point after the damage: a
// decision there comes from the Damage Step (a [Trigger], 7-1-4-1-1-2) or from what it caused (an [On K.O.]).
def stepName(v: PlayerView, b: Battle): String = b.step match
  case BattleStep.Attack      => "Attack Step"
  case BattleStep.Block | BattleStep.EndOfBlock => "Block Step"
  case BattleStep.Counter     => "Counter Step"
  case BattleStep.EndOfBattle =>
    val lifeCard = v.pending.exists {
      case p: PendingView.Open        => p.question.isInstanceOf[Question.LifeCard]
      case PendingView.Secret(_, what) => what.isInstanceOf[SecretQuestion.LifeCard]
    }
    if lifeCard then "Damage Step" else "End of the Battle"
  case BattleStep.Ended       => "End of the Battle"

// The screen for the view's player: both sides, the battle, the question, and their own hand
def render(v: PlayerView): String =
  val header = v.pregame match
    case Some(Pregame.ChooseOrder(c)) => s"\n=== Setup: $c won the coin flip and chooses ==="
    case Some(Pregame.StartOfGame(_, _)) => "\n=== Setup: at the start of the game ==="
    case Some(Pregame.Mulligan(p))    => s"\n=== Setup: $p, keep or mulligan? ==="
    case None                         => s"\n=== Turn ${v.turnCount}, ${v.turn}'s turn ==="
  val battle = v.battle.map(renderBattle(v, _)).toList ++ v.pending.map(renderPending(v, _)).toList
  val restrictions = v.restrictions.map { r =>
    r.what match
      case PlayerCant.PlayCards(where) => s"${r.player} can't play ${showDeckCards(where, plural = true)} ${expiryWords(r.until)}"
  }
  val me = v.players(v.viewer)
  // a cost or counter changed by an effect is shown after the card: "(now cost 2, counter 2000)"
  def changed(c: Card, i: Int): String =
    val cost    = me.handCosts.lift(i).flatten.filter(n => !costOf(c).contains(n)).map(n => s"cost $n")
    val counter = me.handCounters.lift(i).filter(n => c match { case ch: Character => ch.counter != n; case _ => false }).map(n => s"counter $n")
    (cost.toList ++ counter.toList) match
      case Nil  => ""
      case list => s" (now ${list.mkString(", ")})"
  val hand = s"${v.viewer} hand:" :: me.hand.shown.zipWithIndex.flatMap((c, i) => (" " + showCard(c) + changed(c, i)) :: textLines(c, " "))
  (List(header, renderPlayer(v, opponent(v.turn)), "", renderPlayer(v, v.turn)) ++ restrictions ++ battle ++ hand)
    .mkString("\n")

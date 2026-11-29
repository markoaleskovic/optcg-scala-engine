package optcg.driver

import optcg.model.*

// Card text from ability data, in the style of printed cards:
//   "[DON!! x1] [When Attacking] This Character gains +1000 power during this battle."
// Pure string building. Every enum is matched in full, so a new kind of effect, timing or
// condition is flagged here by the compiler until it has text.

// Bracket conditions go in front of the text ("[DON!! x1] [Your Turn] ..."); the others read as
// an "If ..., " clause, the way cards print them
def isBracket(c: Condition): Boolean = c match
  case Condition.DonAtLeast(_) | Condition.YourTurn | Condition.OpponentsTurn => true
  case Condition.LeaderMatches(_) | Condition.CountAtLeast(_, _)             => false

def showCondition(c: Condition): String = c match
  case Condition.DonAtLeast(x)          => s"[DON!! x$x]"
  case Condition.YourTurn               => "[Your Turn]"
  case Condition.OpponentsTurn          => "[Opponent's Turn]"
  case Condition.LeaderMatches(where)   => showLeaderCheck(where)
  case Condition.CountAtLeast(f, n)     =>
    val whose = f.side match
      case Side.Yours     => "you have"
      case Side.Opponents => "your opponent has"
      case Side.Either    => "there are"
    s"$whose $n or more ${showFilter(f.copy(side = Side.Either))}"

// "your Leader is [Nami]", "your Leader has the {Navy} type", or both joined with "and"
def showLeaderCheck(where: List[Predicate]): String =
  def check(p: Predicate): String = p match
    case Predicate.Named(n)        => s"is [$n]"
    case Predicate.HasType(t)      => s"has the {${t.label}} type"
    case Predicate.TypeContains(p) => s"has a type including \"$p\""
    case Predicate.NameContains(p) => s"has \"$p\" in its name"
    case Predicate.HasColor(c)     => s"is ${c.toString.toLowerCase}"
    case Predicate.HasAttribute(a) => s"has the <${a.label}> attribute"
    case Predicate.PowerAtMost(n)  => s"has $n power or less"
    case Predicate.CostAtMost(n)   => s"has a cost of $n or less"
    case Predicate.BaseCostAtMost(n)  => s"has a base cost of $n or less"
    case Predicate.BasePowerAtMost(n) => s"has a base power of $n or less"
    case Predicate.HasKeyword(k)   => s"has${showKeywords(Set(k))}"
    case Predicate.Other           => "is another card"
    case Predicate.Rested          => "is rested"
    case Predicate.Active          => "is active"
    case Predicate.OfCategory(c)   => s"is a ${c.toString} card"
    case Predicate.Multicolor      => "is multicolor"
    case Predicate.NoBaseEffect    => "has no base effect"
    case Predicate.CardNumber(id)  => s"is $id"
    case Predicate.Not(inner)      => s"isn't (${check(inner)})"
  s"your Leader ${where.map(check).mkString(" and ")}"

// Words for a group of cards around a noun: "{Navy} type <noun> with a cost of 3 or less". Shared by
// filters on cards in play (showFilter) and by cards in a deck, hand or trash (showDeckCards); the
// predicates keep their order ("other" first), adjectives before the noun and the rest after it.
def describeCards(where: List[Predicate], noun: String, plural: Boolean): String =
  val (their, isnt) = if plural then ("their", "that aren't") else ("its", "that isn't")
  val other  = where.collect { case Predicate.Other => "other" } // always first: "other {Navy} type Characters"
  val before = where.collect {
    case Predicate.HasType(t)      => s"{${t.label}} type"
    case Predicate.Named(n)        => s"[$n]"
    case Predicate.HasColor(c)     => c.toString.toLowerCase
    case Predicate.Multicolor      => "multicolor"
    case Predicate.HasAttribute(a) => s"<${a.label}>"
    case Predicate.HasKeyword(k)   => showKeywords(Set(k)).trim
    case Predicate.Rested          => "rested"
    case Predicate.Active          => "active"
  }
  val after = where.collect {
    case Predicate.Not(Predicate.Named(n)) => s"other than [$n]"
    case Predicate.Not(Predicate.CardNumber(id)) => s"other than $id"
    case Predicate.NoBaseEffect            => "with no base effect"
    case Predicate.CardNumber(id)          => s"with the card number $id"
    case Predicate.Not(Predicate.PowerAtMost(n)) => s"with ${n + 1} power or more"
    case Predicate.Not(p)                  => s"$isnt ${showDeckCards(List(p), plural)}"
    case Predicate.CostAtMost(n)           => s"with a cost of $n or less"
    case Predicate.PowerAtMost(n)          => s"with $n power or less"
    case Predicate.BaseCostAtMost(n)       => s"with a base cost of $n or less"
    case Predicate.BasePowerAtMost(n)      => s"with a base power of $n or less"
    case Predicate.TypeContains(p)         => s"with a type including \"$p\""
    case Predicate.NameContains(p)         => s"with \"$p\" in $their name"
  }
  (other ++ before ++ List(noun) ++ after).mkString(" ")

// Cards outside play, named by their category: "{Navy} type Character card other than [Nami]"
def showDeckCards(where: List[Predicate], plural: Boolean): String =
  val s = if plural then "s" else ""
  val noun = where.collectFirst { case Predicate.OfCategory(c) => c } match
    case Some(Category.Character) => s"Character card$s"
    case Some(Category.Event)     => s"Event$s"
    case Some(Category.Stage)     => s"Stage$s"
    case None                     => s"card$s"
  describeCards(where, noun, plural)

// "If <cond> and <cond>, <text>" for non-bracket conditions
def withIfs(conditions: List[Condition], text: String): String =
  conditions.filterNot(isBracket) match
    case Nil => text
    case ifs => s"If ${ifs.map(showCondition).mkString(" and ")}, ${lowerFirst(text)}"

// Timings printed as a phrase that leads the sentence ("At the start of your turn, draw 1 card.")
// rather than a bracket
def timingPhrase(t: Timing): Option[String] = t match
  case Timing.StartOfYourTurn           => Some("At the start of your turn")
  case Timing.StartOfOpponentsTurn      => Some("At the start of your opponent's turn")
  case Timing.StartOfYourMainPhase      => Some("At the start of your Main Phase")
  case Timing.StartOfOpponentsMainPhase => Some("At the start of your opponent's Main Phase")
  case Timing.EndOfThisBattle           => Some("At the end of a battle in which this card battles")
  case Timing.StartOfGame               => Some("At the start of the game")
  case _                                => None

def showTiming(t: Timing): String = t match
  case Timing.OnPlay             => "[On Play]"
  case Timing.WhenAttacking      => "[When Attacking]"
  case Timing.OnOpponentsAttack  => "[On Your Opponent's Attack]"
  case Timing.OnBlock            => "[On Block]"
  case Timing.OnKO               => "[On K.O.]"
  case Timing.EndOfYourTurn      => "[End of Your Turn]"
  case Timing.EndOfOpponentsTurn => "[End of Your Opponent's Turn]"
  case Timing.ActivateMain       => "[Activate: Main]"
  case Timing.Main               => "[Main]"
  case Timing.Counter            => "[Counter]"
  case other                     => timingPhrase(other).getOrElse(other.toString)

// Cards in play: "your opponent's {Navy} type Characters with a cost of 3 or less"
def showFilter(f: CardFilter, plural: Boolean = true): String =
  val whose = f.side match
    case Side.Yours     => List("your")
    case Side.Opponents => List("your opponent's")
    case Side.Either    => Nil
  val kind = f.kinds.toList.sortBy(_.ordinal) match
    case List(Kind.Leader)    => "Leader"
    case List(Kind.Character) => if plural then "Characters" else "Character"
    case List(Kind.Stage)     => if plural then "Stages" else "Stage"
    case kinds                => kinds.mkString(" or ") + (if plural then " cards" else " card")
  val category = f.where.collect { case Predicate.OfCategory(c) => s"(${c.toString} cards)" }
  ((whose :+ describeCards(f.where, kind, plural)) ++ category).mkString(" ")

// `self` is how the card refers to itself: "This Character" or "This Leader"
def showTarget(t: Target, self: String): String = t match
  case Target.This                     => self
  case Target.YourLeader               => "Your Leader"
  case Target.AllYourCharacters        => "All of your Characters"
  // "up to 1 of your opponent's Characters", but "1 Character" / "2 Characters" when no side is named
  case Target.Choose(f, count, upTo)   =>
    val upToText = if upTo then "Up to " else ""
    if f.side == Side.Either then s"$upToText$count ${showFilter(f, plural = count != 1)}".capitalize
    else s"$upToText$count of ${showFilter(f)}".capitalize
  case Target.AllMatching(f)           => if f.side == Side.Either then s"All ${showFilter(f)}" else s"All of ${showFilter(f)}"

// Does the target name several cards ("All of your Characters gain ...")?
def pluralTarget(t: Target): Boolean = t match
  case Target.AllYourCharacters | Target.AllMatching(_) => true
  case Target.Choose(_, count, _)                       => count > 1
  case Target.This | Target.YourLeader                  => false

def showPowerChange(t: Target, amount: Int, self: String): String =
  val verb = if pluralTarget(t) then "gain" else "gains"
  val sign = if amount >= 0 then "+" else ""
  s"${showTarget(t, self)} $verb $sign$amount power"

def showGain(t: Target, k: Keyword, self: String): String =
  s"${showTarget(t, self)} ${if pluralTarget(t) then "gain" else "gains"}${showKeywords(Set(k))}"

def showCant(t: Target, r: Restriction, self: String): String = s"${showTarget(t, self)} ${restrictionWords(r)}"

def restrictionWords(r: Restriction): String = r match
  case Restriction.Attack         => "can't attack"
  case Restriction.Block          => "can't activate [Blocker]"
  case Restriction.BeKOdInBattle  => "can't be K.O.'d in battle"
  case Restriction.BeKOdByEffects => "can't be K.O.'d by effects"
  case Restriction.BecomeActive   => "won't become active in the Refresh Phase"

def showDuration(d: Duration): String = d match
  case Duration.ThisBattle               => "during this battle"
  case Duration.ThisTurn                 => "during this turn"
  case Duration.UntilYourNextTurn        => "until the start of your next turn"
  case Duration.ThroughOpponentsNextTurn => "until the end of your opponent's next turn"
  case Duration.ThroughYourNextTurn      => "until the end of your next turn"

// A player restriction: "your opponent can't play Character cards with a cost of 5 or more"
def showPlayerCant(whose: Side, what: PlayerCant): String =
  val who = whose match
    case Side.Yours     => "you"
    case Side.Opponents => "your opponent"
    case Side.Either    => "no player"
  s"$who ${if whose == Side.Either then "can" else "can't"} ${playerCantWords(what)}"

// What the player can't do: "play Character cards with a cost of 5 or more"
def playerCantWords(what: PlayerCant): String = what match
  case PlayerCant.PlayCards(where)       => s"play ${showDeckCards(where, plural = true)}"
  case PlayerCant.ActivateBlocker(Nil)   => "activate [Blocker]"
  case PlayerCant.ActivateBlocker(where) => s"activate [Blocker] on ${describeCards(where, "Characters", plural = true)}"

// "for every 2 cards in your hand", "for every 3 of your Characters"
def showCount(count: Count, every: Int): String =
  def whose(s: Side) = s match
    case Side.Yours     => "your"
    case Side.Opponents => "your opponent's"
    case Side.Either    => "each player's"
  val what = count match
    case Count.HandCards(s)  => s"card${if every == 1 then "" else "s"} in ${whose(s)} hand"
    case Count.LifeCards(s)  => s"of ${whose(s)} Life card${if every == 1 then "" else "s"}"
    case Count.TrashCards(s) => s"card${if every == 1 then "" else "s"} in ${whose(s)} trash"
    case Count.DonCards(s)   => s"of ${whose(s)} DON!! card${if every == 1 then "" else "s"} on the field"
    case Count.InPlay(f)     => s"of ${showFilter(f, plural = every != 1)}"
  s"for every $every $what"

def costChangeWords(amount: Int): String = if amount < 0 then s"−${-amount} cost" else s"+$amount cost"

def showEffect(e: Effect, self: String): String = e match
  case Effect.Draw(n, upTo)                   => s"Draw ${if upTo then "up to " else ""}$n card${if n == 1 then "" else "s"}."
  case Effect.ShuffleDeck                     => "Shuffle your deck."
  case Effect.WinGame                         => "You win the game."
  case Effect.LoseGame                        => "You lose the game."
  case Effect.PowerMod(target, amount, until) => s"${showPowerChange(target, amount, self)} ${showDuration(until)}."
  case Effect.Gain(target, keyword, until)    => s"${showGain(target, keyword, self)} ${showDuration(until)}."
  case Effect.Forbid(target, r, until)        => s"${showCant(target, r, self)} ${showDuration(until)}."
  case Effect.ForbidPlayer(whose, what, until) => s"${showPlayerCant(whose, what).capitalize} ${showDuration(until)}."
  case Effect.SetActive(target)               => s"Set ${lowerFirst(showTarget(target, self))} as active."
  case Effect.CostMod(target, amount, until)  => s"Give ${lowerFirst(showTarget(target, self))} ${costChangeWords(amount)} ${showDuration(until)}."
  case Effect.SetBasePower(target, v, until)  => s"${showTarget(target, self)}'s base power becomes $v ${showDuration(until)}."
  case Effect.SetBaseCost(target, v, until)   => s"${showTarget(target, self)}'s base cost becomes $v ${showDuration(until)}."
  case Effect.SetPowerToZero(target, until)   => s"Set the power of ${lowerFirst(showTarget(target, self))} to 0 ${showDuration(until)}."
  case Effect.PowerPerCount(target, count, each, every, until) =>
    s"${showPowerChange(target, each, self)} ${showCount(count, every)} ${showDuration(until)}."
  case Effect.GiveDon(target, n, upTo)        =>
    s"Give ${if upTo then "up to " else ""}$n rested DON!! card${if n == 1 then "" else "s"} to ${lowerFirst(showTarget(target, self))}."
  case Effect.GiveDonTo(_, n, _)              => s"Give $n rested DON!! card${if n == 1 then "" else "s"} to the chosen card."
  case Effect.SetDonActive(n, upTo)           =>
    s"Set ${if upTo then "up to " else ""}$n of your DON!! card${if n == 1 then "" else "s"} as active."
  case Effect.RestDon(whose, n, upTo)         =>
    val of = whose match
      case Side.Yours     => "your"
      case Side.Opponents => "your opponent's"
      case Side.Either    => "each player's"
    s"Rest ${if upTo then "up to " else ""}$n of $of DON!! card${if n == 1 then "" else "s"}."
  case Effect.Later(at, effect)               =>
    val when = at match
      case Moment.EndOfThisBattle => "At the end of this battle"
      case Moment.EndOfThisTurn   => "At the end of this turn"
    s"$when, ${lowerFirst(showEffect(effect, self))}"
  case Effect.All(effects)                    => // "Draw 1 card. Then, your Leader gains ..."
    effects.map(showEffect(_, self)) match
      case first :: rest => (first :: rest.map(lowerFirst)).mkString(" Then, ")
      case Nil           => ""
  case Effect.May(inner)                      => s"You may: ${showEffect(inner, self)}"
  case Effect.KO(target)                      => s"K.O. ${lowerFirst(showTarget(target, self))}."
  case Effect.Rest(target)                    => s"Rest ${lowerFirst(showTarget(target, self))}."
  case Effect.ReturnToHand(target)            => s"Return ${lowerFirst(showTarget(target, self))} to the owner's hand."
  case Effect.If(conditions, inner)           => withIfs(conditions, showEffect(inner, self))
  case Effect.TrashFromTop(n)                 => s"Trash $n card${if n == 1 then "" else "s"} from the top of your deck."
  case Effect.Pay(cost)                       => s"${showCost(cost, self).capitalize}."
  case Effect.Resume(rest)                    => rest.remaining.map(showEffect(_, self)).mkString(" ")
  case Effect.DealDamage(whose, n)            =>
    val whom = whose match
      case Side.Opponents => "your opponent's Leader"
      case Side.Yours     => "your Leader"
      case Side.Either    => "each Leader"
    s"Deal $n damage to $whom."
  case Effect.DamageTo(_, n)                  => s"Deal $n damage."
  case Effect.ChooseOne(chooser, options)     =>
    val who = if chooser == Side.Opponents then "Your opponent chooses" else "Choose"
    options.flatMap(_.number) match
      case Nil     => s"$who one: ${options.map(o => showEffect(o.effect, self)).mkString(" Or: ")}"
      case numbers => s"$who a number from ${numbers.min} to ${numbers.max}: " +
                        options.map(o => s"${o.number.getOrElse(0)}: ${showEffect(o.effect, self)}").mkString(" / ")
  case Effect.By(whose, effect)               =>
    whose match
      case Side.Yours     => showEffect(effect, self)
      case Side.Opponents => s"Your opponent: ${showEffect(effect, self)}"
      case Side.Either    => s"Each player, the turn player first: ${showEffect(effect, self)}"
  case Effect.AsPlayer(_, effect)             => showEffect(effect, self)
  case Effect.Happen(Happening.KO(_, _, _), _) => "Don't replace it: it's K.O.'d."
  case Effect.Happen(Happening.Return(_, _), _) => "Don't replace it: it returns to its owner's hand."
  case Effect.SendFromField(_, to, _)          => s"Instead, ${sendWords(to)}."
  case Effect.LookAtLife(whose, n)            =>
    val of = if whose == Side.Opponents then "your opponent's" else "your"
    s"Look at $n card${if n == 1 then "" else "s"} from the top of $of Life cards and place ${if n == 1 then "it" else "them"} at the top or bottom of the Life cards in any order."
  case Effect.WithCost(costs, effect)         => s"${costs.map(showCost(_, self)).mkString(" and ").capitalize}: ${showEffect(effect, self)}"
  // internal steps of damage processing, shown only if a log or prompt ever prints them
  case Effect.TrashTriggerCard                => "Trash the [Trigger] card."
  case Effect.PlayThis                        => "Play this card."
  case Effect.ActivateThisMain                => "Activate this card's [Main] effect."
  case Effect.ActivateThisCounter             => "Activate this card's [Counter] effect."
  case Effect.Negate(target, which, until)    => s"Negate ${negatedWords(which)} of ${lowerFirst(showTarget(target, self))} ${showDuration(until)}."
  case Effect.ContinueDamage(n)               => s"Take the remaining damage ($n)."
  case Effect.AddDon(n, rested, upTo)         =>
    val many = if n == 1 then "card" else "cards"
    val it   = if n == 1 then "it" else "them"
    s"Add ${if upTo then "up to " else ""}$n DON!! $many from your DON!! deck and ${if rested then s"rest $it" else s"set $it as active"}."
  case Effect.Move(from, to, count, upTo, where, whose) =>
    val upToText = if upTo then "up to " else ""
    val what = showDeckCards(where, plural = count != 1)
    val zone = from match
      case Zone.Hand    => "hand"
      case Zone.Trash   => "trash"
      case Zone.NoArea  => "[Trigger] card"
      case Zone.Life    => "Life cards"
      case Zone.DeckTop => "deck"
    val (yours, theirs) = if whose == Side.Opponents then ("their", "Your opponent") else ("your", "")
    val top = from == Zone.Life || from == Zone.DeckTop
    val cardsWord = s"card${if count == 1 then "" else "s"}"
    (from, to) match
      case (_, Destination.LifeTop(faceUp)) =>
        val source = if top then s"the top of $yours $zone" else s"$yours $zone"
        s"Add $upToText$count ${if top then cardsWord else what} from $source to the top of $yours Life cards${if faceUp then " face-up" else ""}."
      case (_, Destination.Trash) if top  => s"Trash $upToText$count $cardsWord from the top of $yours $zone."
      case (_, Destination.Hand) if top   => s"Add $upToText$count $cardsWord from the top of $yours $zone to $yours hand."
      case (Zone.Hand, Destination.Trash) if whose == Side.Opponents => s"$theirs trashes $upToText$count $what from their hand."
      case (_, Destination.Trash)      => s"Trash $upToText$count $what from $yours $zone."
      case (_, Destination.Hand)       => s"Add $upToText$count $what from $yours $zone to $yours hand."
      case (_, Destination.DeckBottom) => s"Place $upToText$count $what from $yours $zone at the bottom of $yours deck."
      case (_, Destination.Field(rested)) =>
        // only Characters can be played, so say "Character card" even when the filter doesn't
        val withCategory = if where.exists { case Predicate.OfCategory(_) => true; case _ => false } then where
                           else Predicate.OfCategory(Category.Character) :: where
        val playWhat = showDeckCards(withCategory, plural = count != 1)
        s"Play $upToText$count $playWhat from $yours $zone${if rested then " rested" else ""}."
  case Effect.LookAtTop(n, take, restTo)      =>
    val look = s"Look at $n card${if n == 1 then "" else "s"} from the top of your deck"
    val rest = restTo match
      case Placement.Bottom => "place the rest at the bottom of your deck in any order."
      case Placement.Top    => "place the rest at the top of your deck in any order."
      case Placement.Trash  => "trash the rest."
    if take.count == 0 then s"$look. Then, $rest"
    else
      val what = showDeckCards(take.where, plural = take.count > 1)
      s"$look; reveal up to ${take.count} $what and add ${if take.count == 1 then "it" else "them"} to your hand. Then, $rest"

// For a target in the middle of a sentence: "K.O. up to 1 of ...", "Rest your Leader."
// "Draw 1 card." -> "draw 1 card.", but a first word that's a term keeps its case: "K.O.", "DON!!"
def lowerFirst(s: String): String =
  val firstWord = s.takeWhile(_ != ' ')
  if s.isEmpty || firstWord.exists(c => c == '.' || c == '!') then s else s.head.toLower.toString + s.tail

def showAbility(a: Ability, self: String): String =
  val brackets = a.conditions.filter(isBracket).map(showCondition)
  val effect = withIfs(a.conditions, showEffect(a.effect, self))
  // "You may trash 1 card from your hand and rest this Character: Draw 2 cards." (8-3-1-4)
  // an [Activate: Main] cost is part of choosing to activate, so no "You may"
  val costText = a.cost.map(showCost(_, self)).mkString(" and ")
  val text =
    if a.cost.isEmpty then effect
    else if a.timing == Timing.ActivateMain then s"${costText.capitalize}: $effect"
    else s"You may $costText: $effect"
  val once = if a.oncePerTurn then List("[Once Per Turn]") else Nil
  timingPhrase(a.timing) match
    case Some(phrase) => ((brackets ++ once) :+ s"$phrase, ${lowerFirst(text)}").mkString(" ")
    case None         => ((brackets :+ showTiming(a.timing)) ++ once).mkString(" ") + " " + text

// "①" .. "⑩" for resting DON!! (8-3-1-5)
def donSymbol(n: Int): String = if n >= 1 && n <= 10 then ('\u2460' + n - 1).toChar.toString else s"($n)"

// "If this Character would be K.O.'d by your opponent's effect, you may trash 1 card from your hand instead."
def showReplacement(r: Replacement, self: String): String =
  val situation = r.when match
    case Situation.KOd(t, cause) =>
      val how = cause match
        case KOCause.Any             => ""
        case KOCause.Battle          => " in battle"
        case KOCause.Effect          => " by an effect"
        case KOCause.OpponentsEffect => " by your opponent's effect"
      s"${lowerFirst(showTarget(t, self))} would be K.O.'d$how"
    case Situation.RemovedByOpponent(t) => s"${lowerFirst(showTarget(t, self))} would be removed from the field by your opponent's effect"
  val instead = r.instead match
    case Instead.Pay(costs) => costs.map(showCost(_, self)).mkString(" and ")
    case Instead.SendTo(to) => sendWords(to)
  s"If $situation, ${if r.optional then "you may " else ""}$instead instead."

// "the effects", "the [On Play] effects"
def negatedWords(which: Negation): String = which match
  case Negation.All         => "the effects"
  case Negation.OfTiming(t) => s"the ${showTiming(t)} effects"

def sendWords(to: Destination): String = to match
  case Destination.Hand           => "return it to its owner's hand"
  case Destination.Trash          => "trash it"
  case Destination.DeckBottom     => "place it at the bottom of its owner's deck"
  case Destination.LifeTop(up)    => s"add it to the top of its owner's Life cards${if up then " face-up" else ""}"
  case Destination.Field(_)       => "leave it on the field"

def showCost(c: Cost, self: String): String = c match
  case Cost.RestThis              => s"rest ${lowerFirst(self)}"
  case Cost.RestDon(n)            => donSymbol(n)
  case Cost.DonMinus(n)           => s"DON!! −$n"
  case Cost.TrashFromHand(n, where) => s"trash $n ${showDeckCards(where, plural = n != 1)} from your hand"

def showPermanent(p: Permanent, self: String): String =
  val text = p.effect match
    case PermanentEffect.Power(target, amount) => s"${showPowerChange(target, amount, self)}."
    case PermanentEffect.Gains(target, k)      => s"${showGain(target, k, self)}."
    case PermanentEffect.Cant(target, r)       => s"${showCant(target, r, self)}."
    case PermanentEffect.Cost(target, amount)  => s"${showTarget(target, self)} ${if pluralTarget(target) then "get" else "gets"} ${costChangeWords(amount)}."
    case PermanentEffect.BasePower(target, v)  => s"${showTarget(target, self)}'s base power is $v."
    case PermanentEffect.BaseCost(target, v)   => s"${showTarget(target, self)}'s base cost is $v."
    case PermanentEffect.PowerPerCount(target, count, each, every) => s"${showPowerChange(target, each, self)} ${showCount(count, every)}."
    case PermanentEffect.HandCost(where, amount) =>
      s"The ${showDeckCards(where, plural = true)} in your hand cost ${amount.abs} ${if amount < 0 then "less" else "more"}."
    case PermanentEffect.CounterBonus(where, amount) =>
      s"The ${showDeckCards(where, plural = true)} in your hand get +$amount to their Counter."
    case PermanentEffect.ExtraCounter(where, v) => s"The ${showDeckCards(where, plural = true)} in your hand have a +$v Counter."
    case PermanentEffect.LifeValue(amount)      => s"Your Life value is +$amount."
    case PermanentEffect.Replace(r)             => showReplacement(r, self)
    case PermanentEffect.Negate(target, which)  => s"${negatedWords(which).capitalize} of ${lowerFirst(showTarget(target, self))} are negated."
    case PermanentEffect.ExtraCost(target, t, costs) =>
      s"The ${showTiming(t)} effects of ${lowerFirst(showTarget(target, self))} also cost ${costs.map(showCost(_, "that card")).mkString(" and ")}."
    case PermanentEffect.ExtraCondition(target, t, conditions) =>
      s"The ${showTiming(t)} effects of ${lowerFirst(showTarget(target, self))} only activate if ${conditions.map(showCondition).mkString(" and ")}."
    case PermanentEffect.CostInstead(target, t, costs) =>
      s"The ${showTiming(t)} costs of ${lowerFirst(showTarget(target, self))} may be paid by ${costs.map(showCost(_, "that card")).mkString(" and ")} instead."
  (p.conditions.filter(isBracket).map(showCondition) :+ withIfs(p.conditions, text)).mkString(" ")

// The type line and attributes as printed: "Impel Down/Straw Hat Crew <Slash><Strike>".
// Attributes in declaration order, so the output never depends on Set iteration order.
def showIdentity(c: Card): String =
  val types = c.types.map(_.label).mkString("/")
  val attrs = c.attributes.toList.sortBy(_.ordinal).map(a => s"<${a.label}>").mkString
  List(types, attrs).filter(_.nonEmpty).mkString(" ")

// Every line of text on a card, triggered abilities first
def cardText(c: Card): List[String] =
  val self = s"This ${kindName(c)}"
  c.identityText.map(showIdentityText) ++ c.abilities.map(showAbility(_, self)) ++ c.permanents.map(showPermanent(_, self)) ++
    c.trigger.toList.map(e => s"[Trigger] ${showEffect(e, "This card")}") ++ c.deckRules.map(showDeckRule)

// Identity from text (2-1-3, 2-4-4, 2-5-7), worded as printed cards word it
def showIdentityText(t: IdentityText): String = t match
  case IdentityText.AlsoNamed(n)     => s"Also treat this card's name as [$n] according to the rules."
  case IdentityText.AlsoType(ct)     => s"Also treat this card as having the {${ct.label}} type according to the rules."
  case IdentityText.AlsoAttribute(a) => s"Also treat this card as having the <${a.label}> attribute according to the rules."

// Deck-construction text (5-1-2-4), worded as printed cards word it
def showDeckRule(r: DeckRule): String = r match
  case DeckRule.CopyLimit(None)      => "Under the rules of this game, you may have any number of this card in your deck."
  case DeckRule.CopyLimit(Some(n))   => s"Under the rules of this game, you may have up to $n copies of this card in your deck."
  case DeckRule.CantInclude(where)   => s"Under the rules of this game, your deck can't include ${showDeckCards(where, plural = true)}."

// How card text names the kind of card ("This Character", "Stage")
def kindName(c: Card): String = c match
  case _: Leader    => "Leader"
  case _: Character => "Character"
  case _: Event     => "Event"
  case _: Stage     => "Stage"

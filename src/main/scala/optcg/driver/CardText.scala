package optcg.driver

import optcg.model.*
import optcg.engine.attributesOf

// Card text from ability data, in the style of printed cards:
//   "[DON!! x1] [When Attacking] This Character gains +1000 power during this battle."
// Pure string building. Every enum is matched in full, so a new kind of effect, timing or
// condition is flagged here by the compiler until it has text.

def showCondition(c: Condition): String = c match
  case Condition.DonAtLeast(x) => s"[DON!! x$x]"
  case Condition.YourTurn      => "[Your Turn]"
  case Condition.OpponentsTurn => "[Opponent's Turn]"

def showTiming(t: Timing): String = t match
  case Timing.OnPlay             => "[On Play]"
  case Timing.WhenAttacking      => "[When Attacking]"
  case Timing.OnOpponentsAttack  => "[On Your Opponent's Attack]"
  case Timing.OnBlock            => "[On Block]"
  case Timing.OnKO               => "[On K.O.]"
  case Timing.EndOfYourTurn      => "[End of Your Turn]"
  case Timing.EndOfOpponentsTurn => "[End of Your Opponent's Turn]"

// "your opponent's {Navy} type Characters with a cost of 3 or less"
def showFilter(f: CardFilter, plural: Boolean = true): String =
  val whose = f.side match
    case Side.Yours     => "your "
    case Side.Opponents => "your opponent's "
    case Side.Either    => ""
  val kind =
    if f.kinds == Set(Kind.Leader) then "Leader"
    else if f.kinds == Set(Kind.Character) then (if plural then "Characters" else "Character")
    else if plural then "Leader or Character cards" else "Leader or Character card"
  val before = f.where.collect {
    case Predicate.HasType(t)      => s"{${t.label}} type"
    case Predicate.Named(n)        => s"[$n]"
    case Predicate.HasColor(c)     => c.toString.toLowerCase
    case Predicate.HasAttribute(a) => s"<${a.label}>"
    case Predicate.Rested          => "rested"
    case Predicate.Active          => "active"
  }
  val after = f.where.collect {
    case Predicate.CostAtMost(n)   => s"with a cost of $n or less"
    case Predicate.PowerAtMost(n)  => s"with $n power or less"
    case Predicate.TypeContains(p) => s"with a type including \"$p\""
    case Predicate.NameContains(p) => s"with \"$p\" in their name"
  }
  (List(whose.trim).filter(_.nonEmpty) ++ before ++ List(kind) ++ after).mkString(" ")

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

def showPowerChange(t: Target, amount: Int, self: String): String =
  val plural = t match
    case Target.AllYourCharacters | Target.AllMatching(_) => true
    case Target.Choose(_, count, _)                       => count > 1
    case Target.This | Target.YourLeader                  => false
  val verb = if plural then "gain" else "gains"
  val sign = if amount >= 0 then "+" else ""
  s"${showTarget(t, self)} $verb $sign$amount power"

def showDuration(d: Duration): String = d match
  case Duration.ThisBattle => "during this battle"
  case Duration.ThisTurn   => "during this turn"

def showEffect(e: Effect, self: String): String = e match
  case Effect.Draw(n)                         => s"Draw $n card${if n == 1 then "" else "s"}."
  case Effect.PowerMod(target, amount, until) => s"${showPowerChange(target, amount, self)} ${showDuration(until)}."
  case Effect.All(effects)                    => effects.map(showEffect(_, self)).mkString(" Then, ")
  case Effect.May(inner)                      => s"You may: ${showEffect(inner, self)}"
  case Effect.KO(target)                      => s"K.O. ${lowerFirst(showTarget(target, self))}."
  case Effect.Rest(target)                    => s"Rest ${lowerFirst(showTarget(target, self))}."
  case Effect.ReturnToHand(target)            => s"Return ${lowerFirst(showTarget(target, self))} to the owner's hand."

// For a target in the middle of a sentence: "K.O. up to 1 of ...", "Rest your Leader."
def lowerFirst(s: String): String = if s.isEmpty then s else s.head.toLower.toString + s.tail

def showAbility(a: Ability, self: String): String =
  (a.conditions.map(showCondition) :+ showTiming(a.timing)).mkString(" ") + " " + showEffect(a.effect, self)

def showPermanent(p: Permanent, self: String): String =
  val text = p.effect match
    case PermanentEffect.Power(target, amount) => s"${showPowerChange(target, amount, self)}."
  (p.conditions.map(showCondition) :+ text).mkString(" ")

// The type line and attributes as printed: "Impel Down/Straw Hat Crew <Slash><Strike>".
// Attributes in declaration order, so the output never depends on Set iteration order.
def showIdentity(c: Card): String =
  val types = c.types.map(_.label).mkString("/")
  val attrs = attributesOf(c).toList.sortBy(_.ordinal).map(a => s"<${a.label}>").mkString
  List(types, attrs).filter(_.nonEmpty).mkString(" ")

// Every line of text on a card, triggered abilities first
def cardText(c: Card): List[String] = c match
  case ch: Character => ch.abilities.map(showAbility(_, "This Character")) ++ ch.permanents.map(showPermanent(_, "This Character"))
  case l: Leader     => l.abilities.map(showAbility(_, "This Leader")) ++ l.permanents.map(showPermanent(_, "This Leader"))
  case _             => Nil

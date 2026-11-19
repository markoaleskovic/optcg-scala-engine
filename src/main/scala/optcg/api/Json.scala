package optcg.api

import optcg.model.*
import optcg.engine.*
import com.github.plokhotnyuk.jsoniter_scala.core.*
import com.github.plokhotnyuk.jsoniter_scala.macros.*

// JSON for everything that crosses the API (Phase 7). The codecs are derived from the model's own
// types by jsoniter-scala, so the wire format follows the model: there's no second copy of the types.
// The shape:
//   - a case with fields is an object with a "type": {"type":"Attack","attacker":"leader","target":"char:c3"}
//   - an enum whose cases are all plain is a string: "P1", "Main", "Red"
//   - a CardRef is a string: "leader", "char:c3", "stage:c7" (also as an object key)
//   - a card is its card number, except in the Cards reply, which has every card in full
//   - every field is written, defaults and None (null) included: other languages don't know the defaults
// Nothing here is an engine rule; it's only the outside form of the types.

// An enum whose cases are all plain, as its case name. Also a key codec, for maps keyed by it.
final class PlainEnum[E <: scala.reflect.Enum](values: Array[E]) extends JsonValueCodec[E], JsonKeyCodec[E]:
  private val byName: Map[String, E] = values.map(e => e.productPrefix -> e).toMap
  private def named(name: String, in: JsonReader): E = byName.getOrElse(name, in.decodeError(s"unknown value $name"))
  def encodeValue(e: E, out: JsonWriter): Unit = out.writeVal(e.productPrefix)
  def decodeValue(in: JsonReader, default: E): E = named(in.readString(null), in)
  def encodeKey(e: E, out: JsonWriter): Unit = out.writeKey(e.productPrefix)
  def decodeKey(in: JsonReader): E = named(in.readKeyAsString(), in)
  def nullValue: E = null.asInstanceOf[E]

given PlainEnum[PlayerId]    = PlainEnum(PlayerId.values)
given PlainEnum[Phase]       = PlainEnum(Phase.values)
given PlainEnum[Color]       = PlainEnum(Color.values)
given PlainEnum[Keyword]     = PlainEnum(Keyword.values)
given PlainEnum[Attribute]   = PlainEnum(Attribute.values)
given PlainEnum[CardType]    = PlainEnum(CardType.values)
given PlainEnum[Timing]      = PlainEnum(Timing.values)
given PlainEnum[Zone]        = PlainEnum(Zone.values)
given PlainEnum[Placement]   = PlainEnum(Placement.values)
given PlainEnum[KOCause]     = PlainEnum(KOCause.values)
given PlainEnum[Moment]      = PlainEnum(Moment.values)
given PlainEnum[Side]        = PlainEnum(Side.values)
given PlainEnum[Kind]        = PlainEnum(Kind.values)
given PlainEnum[Category]    = PlainEnum(Category.values)
given PlainEnum[Duration]    = PlainEnum(Duration.values)
given PlainEnum[Restriction] = PlainEnum(Restriction.values)
given PlainEnum[BattleStep]  = PlainEnum(BattleStep.values)

// "leader", "char:c3", "stage:c7": one form for values and map keys (JSON keys must be strings)
object CardRefCodec extends JsonValueCodec[CardRef], JsonKeyCodec[CardRef]:
  def text(r: CardRef): String = r match
    case CardRef.Leader    => "leader"
    case CardRef.Char(id)  => "char:" + id.text
    case CardRef.Stage(id) => "stage:" + id.text
  def parse(s: String, in: JsonReader): CardRef = s match
    case "leader"                     => CardRef.Leader
    case s if s.startsWith("char:")   => CardRef.Char(InstanceId(s.drop(5)))
    case s if s.startsWith("stage:")  => CardRef.Stage(InstanceId(s.drop(6)))
    case other                        => in.decodeError(s"not a card reference: $other")
  def encodeValue(r: CardRef, out: JsonWriter): Unit = out.writeVal(text(r))
  def decodeValue(in: JsonReader, default: CardRef): CardRef = parse(in.readString(null), in)
  def encodeKey(r: CardRef, out: JsonWriter): Unit = out.writeKey(text(r))
  def decodeKey(in: JsonReader): CardRef = parse(in.readKeyAsString(), in)
  def nullValue: CardRef = null

given CardRefCodec.type = CardRefCodec

// What a client sends: an Action never nests, so recursive types stay off, and a client can't
// send input deep enough to overflow the stack. An unknown field is an error, not skipped, so a
// misspelled field name doesn't go unnoticed. (A case without fields, like EndTurn, ignores what
// follows its "type": jsoniter skips it without recursion, however deep.)
given actionCodec: JsonValueCodec[Action] = JsonCodecMaker.make(
  CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withTransientNone(false).withSkipUnexpectedFields(false))

// A request line. Like an Action: nothing nests, and an unknown field is an error.
given requestCodec: JsonValueCodec[Request] = JsonCodecMaker.make(
  CodecMakerConfig.withTransientDefault(false).withTransientEmpty(false).withTransientNone(false).withSkipUnexpectedFields(false))

// The full card definitions, for the Cards reply: abilities, effects and all. Effects nest, so
// recursive types are on (the engine writes these; clients never send them).
case class Definitions(cards: List[Card])

object Definitions:
  private val full: JsonValueCodec[List[Card]] = JsonCodecMaker.make(
    CodecMakerConfig.withAllowRecursiveTypes(true).withTransientDefault(false).withTransientEmpty(false).withTransientNone(false))
  given JsonValueCodec[Definitions] with
    def encodeValue(d: Definitions, out: JsonWriter): Unit = full.encodeValue(d.cards, out)
    def decodeValue(in: JsonReader, default: Definitions): Definitions = Definitions(full.decodeValue(in, Nil))
    def nullValue: Definitions = null

// The codecs for a game: cards as their number, read back through `cards` (a catalog's lookup).
final class GameJson(cards: String => Option[Card]):

  // A card as its number. `C` is the kind the field holds (InPlay[Leader] holds a Leader).
  private final class ByNumber[C <: Card](kind: String)(using ct: scala.reflect.ClassTag[C]) extends JsonValueCodec[C]:
    def encodeValue(c: C, out: JsonWriter): Unit = out.writeVal(c.id)
    def decodeValue(in: JsonReader, default: C): C =
      val number = in.readString(null)
      cards(number) match
        case Some(ct(c)) => c
        case Some(_)     => in.decodeError(s"$number isn't a $kind")
        case None        => in.decodeError(s"unknown card $number")
    def nullValue: C = null.asInstanceOf[C]

  given JsonValueCodec[Card]      = ByNumber[Card]("card")
  given JsonValueCodec[Leader]    = ByNumber[Leader]("Leader")
  given JsonValueCodec[Character] = ByNumber[Character]("Character")
  given JsonValueCodec[Stage]     = ByNumber[Stage]("Stage")
  given JsonValueCodec[optcg.model.Event] = ByNumber[optcg.model.Event]("Event")

  // Effects in questions, modifiers and triggers: TargetedEffect is a union of Effect cases, which
  // jsoniter can't derive, so it goes through the Effect codec
  given effectCodec: JsonValueCodec[Effect] = JsonCodecMaker.make(
    CodecMakerConfig.withAllowRecursiveTypes(true).withTransientDefault(false).withTransientEmpty(false).withTransientNone(false))
  given JsonValueCodec[TargetedEffect] with
    def encodeValue(e: TargetedEffect, out: JsonWriter): Unit = effectCodec.encodeValue(e, out)
    def decodeValue(in: JsonReader, default: TargetedEffect): TargetedEffect = effectCodec.decodeValue(in, null) match
      case t: TargetedEffect => t
      case other             => in.decodeError(s"not an effect with a target: $other")
    def nullValue: TargetedEffect = null.asInstanceOf[TargetedEffect]

  given viewCodec: JsonValueCodec[PlayerView] = JsonCodecMaker.make(
    CodecMakerConfig.withAllowRecursiveTypes(true).withTransientDefault(false).withTransientEmpty(false).withTransientNone(false))
  given eventCodec: JsonValueCodec[GameEvent] = JsonCodecMaker.make(
    CodecMakerConfig.withAllowRecursiveTypes(true).withTransientDefault(false).withTransientEmpty(false).withTransientNone(false))
  given errorCodec: JsonValueCodec[GameError] = JsonCodecMaker.make(
    CodecMakerConfig.withAllowRecursiveTypes(true).withTransientDefault(false).withTransientEmpty(false).withTransientNone(false))
  given replyCodec: JsonValueCodec[Reply] = JsonCodecMaker.make(
    CodecMakerConfig.withAllowRecursiveTypes(true).withTransientDefault(false).withTransientEmpty(false).withTransientNone(false))

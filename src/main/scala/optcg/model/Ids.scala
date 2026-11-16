package optcg.model

import scala.deriving.Mirror
import scala.compiletime.{erasedValue, summonFrom}

// The instance ids in a value. A card gets a new id each time it enters play (3-1-6), so two rounds of
// an infinite loop are the same game with different ids. To compare states the way 11-1-1-2 does
// ("exactly the same state"), the engine lists a state's ids in order and renames them by where they
// first appear (engine/Loops.scala).
//
// An instance id is an `InstanceId`, a type of its own, so that type is the one place ids live. Every
// other type is handled from its shape (`derived`): a case class by its fields, an enum by its cases.
// So a new field or case is covered without writing anything here.
trait Ids[A]:
  def ids(a: A): List[InstanceId]                // in order of appearance, repeats included
  def rename(a: A, to: InstanceId => InstanceId): A

object Ids:
  // The instance for any type: a given if there is one, otherwise derived from its shape
  inline def of[A]: Ids[A] = partOf[A]

  // A value with no instance id in it
  def none[A]: Ids[A] = new Ids[A]:
    def ids(a: A): List[InstanceId]                = Nil
    def rename(a: A, to: InstanceId => InstanceId): A = a

  // --- The one place ids live ---

  given Ids[InstanceId] with
    def ids(id: InstanceId): List[InstanceId]                           = List(id)
    def rename(id: InstanceId, to: InstanceId => InstanceId): InstanceId = to(id)

  // --- Values that hold none ---

  given Ids[String]   = none // a card number or a name, never an instance id (that's an InstanceId)
  given Ids[Int]      = none
  given Ids[Long]     = none
  given Ids[Boolean]  = none
  given Ids[PlayerId] = none
  // Card data and card text: printed text never names a card in play. Skipping it keeps this fast,
  // and stops the derivation at types that contain themselves (Predicate.Not).
  given Ids[Card]      = none
  given Ids[Leader]    = none
  given Ids[Character] = none
  given Ids[Event]     = none
  given Ids[Stage]     = none
  given Ids[Ability]   = none
  given Ids[Target]    = none
  given Ids[CardFilter] = none
  given Ids[Predicate] = none
  given Ids[Condition] = none
  given Ids[Cost]      = none

  // --- Containers ---

  // (inline, so an element type without a given of its own is derived, like a field: partOf)
  inline given [A]: Ids[List[A]] = listOf(partOf[A])
  def listOf[A](a: Ids[A]): Ids[List[A]] = new Ids[List[A]]:
    def ids(xs: List[A]): List[InstanceId]                     = xs.flatMap(a.ids)
    def rename(xs: List[A], to: InstanceId => InstanceId): List[A] = xs.map(a.rename(_, to))

  inline given [A]: Ids[Option[A]] = optionOf(partOf[A])
  def optionOf[A](a: Ids[A]): Ids[Option[A]] = new Ids[Option[A]]:
    def ids(x: Option[A]): List[InstanceId]                       = x.toList.flatMap(a.ids)
    def rename(x: Option[A], to: InstanceId => InstanceId): Option[A] = x.map(a.rename(_, to))

  // A Set has no order, so its ids don't decide the names (they'd depend on hashing); they're renamed
  // with the rest. An id that appears only there belongs to a card no longer in play.
  inline given [A]: Ids[Set[A]] = setOf(partOf[A])
  def setOf[A](a: Ids[A]): Ids[Set[A]] = new Ids[Set[A]]:
    def ids(xs: Set[A]): List[InstanceId]                    = Nil
    def rename(xs: Set[A], to: InstanceId => InstanceId): Set[A] = xs.map(a.rename(_, to))

  // The players, always in the same order
  inline given [V]: Ids[Map[PlayerId, V]] = playersOf(partOf[V])
  def playersOf[V](v: Ids[V]): Ids[Map[PlayerId, V]] = new Ids[Map[PlayerId, V]]:
    def ids(m: Map[PlayerId, V]): List[InstanceId] = PlayerId.values.toList.flatMap(p => m.get(p).toList.flatMap(v.ids))
    def rename(m: Map[PlayerId, V], to: InstanceId => InstanceId): Map[PlayerId, V] = m.map((p, x) => p -> v.rename(x, to))

  // --- Recursive types: one instance each, which their own cases refer back to ---

  given effectIds: Ids[Effect] = derived
  // a union of Effect cases (ChooseTargets holds one): the same as Effect
  given Ids[TargetedEffect] = effectIds.asInstanceOf[Ids[TargetedEffect]]
  given stateIds: Ids[GameState] = derived

  // --- Derivation from a type's shape ---

  // `Mirror` is the compiler's description of a case class (its field types) or an enum (its case types).
  // The instances for the parts are found once, lazily, so a type can contain itself (Effect.All).
  inline def derived[A](using m: Mirror.Of[A]): Ids[A] =
    lazy val parts = partsOf[m.MirroredElemTypes]
    inline m match
      case s: Mirror.SumOf[A]     => ofCases(s, parts)
      case p: Mirror.ProductOf[A] => ofFields(p, parts)

  // An instance for each type in the tuple: a given if there is one, otherwise derived from its shape
  inline def partsOf[T <: Tuple]: List[Ids[Any]] = inline erasedValue[T] match
    case _: EmptyTuple => Nil
    case _: (t *: ts)  => partOf[t].asInstanceOf[Ids[Any]] :: partsOf[ts]

  inline def partOf[T]: Ids[T] = summonFrom {
    case i: Ids[T]       => i
    case m: Mirror.Of[T] => derived[T](using m)
  }

  // an enum or sealed trait: the instance of the value's case
  def ofCases[A](s: Mirror.SumOf[A], parts: => List[Ids[Any]]): Ids[A] = new Ids[A]:
    def ids(a: A): List[InstanceId]                = parts(s.ordinal(a)).ids(a)
    def rename(a: A, to: InstanceId => InstanceId): A = parts(s.ordinal(a)).rename(a, to).asInstanceOf[A]

  // a case class: its fields in order; renamed, it's rebuilt from the renamed fields
  def ofFields[A](p: Mirror.ProductOf[A], parts: => List[Ids[Any]]): Ids[A] = new Ids[A]:
    def fields(a: A): Iterator[(Any, Ids[Any])] = a.asInstanceOf[Product].productIterator.zip(parts)
    def ids(a: A): List[InstanceId] = fields(a).flatMap((x, i) => i.ids(x)).toList
    def rename(a: A, to: InstanceId => InstanceId): A =
      if parts.isEmpty then a // a case without fields (Timing.OnPlay): itself
      else p.fromProduct(Tuple.fromArray(fields(a).map((x, i) => i.rename(x, to)).toArray))

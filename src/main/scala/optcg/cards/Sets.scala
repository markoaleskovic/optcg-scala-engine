package optcg.cards

// The sets the catalog is built from. Adding a set is one line here.
object Sets:
  val all: List[CardSet] = List(ExampleSet.set)

  def catalog: Either[List[CatalogError], Catalog] = Catalog.from(all)

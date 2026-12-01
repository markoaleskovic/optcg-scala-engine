package optcg.docs

import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*

// The rule list (Rules.scala), the notes it feeds (NOTES.md, local only: skipped in a clone) and the README's
// markup. Run from the project root (scala-cli test .).
class RulesTest extends munit.FunSuite:

  // Every rule number cited in code, tests or comments under src/: "7-1-4-1-1-3", not "2026-11-10",
  // and not the end of a card number ("OP12-061") or of "[A-Z0-9]": a citation never follows a letter.
  // The optcg.docs package itself (this list, its generator and this test) isn't a citation.
  val cited: Map[String, List[String]] =
    val number = """(?<![\w\-.])(\d{1,2}(?:-\d+)+)(?![\d-])""".r
    val files = Files.walk(Path.of("src")).iterator.asScala
      .filter(f => f.toString.endsWith(".scala") && !f.toString.contains("/optcg/docs/")).toList
    files.flatMap(f => number.findAllMatchIn(Files.readString(f)).map(m => m.group(1) -> f.getFileName.toString))
      .groupMap(_._1)(_._2).view.mapValues(_.distinct.sorted).toMap

  test("every rule number cited in src/ has a row in the rule list"):
    val missing = cited.keys.filterNot(n => rules.exists(_.covers(n))).toList.sortBy(RuleNumber(_))(RuleNumber.order)
    assert(missing.isEmpty, missing.map(n => s"$n (cited in ${cited(n).mkString(", ")})").mkString("no row for: ", "; ", ""))

  test("every numbered rule of the rulebook has a row: the rule list is exhaustive"):
    val missing = ruleBook.filterNot(n => rules.exists(_.covers(n)))
    assert(missing.isEmpty, missing.mkString(s"rules of v$ruleBookVersion with no row: ", ", ", ""))

  test("every number in a row is a rule of the rulebook, and no rule has two rows"):
    val named = rules.flatMap(_.numbers.split(", ").toList.flatMap(_.split(" to ")))
    assertEquals(named.filterNot(ruleBook.contains), Nil)
    val twice = ruleBook.filter(n => rules.count(_.covers(n)) > 1)
    assert(twice.isEmpty, twice.map(n => s"$n in ${rules.filter(_.covers(n)).map(_.numbers).mkString(" and ")}").mkString("; "))

  test("the notes' rule tables are up to date (run: scala-cli run . --main-class optcg.docs.regenTables)"):
    assume(Files.exists(notesPath), s"no $notesPath here")
    val notes = Files.readString(notesPath)
    assertEquals(regenerate(notes), Right(notes))

  test("rows are well-formed: rule numbers, a chapter title, no '|' that would break a table"):
    for r <- rules do
      val parts = r.numbers.split(", ").toList.flatMap(_.split(" to "))
      assert(parts.forall(_.matches("""\d{1,2}(-\d+)*""")), s"bad rule number in ${r.numbers}")
      assert(chapters.contains(r.chapter), s"no chapter title for ${r.numbers}")
      assert(!List(r.numbers, r.says, r.means, r.how).exists(_.contains("|")), s"'|' in ${r.numbers}")
      assert(r.phases.nonEmpty, s"no phase for ${r.numbers}")
      // a rule with nothing to implement is only in "All rules", never in a phase's table
      assert((r.status == Status.NoCode) == (r.phases == Seq(Phase.Definitions)), s"NoCode goes with Definitions: ${r.numbers}")

  test("a row covers its listed numbers and everything inside an \"a to b\" range, nothing else"):
    val row = Rule("3-8, 3-8-3 to 3-8-5-1", "", "", Status.Done, "", Phase.P4f)
    assert(List("3-8", "3-8-3", "3-8-4", "3-8-5", "3-8-5-1").forall(row.covers))
    assert(!List("3-8-1", "3-8-5-2", "3-9", "3-8-6").exists(row.covers))

  // A preview reads <Strike> as an HTML tag that strikes out the rest of the page, and a pair of
  // single ~ as strikethrough: attribute text goes in backticks, sizes are written "about N"
  test("the README and the notes have no raw <Tag> text or single ~ outside code"):
    val problems = List(Path.of("README.md"), notesPath).filter(Files.exists(_)).flatMap(markupProblems)
    assert(problems.isEmpty, problems.mkString("; "))

  private def markupProblems(file: Path): List[String] =
    var inCode = false
    Files.readString(file).linesIterator.zipWithIndex.flatMap { (line, i) =>
      if line.trim.startsWith("```") then { inCode = !inCode; Nil }
      else if inCode then Nil
      else
        val bare = line.replaceAll("`[^`]*`", "")
        ("""<[A-Za-z/][^>]*>|(?<!~)~(?!~)""".r).findAllIn(bare).map(m => s"$file line ${i + 1}: $m").toList
    }.toList

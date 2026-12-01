package optcg.docs

import java.nio.file.{Files, Path}

// The development notes: local only (gitignored), so a clone of the repo doesn't have them
val notesPath: Path = Path.of("NOTES.md")

// Rewrites every rule table in NOTES.md from `rules` (Rules.scala):
// - each per-phase table (the table right after its Phase.heading line)
// - the mark counts and the chapter tables of "All rules" (from "### Chapter 1: " to the end)
// The rest of the notes is untouched, and running it twice changes nothing.
//   scala-cli run . --main-class optcg.docs.regenTables
@main def regenTables(): Unit =
  if !Files.exists(notesPath) then println(s"no $notesPath here: nothing to regenerate")
  else
    val notes = Files.readString(notesPath)
    regenerate(notes) match
      case Left(problem)  => println(s"$notesPath not changed: $problem")
      case Right(updated) =>
        Files.writeString(notesPath, updated)
        println(s"${rules.size} rules; $notesPath tables ${if updated == notes then "already up to date" else "regenerated"}")

// The notes with their rule tables rebuilt, or why it can't be (a heading the tables hang off is missing)
def regenerate(notes: String): Either[String, String] =
  val headings = Phase.values.toList.flatMap(p => p.heading.map(_ -> p))
  val withPhaseTables = headings.foldLeft[Either[String, String]](Right(notes)) {
    case (Right(text), (heading, phase)) => replaceTableAfter(text, heading + "\n\n", phaseTable(phase))
    case (problem, _)                    => problem
  }
  for
    text   <- withPhaseTables
    counts <- replaceBetween(text, "| Mark | Meaning | Rows |", "\n\nTests name the rule", markCounts)
    start  <- Option(counts.indexOf("### Chapter 1: ")).filter(_ >= 0).toRight("no \"### Chapter 1: \" heading")
  yield counts.take(start) + chapterTables

private def cell(text: String): String = if text.isEmpty then "—" else text

def phaseTable(phase: Phase): String =
  val rows = rules.filter(_.phases.contains(phase)).map(r => s"| ${r.numbers} | ${r.says} | ${cell(r.means)} |")
  ("| Rule | Says | What it means for the engine |" :: "|---|---|---|" :: rows).mkString("\n")

def markCounts: String =
  def count(s: Status) = rules.count(_.status == s)
  List(
    "| Mark | Meaning | Rows |", "|---|---|---:|",
    s"| ${Status.Done.mark} | implemented | ${count(Status.Done)} |",
    s"| ${Status.Partial.mark} | partly implemented or simplified (the cell says what's missing) | ${count(Status.Partial)} |",
    s"| ${Status.Planned.mark} | planned (the cell says when) | ${count(Status.Planned)} |",
    s"| ${Status.NotPlanned.mark} | not implemented and not planned yet | ${count(Status.NotPlanned)} |",
    s"| ${Status.NoCode.mark} | nothing to implement: a heading, a definition, or something that doesn't affect play | ${count(Status.NoCode)} |"
  ).mkString("\n")

def chapterTables: String =
  rules.groupBy(_.chapter).toList.sortBy(_._1).map { (chapter, rows) =>
    (s"### Chapter $chapter: ${chapters(chapter)}" :: "" ::
      "| Rule | Says | What it means for the engine | Implemented? |" :: "|---|---|---|---|" ::
      rows.map(r => s"| ${r.numbers} | ${r.says} | ${cell(r.means)} | ${r.status.mark} ${r.how} |")).mkString("\n")
  }.mkString("", "\n\n", "\n")

// Replace the table (consecutive lines starting with "|") right after `marker`
private def replaceTableAfter(text: String, marker: String, table: String): Either[String, String] =
  val at = text.indexOf(marker)
  if at < 0 || text.indexOf(marker, at + 1) >= 0 then Left(s"heading not found exactly once: ${marker.trim}")
  else
    val start = at + marker.length
    val oldTable = text.drop(start).linesIterator.takeWhile(_.startsWith("|")).mkString("\n")
    Right(text.take(start) + table + text.drop(start + oldTable.length))

// Replace from `from` (included) up to `until` (kept)
private def replaceBetween(text: String, from: String, until: String, replacement: String): Either[String, String] =
  val i = text.indexOf(from)
  val j = if i < 0 then -1 else text.indexOf(until, i)
  if i < 0 || j < 0 then Left(s"\"$from\" ... \"$until\" not found")
  else Right(text.take(i) + replacement + text.drop(j))

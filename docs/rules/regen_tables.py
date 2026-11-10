"""Regenerate every rule table in README.md from rules_data.py.

Run from the repository root:  python3 docs/rules/regen_tables.py
It rewrites, in place: the per-phase rule tables (vanilla, 4a, 4b, card identity, 4c, 4d, 4e, 4f),
the mark counts and the chapter tables of the "All rules" section at the end of the README.
Everything else in the README is left as it is. Running it twice changes nothing.
"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from rules_data import CHAPTERS, R  # noqa: E402

README = "README.md"
ICON = {"done": "✅", "partial": "⚠️", "4f": "⏳ 4f", "no": "❌"}

# The line just before each per-phase table, and the phase tag its rows carry
PHASE_TABLES = {
    "### Rules in the vanilla game (Phases 0–3 and the fixes)\n\n": "vanilla",
    "**Rules in 4a:**\n\n": "4a",
    "**Rules in 4b:**\n\n": "4b",
    "**Rules for card identity:**\n\n": "identity",
    "**Rules in 4c:**\n\n": "4c",
    "**Rules in 4d:**\n\n": "4d",
    "**Rules in 4e:**\n\n": "4e",
    "**Rules that shape 4f** (v1.2.1):\n\n": "4f",
}


def cell(text):
    return text if text else "—"


def phase_table(phase):
    lines = ["| Rule | Says | What it means for the engine |", "|---|---|---|"]
    lines += [f"| {r[0]} | {r[1]} | {cell(r[2])} |" for r in R if phase in r[5]]
    return "\n".join(lines)


def chapter_tables():
    by_chapter = {}
    for r in R:
        by_chapter.setdefault(r[0].split("-")[0], []).append(r)
    out = []
    for ch in sorted(by_chapter, key=int):
        out += [f"### Chapter {ch}: {CHAPTERS[ch]}", "",
                "| Rule | Says | What it means for the engine | Implemented? |", "|---|---|---|---|"]
        out += [f"| {r[0]} | {r[1]} | {cell(r[2])} | {ICON[r[3]]} {r[4]} |" for r in by_chapter[ch]]
        out.append("")
    return "\n".join(out).rstrip("\n") + "\n"


def mark_counts():
    n = {k: sum(1 for r in R if r[3] == k) for k in ICON}
    return "\n".join([
        "| Mark | Meaning | Rows |", "|---|---|---:|",
        f"| ✅ | implemented | {n['done']} |",
        f"| ⚠️ | partly implemented or simplified (the cell says what's missing) | {n['partial']} |",
        f"| ⏳ 4f | planned for 4f (the cell says which step) | {n['4f']} |",
        f"| ❌ | not implemented and not planned yet | {n['no']} |",
    ])


def check():
    statuses = {r[3] for r in R} - set(ICON)
    assert not statuses, f"unknown status: {statuses}"
    tags = {p for r in R for p in r[5]} - set(PHASE_TABLES.values()) - {"deck", "gap"}
    assert not tags, f"unknown phase tag: {tags}"
    for r in R:
        for text in r[:5]:
            assert "|" not in text, f"'|' breaks the table: {r[0]}"


def main():
    check()
    s = open(README, encoding="utf-8").read()
    for marker, phase in PHASE_TABLES.items():
        assert s.count(marker) == 1, f"marker not found once: {marker!r}"
        i = s.index(marker) + len(marker)
        lines = s[i:].split("\n")
        k = 0
        while k < len(lines) and lines[k].startswith("|"):
            k += 1
        s = s[:i] + phase_table(phase) + s[i + len("\n".join(lines[:k])):]
    i = s.index("| Mark | Meaning | Rows |")
    j = s.index("\n\nTests name the rule", i)
    s = s[:i] + mark_counts() + s[j:]
    s = s[:s.index("### Chapter 1: ")] + chapter_tables()
    open(README, "w", encoding="utf-8").write(s)
    print(f"{len(R)} rules; tables regenerated")


if __name__ == "__main__":
    main()

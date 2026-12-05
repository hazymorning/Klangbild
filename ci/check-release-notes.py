#!/usr/bin/env python3
"""Checks release notes: their parts, how long each point is and words that don't belong.

    python3 ci/check-release-notes.py docs/releases/v2026.12.0.md [...]

Prints every problem with its line and exits with 1 if there is one. CI runs it on the notes of
every release before building it.
"""
import os
import re
import sys

PARTS = ["New", "Better", "Gone", "Bug fixes"]

# The most words in a point. One under New also names the feature and says if it has to be set up.
WORDS = 20
NEW_WORDS = 30
SENTENCES = 2

# What a point does without, as a pattern and what's wrong with its match.
UNWANTED = [
    (r"[\u2013\u2014]| - ", 'A dash ("{}") stands where a comma or period belongs.'),
    (r"!", "An exclamation point doesn't belong in release notes."),
    (r"[\u2600-\u27bf\ufe0f\U0001f000-\U0001faff]", 'An emoji ("{}") doesn\'t belong here.'),
    (r"[:;](?=\s|$)", "A colon or semicolon stands where a period or comma would do."),
    (r"`", "Code doesn't belong in release notes."),
    (r"\byou(rs?)?\b", 'Release notes don\'t speak to the reader ("{}").'),
    (r"(?-i:\bBefore,)|\bpreviously\b", '"{}" tells how it used to be. Say what\'s different now.'),
    (
        r"\b(\d+ ?(px|dp|sp|ms)|pixels?|padding|margins?|spac(ing|ed)|centered|align(ed|ment)|"
        r"fonts?)\b",
        '"{}" is a design detail. Sum those up, like "The setup screen got a few design '
        'improvements."',
    ),
    (
        r"\b(api|cach(e[ds]?|ing)|threads?|render(s|ed|ing)?|json|dependenc(y|ies)|gradle|kotlin|"
        r"r8|sdk)\b",
        '"{}" is about how the app works inside, which no one using it sees.',
    ),
    (
        r"\b(seamless(ly)?|robust|enhance(d|s|ments?)?|leverag(e[ds]?|ing)|streamlin(e[ds]?|ing)|"
        r"ensur(e[ds]?|ing)|experience|overall|various|numerous|significantly|greatly|"
        r"dramatically|vastly|noticeably|properly|correctly|as (expected|intended)|issues?|bugs?|"
        r"fix(e[ds])?|additionally|furthermore|moreover|in order to|under the hood|for good|"
        r"this (release|update|version))\b",
        '"{}" is filler or marketing. Say plainly what changed.',
    ),
    (r"\b(e\.g|i\.e|etc)\.", '"{}" is an abbreviation. Plain words read better.'),
]


def point_problems(text, new):
    """What's wrong with a point's [text], [new] when it stands under New."""
    if new and not re.match(r"\*\*[^*.:]+\*\* [a-z]", text):
        yield (
            "A point under New starts with the feature's name in bold and goes on in the same "
            'sentence, like "**Artist info** shows a few sentences about the artist next to the '
            'cover."'
        )
    if not new and "**" in text:
        yield "Only a feature's name under New is bold."
    words = len(text.replace("**", "").split())
    most = NEW_WORDS if new else WORDS
    if words > most:
        yield (
            f"The point has {words} words, more than {most}. Keep what someone using the app "
            "notices and leave out the rest."
        )
    sentences = len(re.findall(r"[.?!](?=\s|$)", text))
    if sentences > SENTENCES:
        yield f"The point has {sentences} sentences. One is usually enough, two at most."
    if not text.endswith("."):
        yield "The point doesn't end with a period."
    for pattern, problem in UNWANTED:
        match = re.search(pattern, text, re.IGNORECASE)
        if match:
            yield problem.format(match.group(0).strip())


def problems(lines):
    """What's wrong with release notes, as (line number, problem)."""
    found = []
    parts = []  # [line number, part, points] for every part so far
    for number, line in enumerate(lines, 1):
        if not line.strip():
            continue
        if line.startswith("### "):
            part = line[4:].strip()
            if part not in PARTS:
                found.append((number, f'"### {part}" isn\'t a part. They are New, Better, Gone '
                                      'and Bug fixes.'))
            elif any(PARTS.index(part) <= PARTS.index(p) for _, p, _ in parts if p in PARTS):
                found.append((number, f'"### {part}" is out of order or twice. The parts go New, '
                                      'Better, Gone, Bug fixes.'))
            parts.append([number, part, 0])
        elif line.startswith("- ") and parts:
            parts[-1][2] += 1
            new = parts[-1][1] == "New"
            found += [(number, problem) for problem in point_problems(line[2:].strip(), new)]
        else:
            found.append((number, 'The line is neither a part like "### New" nor a point under '
                                  'one, on one line after "- ".'))
    found += [(number, f'"### {part}" has no points.') for number, part, points in parts
              if not points]
    if not parts:
        found.append((1, "There are no parts or points."))
    return sorted(found, key=lambda problem: problem[0])


def main(paths):
    annotate = os.environ.get("GITHUB_ACTIONS") == "true"
    failed = False
    for path in paths:
        try:
            with open(path, encoding="utf-8") as f:
                found = problems(f.read().splitlines())
        except FileNotFoundError:
            found = [(1, "The file is missing.")]
        for line, problem in found:
            failed = True
            print(f"::error file={path},line={line}::{problem}" if annotate
                  else f"{path}:{line}: {problem}")
    return 1 if failed else 0


if __name__ == "__main__":
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    sys.exit(main(sys.argv[1:]))

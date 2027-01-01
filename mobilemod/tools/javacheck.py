#!/usr/bin/env python3
"""Fast local gate for the mobile Java sources: undeclared-symbol scan.

There is no JDK reachable from this sandbox, and CI takes ~7 minutes to tell you
that `nowMs` was used after its declaration line was dropped by a patch. This
flags that one class of javac error textually: identifiers *used as values* that
are declared nowhere in the file.

It is deliberately narrow — qualified member access (`foo.bar`) needs the real
type graph, inherited framework methods are unknowable here, and short locals are
regex-prone. Treat a FAIL as "go look", and an OK as no guarantee.

usage: python3 mobilemod/tools/javacheck.py mobilemod/java/com/sbramod/*.java
exit 0 = clean, 1 = something to look at.
"""
import re
import sys

KEYWORDS = set("""
abstract assert boolean break byte case catch char class const continue default do double else
enum extends final finally float for goto if implements import instanceof int interface long native
new package private protected public return short static strictfp super switch synchronized this throw
throws transient try void volatile while true false null var record sealed permits yield
""".split())

PRIMITIVES = {"boolean", "byte", "short", "char", "int", "long", "float", "double", "var", "void"}


def strip_noise(src: str) -> str:
    src = re.sub(r"^\s*(?:package|import)[\w\.\* ]+;$", "", src, flags=re.M)
    src = re.sub(r"//[^\n]*", "", src)
    src = re.sub(r"/\*.*?\*/", "", src, flags=re.S)
    src = re.sub(r'"(?:\\.|[^"\\])*"', '""', src)
    src = re.sub(r"'(?:\\.|[^'\\])*'", "''", src)
    return src


def declared_names(src: str) -> set:
    names = set()
    # "<Type> name" / "<Type> a, b" / "<Type> name = ..."
    for m in re.finditer(r"(?:^|[{;(),\s])([\w\.]+(?:<[^<>]*>)?(?:\[\])?)\s+(\w+)((?:\s*,\s*\w+)*)\s*(=|;|,|\))", src, re.M):
        t = m.group(1)
        if not (t[0].isupper() or "." in t or t in PRIMITIVES or t.endswith("[]")):
            continue  # "foo bar" where foo is a call, not a type ("." = java.util.List<X> y)
        for n in [m.group(2)] + [x.strip() for x in m.group(3).split(",") if x.strip()]:
            if n not in KEYWORDS:
                names.add(n)
    # parameters
    for m in re.finditer(r"(\w+)\s*\(([^()]*)\)\s*\{", src):
        for part in m.group(2).split(","):
            part = part.strip().replace("final ", "")
            if part:
                names.add(part.split()[-1])
    # for-each / classic for / catch / single-arg lambda
    for m in re.finditer(r"for\s*\(([^)]*)\)", src):
        parts = m.group(1).split()
        if len(parts) >= 2:
            names.add(parts[1].strip(":"))
    for m in re.finditer(r"catch\s*\(\s*[\w\.]+\s+(\w+)", src):
        names.add(m.group(1))
    for m in re.finditer(r"\(([^()]*)\)\s*->", src):
        for part in m.group(1).split(","):
            if part.strip():
                names.add(part.strip().split()[-1])
    for m in re.finditer(r"(?<![.\w])(\w+)\s*->", src):
        names.add(m.group(1))
    return names


def used_names(src: str) -> list:
    out = []
    for m in re.finditer(r"(?<![.\w>])([a-z]\w*)", src):
        rest = src[m.end():m.end() + 40].lstrip()
        if rest.startswith("(") or src[m.end():m.end() + 1] == ".":
            continue  # a call (may be inherited) or a member access
        if len(m.group(1)) <= 3:
            continue  # i, x, cx, dp ... too regex-prone to be worth the noise
        if src[m.end():].lstrip().startswith(":"):
            continue  # label
        out.append((m.start(), m.group(1)))
    return out


def structural_problems(path: str, src: str) -> list:
    """Errors a text scan can be sure about, without a type graph."""
    out = []
    for m in re.finditer(r"@(\w+)(\s+(?:public|private|protected|static|final|synchronized)\s+)?@\1\b", src):
        out.append((src[:m.start()].count("\n") + 1, f"@{m.group(1)} written twice on one member"))
    for m in re.finditer(r"@Override\s+@Override", src):
        out.append((src[:m.start()].count("\n") + 1, "@Override written twice (not repeatable)"))
    return out


def main() -> int:
    bad = 0
    for path in sys.argv[1:]:
        raw = open(path).read()
        src = strip_noise(raw)
        decl = declared_names(src)
        methods = set(re.findall(
            r"\b(?:public|private|protected|static|final|synchronized|native|void|int|boolean|long|float|double|String)\s+(\w+)\s*\(", src))
        missing = {}
        for pos, name in used_names(src):
            if name in KEYWORDS or name in decl or name in methods:
                continue
            missing.setdefault(name, src[:pos].count("\n") + 1)
        problems = [(line, why) for line, why in structural_problems(path, raw)]
        problems += [(line, f"'{name}' used as a value but declared nowhere in this file")
                     for name, line in sorted(missing.items(), key=lambda kv: kv[1])]
        if problems:
            bad += 1
            print(f"FAIL {path}")
            for line, why in sorted(problems):
                print(f"   line ~{line}: {why}")
        else:
            print(f"OK   {path}")
    if bad:
        print("\nCI compiles these with real javac (android.jar); this scan is only a fast pre-check.")
    return 1 if bad else 0


if __name__ == "__main__":
    raise SystemExit(main())

"""Reject baseline profile rules Android would silently ignore.

    check_profile.py DEXDUMP [--coverage]

With --coverage, also print for each hand-written rule the methods it matches
and the flags the generated profile gives each one ("-" when it lists none).
"""

import re
import subprocess
import sys
from pathlib import Path

# Check the generator's non-minified DEX: D8 adds synthetic lambdas missing from
# JVM classes, and the rules use pre-R8 names that minification can rewrite.
apk = Path("demo/build/outputs/apk/nonMinifiedRelease/demo-nonMinifiedRelease.apk")
symbols = set()
owner = None
coverage = "--coverage" in sys.argv[2:]
with subprocess.Popen([sys.argv[1], apk], stdout=subprocess.PIPE, errors="replace") as dump:
    for line in dump.stdout:
        key, _, value = line.strip().partition(":")
        key = key.rstrip()
        if key == "Class descriptor":
            owner = value.strip(" '")
            if not owner.startswith(("Ldes/c5inco/torph/compose/", "Ldes/c5inco/torph/core/",
                                     "Ldes/c5inco/torph/plugins/BuiltInKt;", "Ldes/c5inco/torph/plugins/OdometerTrend;")):
                owner = None
                continue
            symbols.add(owner)
        elif owner and key == "name":
            name = value.strip(" '")
        elif owner and key == "type" and value.strip(" '").startswith("("):
            symbols.add(owner + "->" + name + value.strip(" '"))
    if dump.wait():
        sys.exit("dexdump failed")

root = Path("torph-compose/src/androidMain")
missing = []
for path in (root / "baselineProfiles/baseline-prof.txt", root / "generated/baselineProfiles/baseline-prof.txt"):
    for number, line in enumerate(path.read_text().splitlines(), 1):
        rule = line.partition("#")[0].strip().lstrip("HSP")
        if not rule or rule in symbols:
            continue
        pattern = re.compile(re.escape(rule).replace(r"\*\*", "[^>]*"))
        if not any(map(pattern.fullmatch, symbols)):
            missing.append(f"{path}:{number}: {line}")
if coverage:
    generated = {}
    for line in (root / "generated/baselineProfiles/baseline-prof.txt").read_text().splitlines():
        rule = line.lstrip("HSP")
        generated[rule] = line[: len(line) - len(rule)] or "class"
    for line in (root / "baselineProfiles/baseline-prof.txt").read_text().splitlines():
        rule = line.partition("#")[0].strip()
        if not rule:
            continue
        pattern = re.compile(re.escape(rule.lstrip("HSP")).replace(r"\*\*", "[^>]*"))
        matched = sorted(s for s in symbols if "->" in s and pattern.fullmatch(s))
        listed = sum(1 for s in matched if s in generated)
        print(f"{rule}  ({listed}/{len(matched)} in generated profile)")
        for symbol in matched:
            owner, _, method = symbol.partition("->")
            print(f"    {generated.get(symbol, '-'):5} {owner.rpartition('/')[2]}->{method}")
if missing:
    sys.exit("Unmatched baseline profile rules:\n" + "\n".join(missing))

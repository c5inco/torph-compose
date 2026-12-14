"""Reject baseline profile rules Android would silently ignore."""

import re
import subprocess
import sys
from pathlib import Path

# Check the generator's non-minified DEX: D8 adds synthetic lambdas missing from
# JVM classes, and the rules use pre-R8 names that minification can rewrite.
apk = Path("demo/build/outputs/apk/nonMinifiedRelease/demo-nonMinifiedRelease.apk")
symbols = set()
owner = None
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
if missing:
    sys.exit("Unmatched baseline profile rules:\n" + "\n".join(missing))

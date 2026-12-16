#!/bin/sh
# Run from the repository root after :demo:assembleRelease, with dexdump on PATH.
set -eu
out=demo/build/outputs
refs=$(mktemp)
trap 'rm -f "$refs"' EXIT
dexdump -d "$out/apk/release/demo-release.apk" | LC_ALL=C awk '
    /Class descriptor/ { owner = $4 }
    /Landroid\/graphics\/(RenderNode|RecordingCanvas|RenderEffect);/ { print owner }
' | tr -d "'" | sort -u > "$refs"
awk '
    NR == FNR { refs[$1] = 1; next }
    /^des\.c5inco\.torph\./ && $2 == "->" {
        sub(/:$/, "", $3); gsub(/\./, "/", $3)
        if ($1 == "des.c5inco.torph.compose.MorphDrawKt") draw = 1
        if (!( ("L" $3 ";") in refs )) next
        if ($1 ~ /\.BlurredInk(\$Companion)?$/) blur = 1
        else { print "New graphics API in " $1; failed = 1 }
    }
    END { exit failed || !draw || !blur }
' "$refs" "$out/mapping/release/mapping.txt"

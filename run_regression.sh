#!/usr/bin/env bash
# Regression test for minijavac.
# Positive examples: compile, run, print output. Negative examples: compile and show the diagnostic.

set -u
cd "$(dirname "$0")"

MJC="build/install/minijavac/bin/minijavac"
OUT="out"
rm -rf "$OUT" && mkdir -p "$OUT"

pass=0
fail=0

echo "=== Positive examples ==="
for src in examples/*.java; do
    name="$(basename "$src" .java)"
    echo
    echo "--- $name ---"
    if ! "$MJC" "$src" -d "$OUT" >/dev/null 2>&1; then
        echo "COMPILE FAILED"
        "$MJC" "$src" -d "$OUT" 2>&1 | sed 's/^/  /'
        fail=$((fail+1))
        continue
    fi
    java -cp "$OUT" "$name" 2>&1 | sed 's/^/  /'
    pass=$((pass+1))
done

echo
echo "=== Negative examples (should fail with diagnostic) ==="
for src in examples/negative/*.java; do
    name="$(basename "$src" .java)"
    echo
    echo "--- $name ---"
    output="$("$MJC" "$src" -d "$OUT" 2>&1 || true)"
    echo "$output" | sed 's/^/  /'
    if echo "$output" | grep -q "error:"; then
        pass=$((pass+1))
    else
        echo "  (EXPECTED ERROR BUT GOT NONE)"
        fail=$((fail+1))
    fi
done

echo
echo "=== Summary: $pass passed, $fail failed ==="
exit $fail

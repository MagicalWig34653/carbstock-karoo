#!/bin/bash
# The shared test cases are a copy of CarbStockCore's fixtures (the source of truth, changed only there). Fails when the
# copy differs from the commit named in SOURCE.
set -eu
cd "$(dirname "$0")/../core/src/test/resources/carbstock-fixtures"
base="https://raw.githubusercontent.com/MagicalWig34653/carbstock/$(cat SOURCE)/Packages/CarbStockCore/Tests/CarbStockCoreTests/Fixtures"
status=0
for f in *.json; do
  if curl -fsSL --retry 3 "$base/$f" | cmp - "$f"; then echo "same as $(cat SOURCE): $f"; else echo "DIFFERS from the source: $f"; status=1; fi
done
exit $status

#!/usr/bin/env bash
set -euo pipefail
set +e
gradle -p "$BUILD_SOURCE" --no-daemon --console=plain :app:installDebug :app:installDebugAndroidTest > native-output.log 2>&1
STATUS=$?
set -e
tail -n 60 native-output.log
if [ "$STATUS" -ne 0 ]; then
 python3 - <<'PY'
from pathlib import Path
print('::error title=native-regression::'+Path('native-output.log').read_text()[-6000:].replace('%','%25').replace('\n','%0A').replace('\r','%0D'))
PY
 exit "$STATUS"
fi
adb shell am instrument -w -r -e class ir.atieh.formocr.pipeline.Form94RegressionTest ir.atieh.formocr.debug.test/androidx.test.runner.AndroidJUnitRunner | tee instrumentation-output.log
if ! grep -q 'OK (1 test)' instrumentation-output.log; then
 python3 - <<'PYTEST'
from pathlib import Path
print('::error title=instrumentation-failed::'+Path('instrumentation-output.log').read_text()[-8000:].replace('%','%25').replace('\n','%0A').replace('\r','%0D'))
PYTEST
 exit 1
fi
adb shell run-as ir.atieh.formocr.debug cat files/regression94.json > regression94-results.json || { echo "::error::Native output absent after successful gradle exit"; exit 1; }
python3 tools/ocr94-regression/summarize.py

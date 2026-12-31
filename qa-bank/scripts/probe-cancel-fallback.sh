#!/usr/bin/env bash
set -euo pipefail
# Adopted from audit qa5-20261231-003330 (proposed by pi(muse-spark))
# Directly checks the extracted cancel implementation; exits nonzero while toggle fallback remains and zero after a dedicated cancel-only path.
python3 -c "import re,sys; s=open('android/app/src/main/java/com/openless/dock/platform/DockAccessibilityService.kt').read(); m=re.search(r'fun executeCancelOfficialOpenLessVoice.*?(?=\n    fun |\n    private fun )',s,re.S); sys.exit(1 if m and 'executeTriggerOfficialOpenLessVoice()' in m.group(0) else 0)"

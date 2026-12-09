#!/usr/bin/env bash
cd "$(dirname "$0")/.." || exit 1
OUT="${1:-docs}"
python3 tools/render_doc.py docs/USER_GUIDE_PORTAL.md "$OUT/USER_GUIDE_PORTAL.html" \
  "ITSS COE OneView & DSOEnhanced" "User Guide (Portal-Integrated Version)" || exit 1
python3 tools/render_doc.py docs/USER_GUIDE_WITHOUT_PORTAL.md "$OUT/USER_GUIDE_WITHOUT_PORTAL.html" \
  "DevSecOps Shared Library (Standalone Version)" "User Guide (Without Portal Version)" || exit 1
python3 tools/render_doc.py docs/INTEGRATION_GUIDE.md "$OUT/INTEGRATION_GUIDE.html" \
  "DevSecOps Integration Guide" "From the Code to the Higher Test Environment" "Developer Guide" || exit 1

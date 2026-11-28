#!/bin/sh
# 用法: sh ~/overlay/send.sh "想说的话" calm|annoyed|angry
MSG="${1:-测试一下}"
MOOD="${2:-calm}"
python3 - "$MSG" "$MOOD" <<'PY'
import json, sys, urllib.request
body = json.dumps({"text": sys.argv[1], "mood": sys.argv[2], "ms": 5000}).encode("utf-8")
req = urllib.request.Request("http://127.0.0.1:8767/say", data=body,
                             headers={"Content-Type": "application/json"})
print(urllib.request.urlopen(req, timeout=5).read().decode())
PY

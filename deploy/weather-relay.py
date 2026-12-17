#!/usr/bin/python3 -I
"""Forced SSH command. Accept one weather report, never execute client input."""
import json
from pathlib import Path
import signal
import sys
import urllib.request

signal.alarm(40)
try:
    data = json.loads(sys.stdin.buffer.read(32769))
    assert isinstance(data, dict) and set(data) == {"date", "content"}
    if not isinstance(data["content"], str) or not 0 < len(data["content"]) <= 4000:
        raise ValueError()
    token = Path("/etc/pa-weather/token").read_text().strip()
    req = urllib.request.Request("http://127.0.0.1:8080/api/integrations/notifications/send",
        data=json.dumps(data).encode(), headers={"Authorization": "Bearer " + token, "Content-Type": "application/json"})
    class NoRedirect(urllib.request.HTTPRedirectHandler):
        def redirect_request(self, *args):
            return None
    http = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())
    with http.open(req, timeout=32) as res:
        reply = json.load(res)
    if reply.get("code") != "SUCCESS" or reply.get("data") not in ("ACCEPTED", "ALREADY_ACCEPTED"):
        raise ValueError()
    print(reply["data"])
except Exception:
    sys.exit("NOT_CONFIRMED")

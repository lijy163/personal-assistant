#!/usr/bin/python3 -I
import json,sys,signal,urllib.request,pathlib
signal.alarm(50)
class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self,*args):return None
try:
    data=json.loads(sys.stdin.buffer.read(65537))
    if not isinstance(data,dict) or data.get("action") not in ("claim","complete","failed"): raise ValueError()
    if not data.keys() <= {"action","id","lease","content","tokens"}:raise ValueError()
    token=pathlib.Path("/etc/pa-brief/token").read_text().strip()
    req=urllib.request.Request("http://127.0.0.1:8080/api/integrations/briefing",
          data=json.dumps(data,ensure_ascii=False).encode(),headers={"Authorization":"Bearer "+token,"Content-Type":"application/json"})
    with urllib.request.build_opener(NoRedirect(),urllib.request.ProxyHandler({})).open(req,timeout=40) as r: reply=json.load(r)
    if reply["code"]!="SUCCESS":raise ValueError()
    print(json.dumps(reply["data"]))
except Exception:sys.exit("RELAY_ERROR")

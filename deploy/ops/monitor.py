#!/opt/pa-certbot/bin/python
"""Host-side checks, independent of the application JVM."""
import base64, hashlib, json, os, re, shutil, subprocess, sys, time
from pathlib import Path
from urllib import parse, request
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

state = Path("/var/lib/pa-ops")
secret = state / "alert-url"
now = int(time.time())

def run(*args):
    return subprocess.check_output(args, timeout=12, stderr=subprocess.DEVNULL, text=True).strip()

def update_channel():
    # Cache only one enabled channel, so failures of the app or Docker can still be reported.
    query = "select webhook_encrypted from notification_channel where enabled and channel_type='SERVER_CHAN'"
    data = run("docker","exec","personal-assistant-postgres","sh","-c",
               'psql -XAt -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "$1"', "sh", query)
    if not data or len(data.splitlines()) != 1:
        secret.unlink(missing_ok=True)
        return
    env = json.loads(run("docker","inspect","-f","{{json .Config.Env}}","personal-assistant-backend"))
    key = next(i.split("=",1)[1] for i in env if i.startswith("JWT_SECRET="))
    payload = base64.b64decode(data)
    url = AESGCM(hashlib.sha256(key.encode()).digest()).decrypt(payload[:12],payload[12:],None).decode()
    if not re.fullmatch(r"https://sctapi\.ftqq\.com/[a-zA-Z0-9_-]+\.send",url):
        raise ValueError("invalid channel")
    if not secret.exists() or url != secret.read_text():
        tmp = state / "alert.tmp"
        tmp.write_text(url)
        tmp.replace(secret)

def alert(title, body):
    class NoRedirect(request.HTTPRedirectHandler):
        def redirect_request(self,*args):
            return None
    form = parse.urlencode(dict(title=title,desp=body)).encode()
    with request.build_opener(NoRedirect()).open(secret.read_text(),form,timeout=10) as r:
        reply = json.load(r)
    if str(reply.get("code"))!="0" or str((reply.get("data") or {}).get("errno",0))!="0":
        raise ValueError("provider rejected")

def checks(previous):
    issues = []
    disk = shutil.disk_usage("/")
    memory = {line.split(":")[0]:int(line.split()[1]) for line in Path("/proc/meminfo").read_text().splitlines() if line.startswith(("MemTotal:","MemAvailable:"))}
    cpu = list(map(int,Path("/proc/stat").read_text().splitlines()[0].split()[1:9]))
    total,idle = sum(cpu),sum(cpu[3:5])
    delta = total-previous.get("total",total)
    usage = 100*(1-(idle-previous.get("idle",idle))/delta) if delta>0 else 0
    mem = 100*(1-memory["MemAvailable"]/memory["MemTotal"])
    used = 100*disk.used/disk.total
    if used>=85: issues.append("磁盘使用达到 85%")
    if mem>=90: issues.append("内存使用达到 90%")
    if usage>=90: issues.append("CPU 使用达到 90%")
    try:
        names = ["personal-assistant-"+s for s in ("backend","postgres","rain7-blog","nginx","adminer")]
        for name in names:
            if run("docker","inspect","-f",'{{.State.Status}} {{if .State.Health}}{{.State.Health.Status}}{{end}}', name) not in ("running","running healthy"):
                issues.append(name+" 异常")
    except Exception:
        issues.append("Docker 或项目容器不可用")
    try:
        with request.urlopen("http://127.0.0.1/api/system/health",timeout=5) as r:
            health = json.load(r)["data"]
            if health["database"]!="UP" or health["status"]!="UP": issues.append("应用或数据库异常")
    except Exception:
        issues.append("健康接口不可用")
    try:
        run("openssl","x509","-in","/opt/personal-assistant/deploy/tls/chain.pem","-noout","-checkend","86400")
        run("systemctl","is-active","pa-ip-renew.timer","pa-backup.timer")
    except Exception:
        issues.append("证书即将到期或定时器异常")
    if not (state/"verified").exists() or now-(state/"verified").stat().st_mtime>27*3600:
        issues.append("最近 27 小时没有通过恢复验证的备份")
    if subprocess.run(["systemctl","is-failed","--quiet","pa-backup.service"]).returncode==0:
        issues.append("最近一次备份失败")
    if not secret.exists(): issues.append("缺少告警渠道")
    stats = f"CPU {usage:.1f}% · 内存 {mem:.1f}% · 磁盘 {used:.1f}%"
    return issues,stats,total,idle

def main():
    os.umask(0o077)
    try:
        update_channel()
    except Exception:
        print("alert channel refresh unavailable")
    path = state/"monitor.json"
    old = json.loads(path.read_text()) if path.exists() else {}
    problems,stats,total,idle = checks(old)
    print(stats, problems or "OK")
    if "--check" in sys.argv:
        return int(bool(problems))
    consecutive = old.get("consecutive",0)+1 if problems and problems==old.get("issues") else int(bool(problems))
    notified = old.get("notified",[])
    sent = old.get("sent",0)
    if consecutive>=2 and (problems!=notified or now-sent>=21600):
        alert("个人助手服务器异常","\n\n".join(problems+[stats]))
        notified,sent=problems,now
    elif notified and not problems:
        alert("个人助手服务器已恢复",stats)
        notified,sent=[],now
    tmp = state/"monitor.tmp"
    tmp.write_text(json.dumps(dict(total=total,idle=idle,consecutive=consecutive,issues=problems,notified=notified,sent=sent)))
    tmp.replace(path)
    return 0

if __name__=="__main__":
    try:
        sys.exit(main())
    except Exception as exc:
        sys.exit("monitor failure: "+type(exc).__name__)

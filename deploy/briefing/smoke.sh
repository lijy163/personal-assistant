#!/bin/bash
set -euo pipefail
net=pa-test-$BASHPID; docker network create --internal "$net" >/dev/null
pg=$(docker run -d --rm --network "$net" --network-alias dbtest --memory 310m --tmpfs /var/lib/postgresql/data:rw,size=192m -e POSTGRES_HOST_AUTH_METHOD=trust -e TZ=Asia/Shanghai postgres:16-alpine)
cleanup(){ if [ -n "${app:-}" ]; then docker rm -f "$app" >/dev/null; fi; docker rm -f "$pg" >/dev/null; docker network rm "$net" >/dev/null; }
trap cleanup EXIT
for i in {1..30}; do docker exec "$pg" pg_isready -h 127.0.0.1 -U postgres >/dev/null && break; sleep 1; done
app=$(docker run -d --memory 680m --cpus 1.3 --network "$net" -e SPRING_PROFILES_ACTIVE=prod -e SPRING_DATASOURCE_URL=jdbc:postgresql://dbtest:5432/postgres -e SPRING_DATASOURCE_USERNAME=postgres -e SPRING_DATASOURCE_PASSWORD=local-test -e JWT_SECRET="$(openssl rand -hex 40)" -e JAVA_OPTS=-Xmx320m deploy-backend)
pid=$(docker inspect -f '{{.State.Pid}}' "$app")
for i in {1..70}; do if [[ $(docker inspect -f '{{.State.Running}}' "$app") != true ]]; then docker logs "$app" 2>&1 | grep -E 'ERROR|Caused by:|Exception|Description:|Reason:' | tail -14 | cut -c1-250; exit 1; fi; if nsenter -t "$pid" -n curl -fs -o /dev/null http://127.0.0.1:8080/api/system/health; then break; fi; sleep 1; done
docker exec -i "$pg" psql -U postgres -X -v ON_ERROR_STOP=1 <<'SQL'
create extension pgcrypto;
insert into user_account(username,password_hash,display_name) values('briefsmoke',crypt('smoketest-local',gen_salt('bf')),'test');
insert into brief_profile(user_id,kind,title,at_time,prompt,sources,enabled) select id,'MORNING','测试早报','07:30','总结','TASK',true from user_account where username='briefsmoke';
insert into brief_run(user_id,kind,day,created_at,updated_at) select user_id,kind,current_date,now()-interval '16 minutes',now() from brief_profile;
SQL
nsenter -t "$pid" -n python3 - <<'PY'
import urllib.request as u,json,time
token=""
def call(path,body=None,method=None):
 req=u.Request('http://127.0.0.1:8080/api/'+path,None if body is None else json.dumps(body).encode(),headers={'Content-Type':'application/json','Authorization':'Bearer '+token},method=method)
 return json.load(u.urlopen(req,timeout=5))['data']
token=call('auth/login',dict(username="briefsmoke",password="smoketest-local"))['token']
d=call('briefs')
print("profile",len(d["profiles"]),d["runs"][0]["day"])
for i in range(45):
 d=call('briefs')
 if d["runs"][0]["status"]=="INBOX": break
 time.sleep(2)
assert d['runs'][0]['status']=='INBOX',d['runs'][0]['status']
m=call('messages?filter=UNREAD')
assert m['total']==1 and m['items'][0]['category']=='MORNING'
call('messages/'+str(m['items'][0]['id'])+'/read',{})
assert call('messages')['unread']==0
call('briefs/MORNING',dict(atTime='07:35',enabled=True,prompt="test",sources=["TASK"],channelId=None,fallback=True),'PUT')
assert call('briefs')['profiles'][0]['at_time']=='07:35'
call('briefs/MORNING/run?preview=true',{})
assert call('briefs')['runs'][0]['preview']
print('isolated login, dashboard, offline fallback, inbox, read state, schedule edit and preview passed')
PY

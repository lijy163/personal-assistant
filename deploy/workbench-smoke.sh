#!/bin/bash
set -euo pipefail
net=pa-test-$BASHPID; docker network create --internal "$net" >/dev/null
pg=$(docker run -d --rm --network "$net" --network-alias dbtest --memory 310m --tmpfs /var/lib/postgresql/data:rw,size=192m -e POSTGRES_HOST_AUTH_METHOD=trust -e TZ=Asia/Shanghai postgres:16-alpine)
cleanup(){ rc=$?; if [[ $rc != 0 && -n "${app:-}" ]]; then docker logs "$app" 2>&1 | grep -E "Caused by:|ERROR|Exception|错误" | tail -12 | cut -c1-300 || true; docker logs "$pg" 2>&1 | grep -E "ERROR|STATEMENT" | tail -6 | cut -c1-250 || true; fi; if [ -n "${app:-}" ]; then docker rm -f "$app" >/dev/null; fi; docker rm -f "$pg" >/dev/null; docker network rm "$net" >/dev/null; }
trap cleanup EXIT
for i in {1..30}; do docker exec "$pg" pg_isready -h 127.0.0.1 -U postgres >/dev/null && break; sleep 1; done
app=$(docker run -d --memory 680m --cpus 1.3 --network "$net" -e SPRING_PROFILES_ACTIVE=prod -e SPRING_DATASOURCE_URL=jdbc:postgresql://dbtest:5432/postgres -e SPRING_DATASOURCE_USERNAME=postgres -e SPRING_DATASOURCE_PASSWORD=local-test -e JWT_SECRET="$(openssl rand -hex 40)" -e JAVA_OPTS=-Xmx320m deploy-backend)
pid=$(docker inspect -f '{{.State.Pid}}' "$app")
for i in {1..70}; do if [[ $(docker inspect -f '{{.State.Running}}' "$app") != true ]]; then docker logs "$app" 2>&1 | grep -E 'ERROR|Caused by:|Exception|Description:|Reason:' | tail -14 | cut -c1-250; exit 1; fi; if nsenter -t "$pid" -n curl -fs -o /dev/null http://127.0.0.1:8080/api/system/health; then break; fi; sleep 1; done
docker exec -i "$pg" psql -U postgres -X -v ON_ERROR_STOP=1 <<'SQL'
create extension pgcrypto;
insert into user_account(username,password_hash,display_name) values('otherstudio',crypt('smoketest-local',gen_salt('bf')),'other');
insert into user_account(username,password_hash,display_name) values('briefsmoke',crypt('smoketest-local',gen_salt('bf')),'test');
insert into personal_access_token(user_id,name,token_prefix,token_hash,scope)
select id,'smoke','pa_pat_isolated',encode(digest('pa_pat_isolated_smoke','sha256'),'hex'),'brief:worker' from user_account where username='briefsmoke';
insert into trading_log(user_id,stock_code,stock_name,status,planned,closed_at,created_at,updated_at)
select id,'TEST','测试','CLOSED',true,localtimestamp,localtimestamp,localtimestamp from user_account where username='briefsmoke';
insert into trading_execution(user_id,trade_log_id,side,quantity,price,commission,occurred_at,created_at)
select user_id,id,side,100,price,2,localtimestamp,localtimestamp from trading_log cross join (values ('BUY',10),('SELL',11)) v(side,price);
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
from urllib.parse import quote
from datetime import datetime
now=datetime.now().strftime('%Y-%m-%dT%H:%M:%S')
for url in ['dashboard/daily','dashboard/workbench','search?keyword=test','messages/'+str(m['items'][0]['id'])]:
 print('checking',url,flush=True); assert call(url) is not None
key='深圳测试_%'
for url,payload in [
 ('quick-notes',dict(content=key)),
 ('inbox',dict(content=key)),
 ('activity-logs',dict(content=key,logDate=now[:10],occurredAt=now,source='WEB',category='OTHER')),
 ('calendar',dict(title=key,startAt=now,workdayOnly=False,allDay=False)),
 ('tasks',dict(title=key,itemType='LIFE',priority='MEDIUM',status='NOT_STARTED',category='日常',planTime=now)),
 ('tasks',dict(title=key,itemType='WORK',priority='HIGH',status='NOT_STARTED',workType='其他',planTime=now))]:
 print('saving',url,flush=True);call(url,payload)
aid=call('finance/accounts',dict(accountName='smoke',accountType='CASH',currency='CNY',enabled=True))
call('finance/manual-transactions',dict(accountId=aid,transactionTime=now,direction='EXPENSE',amount=12.34,description=key))
matches=call('search?keyword='+quote('测试_%'))
print('matches', [x['type'] for x in matches],flush=True)
assert len(matches)==7 and len(call('search?keyword='+quote('深圳')+'&type=TASK'))==2
note=next(item for item in matches if item['type']=='QUICK_NOTE')
assert call('dashboard/notes/'+str(note['id']))['content']==key
wb=call('dashboard/workbench')
assert len(wb['tasks'])==2 and len(wb['events'])>=1 and len(wb['trend'])>=1
assert call('dashboard/daily')['monthExpense']>=12.34
print('workbench and all six capture types passed')
owner=token
other=call('auth/login',dict(username="otherstudio",password="smoketest-local"))['token']
def deny(path,body=None):
 try: call(path,body)
 except u.HTTPError as e:
  assert e.code in (400,403,404,422),e.code
  return
 raise AssertionError('unexpected access')
def worker(**body):
 global token
 token="pa_pat_isolated_smoke"
 try: return call('integrations/briefing',body)
 finally: token=owner
brief=worker(action='claim')
assert brief['kind']=='MORNING' and brief['preview']
assert worker(action='complete',id=brief['id'],lease=brief['lease'],content='模拟早报',tokens=12)=='PREVIEW'
ref=call('studio/sources?q='+quote('深圳'))[0]['ref']
for kind in ['KNOWLEDGE','BLOG','FINANCE','STOCK']:
 print('testing',kind,flush=True)
 payload=dict(kind=kind,title='测试主题',ids=[ref],days=7,end=now[:10])
 snap=call('studio/preview',payload)
 material=json.loads(snap['material'])
 assert snap['available']
 if kind=='FINANCE':
  assert material['totals'][0]['balance']==-12.34 and key not in snap['material']
 if kind=='STOCK':
  assert material['closed'][0]['net']==96 and material['closed'][0]['fees']==4
 deny('studio',dict(payload,digest='bad'))
 payload['digest']=snap['digest']
 job=call('studio',payload)
 deny('studio',payload)
 token=other
 assert call('studio')['jobs']==[] and not call('studio/sources')
 deny('studio/'+str(job))
 if kind=='KNOWLEDGE': deny('studio/preview',payload)
 token=owner
 claim=worker(action='claim')
 assert claim['id']==-job and claim['kind']==kind
 reply=dict(action='complete',id=-job,lease=claim['lease'],content='模拟结果 [N-1]',tokens=123)
 assert worker(**dict(reply,lease='bad'))=='STALE'
 assert worker(**reply)=='DONE' and worker(**reply)=='STALE'
 path='studio/'+str(job)
 detail=call(path)
 assert detail['status']=='DONE'
 if kind=='BLOG':
  assert call('blog/admin/posts/'+str(detail['draft_id']))['status']=='DRAFT'
 if kind=='KNOWLEDGE':
  assert call(path+'/collect',{})==call(path+'/collect',{})
 call(path,{},'DELETE')
assert not call('studio')['jobs']
print('studio: ownership, snapshot, four jobs, leases, P&L, draft and collection passed')
PY

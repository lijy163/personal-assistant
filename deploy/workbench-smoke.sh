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
insert into dev_log(user_id,fingerprint,title,project_name,task_goal,core_changes,markdown_content,source,occurred_at)
select id,'demo','文件幂等','演示','避免重复','建立联合约束','token=private_test_value','CODEX',localtimestamp from user_account where username='briefsmoke';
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
  assert e.code in (400,401,403,404,422),e.code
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
def ok(path,body=None,method=None):
 req=u.Request('http://127.0.0.1:8080/api/'+path,None if body is None else json.dumps(body).encode(),headers={'Content-Type':'application/json','Authorization':'Bearer '+token},method=method)
 return json.load(u.urlopen(req,timeout=10)).get('data')
home=call('butler')
ok('wealth/settings',dict(closeReview=False,moneyAlerts=False),'PUT')
assert home['settings']['daily']
ok('butler/settings',dict(home['settings'],push=False),'PUT')
memory=dict(kind='偏好',body='少用形容词',enabled=True)
ok('butler/memory',memory)
deny('butler/memory',dict(memory,body='phone 13812345678'))
mid=call('butler')['memory'][0]['id']
token=other
assert not call('butler')['memory']
deny('butler/memory',dict(memory,id=mid))
token=owner
call('briefs/MORNING/run?preview=true',{})
daily=worker(action='claim')
assert '少用形容词' in daily['material'], 'personalization missing'
worker(action='complete',id=daily['id'],lease=daily['lease'],content='模拟早报',tokens=12)
question=dict(question='我的支出？13812345678',keyword='深圳',start=now[:10],end=now[:10],scopes=['WORK','MONEY','TRADE','NOTES','MEMORY'])
for payload in [dict(question=question)]+[dict(period=k,anchor=now[:10]) for k in ['WEEKLY','MONTHLY','QUARTERLY','YEARLY']]:
 snap=call('butler/generate',payload)['material']
 assert '少用形容词' in snap and '13812345678' not in snap and '12.34' in snap and '96' in snap
 deny('butler/generate',dict(payload,preview='changed'))
 job=call('butler/generate',dict(payload,preview=snap))
 claim=worker(action='claim')
 assert claim['id']==-job
 assert worker(action='complete',id=-job,lease=claim['lease'],content='模拟报告',tokens=14)=='DONE'
 if 'question' in payload:
  assert '模拟报告' in call('butler/generate',dict(question=dict(question,parent=job)))['material']
  token=other
  deny('butler/generate',dict(question=dict(question,parent=job)))
  token=owner
assert len(call('butler')['jobs'])==5
ok('butler/memory',dict(memory,id=mid,enabled=False))
assert '少用形容词' not in call('butler/generate',dict(question=question))['material']
ok('butler/memory/'+str(mid),{},'DELETE')
print('butler memory, redaction, chat, follow-up, daily and four reports passed',flush=True)
from datetime import timedelta
day=now[:10]
month=day[:7]
def wealth(unit='CNY'):return call('wealth?currency='+unit+'&month='+month)
def review():return call('wealth/review?from='+str(datetime.now().date()-timedelta(days=7))+'&to='+day)
asset=dict(kind='BANK',currency='CNY',name='测试存款',balance=10000)
ok('wealth/items',asset)
ok('wealth/items',dict(asset,name='卡账',kind='CARD',balance=1200))
ok('wealth/items',dict(asset,currency='USD',balance=50))
assert wealth()['trend'][0]['net']==8800 and wealth('USD')['trend'][0]['net']==50
item=wealth()['items'][0]['id']
token=other
assert not wealth()['items'] and not review()['count']
deny('wealth/items',dict(asset,id=item))
token=owner
ok('wealth/items',dict(asset,id=item,balance=11000))
assert wealth()['trend'][0]['net']==9800
assert review()['net']==96 and review()['winRate']==100
for offset,e,f in [(2,1000,0),(1,1500,500),(0,1200,0)]:
 ok('wealth/nav',dict(day=str(datetime.now().date()-timedelta(days=offset)),equity=e,flow=f))
assert review()['maxDrawdown']==20
cat=call('finance/categories',dict(categoryName='演示支出',direction='EXPENSE',enabled=True))
for offset in [70,40,10]:
 call('finance/manual-transactions',dict(accountId=aid,direction='EXPENSE',transactionTime=(datetime.now()-timedelta(days=offset)).strftime('%Y-%m-%dT%H:%M:%S'),merchant='演示订阅',amount=28,description='包月'))
assert any(r['label']=='演示订阅' for r in wealth()['recurring'])
tx=wealth()['pending'][0]['id']
for kind in ['SORT','CLOSE']:
 req=dict(kind=kind,day=day,currency='CNY')
 material=call('wealth/generate',req)['material']
 if kind=='SORT':assert 'amount' not in material and 'account' not in material
 else:assert 'TEST' in material
 job=call('wealth/generate',dict(req,preview=material))
 work=worker(action='claim')
 assert work['id']==-job
 answer=json.dumps([dict(id=tx,categoryId=cat)]) if kind=='SORT' else '复盘示例'
 assert worker(action='complete',id=-job,lease=work['lease'],content=answer,tokens=14)=='DONE'
 assert call('studio/'+str(job))['status']=='DONE'
assert len(call('wealth/jobs'))==2
hub=call('insights')
assert not hub['automatic']
log=hub['logs'][0]['id']
token=other
deny('insights',dict(log=log))
deny('insights/source?ref=D-'+str(log))
token=owner
assert call('insights/search?q='+quote('重复'))
def insight(req,answer):
 material=call('insights',req)['material']
 assert 'private_test_value' not in material
 deny('insights',dict(req,material='invalid'))
 job=call('insights',dict(req,material=material))
 claim=worker(action='claim')
 assert claim['id']==-job,claim['kind']
 assert worker(action='complete',id=-job,lease=claim['lease'],content=json.dumps(answer,ensure_ascii=False),tokens=10)=='DONE'
 return call('studio/'+str(job))
call('knowledge',dict(title='文件幂等',markdownContent='示例',tags='数据库,文件幂等'))
note=insight(dict(log=log),dict(title='文件幂等',problem='重复',solution='约束',check='模拟',reason='可复用',tags='数据库,文件幂等',worth=True))
assert note['entry_id'] and call('insights')['links']
claim=worker(action='claim')
assert claim['kind']=='BLOG'
article=dict(summary='摘要测试',tags='文件,数据库',seo='描述测试',body='技术正文')
assert worker(action='complete',id=claim['id'],lease=claim['lease'],content=json.dumps(article,ensure_ascii=False),tokens=11)=='DONE'
post=call('insights')['jobs'][0]['draft_id']
url='blog/admin/posts/'+str(post)
draft=call(url)
assert draft['status']=='DRAFT' and draft['summary']=='摘要测试' and draft['seoDescription']=='描述测试'
call(url+'/publish',{})
call('public/blog/posts/'+draft['slug']+'?site=WORK')
assert call('insights')['trend'][-1]['hits']==1
ref='D-'+str(log)
assert ref in insight(dict(question='如何避免重复'),[dict(ref=ref,reason='防止重复')])['result']
call('insights/automatic?enabled=true',{},'PUT')
assert call('insights')['automatic']
call('insights/automatic?enabled=false',{},'PUT')
print('insights: isolation, masking, extraction, links, SEO draft, visits and semantic recall passed',flush=True)
# Import a synthetic CSV twice within the same preview, then a second overlapping export.
def upload(platform,number):
 boundary='PAWealthBoundary'
 row=now[:10]+' 08:00:00,支出,35.50,演示超市,'+number+'\r\n'
 csv='交易时间,收/支,金额,交易对方,交易单号\r\n'+row+row
 body=('--'+boundary+'\r\nContent-Disposition: form-data; name="file"; filename="test.csv"\r\nContent-Type: text/csv\r\n\r\n'+csv+'\r\n--'+boundary+'--\r\n').encode('utf-8')
 req=u.Request('http://127.0.0.1:8080/api/finance/imports/preview?accountId='+str(aid)+'&platform='+platform,body,headers={'Content-Type':'multipart/form-data; boundary='+boundary,'Authorization':'Bearer '+token})
 result=json.load(u.urlopen(req,timeout=10))['data']
 assert result['duplicateCount']==1 and not result['invalidCount']
 assert call('finance/imports/'+str(result['batchId'])+'/confirm',{})==1
upload('ALIPAY','A10001')
upload('WECHAT','W10001')
for i in [0,1]:
 call('finance-planning/net-worth',dict(snapshotDate=str(datetime.now().date()-timedelta(days=i)),totalAssets=5000,totalLiabilities=400,details={}))
 call('finance-planning/templates',dict(name='演示'+str(i),platform='ALIPAY',mapping={'金额':'amount'}))
 call('finance-planning/budgets',dict(periodType='MONTHLY',periodKey=month,categoryId=cat if i else None,amount=500,alertPercent=80))
assert len(wealth()['legacy'])==2 and len(wealth()['budgets'])==2
assert len(call('finance-planning/templates'))==2
print('two imports, same-batch deduplication, distinct templates, budgets and dated snapshots passed',flush=True)
ok('wealth/confirm/'+str(tx)+'?category='+str(cat),{},'PATCH')
assert not any(x['id']==tx for x in wealth()['pending'])
assert [x['kind'] for x in call('studio')['jobs']]==['BLOG']
print('wealth: currencies, ownership, net worth, trading, drawdown, subscriptions, AI suggestions and close review passed',flush=True)
import base64,struct,hmac,hashlib
creds=dict(username='briefsmoke',password='smoketest-local')
newlogin=call('auth/login',creds)
secondary=newlogin['token']
assert secondary!=token
sessions=call('platform')['sessions']
assert len(sessions)==2 and sessions[0]['mine']
key=sessions[1]['id']
token=other
try: call('platform/sessions/'+key,None,'DELETE');raise AssertionError('foreign session')
except u.HTTPError as e: assert e.code in (400,403,404,422)
token=owner
assert call('platform/sessions/'+key,None,'DELETE')==1
token=secondary
deny('auth/me')
token=owner
offline=dict(key='a40b47fb-b6bc-431c-91a7-38e113358371',owner=newlogin['userId'],content='离线笔记测试')
deny('platform/offline',dict(offline,owner=0))
assert call('platform/offline',offline)==1 and call('platform/offline',offline)==0
for kind in ['notes','knowledge','articles']:
 file=call('platform/export?kind='+kind)['file']
 assert file['rows'] and call('platform/import',file)['added']==0
 row=dict(title='迁移演示' if kind!='notes' else '',tags='',body='测试迁移'+kind)
 test=dict(file,rows=[row,row])
 preview=call('platform/import',test)
 assert preview['added']==1 and preview['skipped']==1
 deny('platform/import?confirm=wrong',test)
 assert call('platform/import?confirm='+preview['ticket'],test)['added']==1
 assert call('platform/import',test)['added']==0
assert all(x['status']=='DRAFT' for x in call('blog/admin/posts') if x['title']=='迁移演示')
token=call('auth/login',creds)['token']
ok('auth/logout',{})
deny('platform')
token=owner
assert call('platform')['slow']['checked']
print('platform: logout, session isolation, revocation, offline retry, migration and sampling passed',flush=True)
setup=call('factor/begin',creds)
def otp(offset):
 seed=base64.b32decode(setup['secret'])
 digest=hmac.new(seed,struct.pack('>Q',int(time.time()/30)+offset),hashlib.sha1).digest()
 return '%06d'%((struct.unpack_from('>I',digest,digest[-1]&15)[0]&0x7fffffff)%1000000)
ok('factor/enable',dict(creds,code=otp(-1)))
deny('butler')
token=''
deny('auth/login',creds)
code=otp(0)
token=call('auth/login',dict(creds,code=code))['token']
assert call('factor')['enabled']
deny('auth/login',dict(creds,code=code))
token=call('auth/login',dict(creds,code=setup['recovery']))['token']
assert not call('factor')['enabled']
print('TOTP activation, prior-session revocation, login, replay and emergency reset passed')
PY
# Exercise only the isolated database. No external channels are installed.
studio_sql(){ docker exec -i "$pg" psql -U postgres -X -qAt -v ON_ERROR_STOP=1 "$@"; }
studio_sql <<'SQL'
begin;
update brief_profile set last_seen=localtimestamp-interval '40 minutes';
update studio_job set delivery='PENDING',period_key='TEST' where id=(select max(id) from studio_job where kind='REPORT');
update studio_job set status='FAILED',updated_at=localtimestamp where kind='CHAT';
update studio_job set delivery='PENDING',period_key='CLOSE-'||current_date where kind='CLOSE';
insert into studio_job(user_id,kind,title,material,created_at,updated_at)
  select user_id,'CHAT','测试积压','{}',localtimestamp-interval '20 minutes',localtimestamp from brief_profile;
commit;
SQL
for i in {1..40}; do
  if [[ $(studio_sql -c "select count(*) from assistant_incident") == 3 ]]; then break; fi
  sleep 2
done
[[ $(studio_sql -c "select count(*) from assistant_incident") == 3 ]]
[[ $(studio_sql -c "select count(*) from notification_log where category='REPORT'") == 1 ]]
[[ $(studio_sql -c "select count(*) from notification_log where category='AI_ALERT'") == 3 ]]
echo 'scheduled inbox summary, offline, backlog and failure alerts passed'
studio_sql <<'SQL'
update brief_profile set last_seen=localtimestamp;
update studio_job set status='DONE' where status='WAITING';
SQL
for i in {1..40}; do
  if [[ $(studio_sql -c "select count(*) from notification_log where category='AI_ALERT'") == 5 ]]; then break; fi
  sleep 2
done
[[ $(studio_sql -c "select count(*) from notification_log where category='AI_ALERT'") == 5 ]]
[[ $(studio_sql -c "select count(*) from notification_log where category='REPORT'") == 1 ]]
for i in {1..35}; do
  if [[ $(studio_sql -c "select count(*) from notification_log where category='CLOSE'") == 1 ]]; then break; fi
  sleep 2
done
[[ $(studio_sql -c "select count(*) from notification_log where category='CLOSE'") == 1 ]]
echo 'recovery, close summary and notification deduplication passed'

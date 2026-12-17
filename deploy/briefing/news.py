#!/usr/bin/python3 -I
import base64, datetime as dt, email.utils, html, json, re, subprocess, urllib.request, urllib.parse
from xml.etree import ElementTree as ET
from concurrent.futures import ThreadPoolExecutor

ZONE=dt.timezone(dt.timedelta(hours=8))
NOW=dt.datetime.now(ZONE)
FEEDS={"AI":"https://openai.com/news/rss.xml","JAVA":"https://spring.io/blog.atom",
       "GITHUB":"https://hn.algolia.com/api/v1/search_by_date?tags=story&query=github.com&numericFilters=points%3E10&hitsPerPage=80"}

def clean(s):
    return re.sub(r"\s+"," ",re.sub(r"<[^>]+>"," ",html.unescape(s or ""))).strip().translate(str.maketrans("[]()","［］（）"))

def entries(source,raw):
    if source=="GITHUB":
        for item in json.loads(raw)["hits"]:
            yield item.get("url"),item.get("title"),item["created_at"],"Hacker News · "+str(item["points"])+" 分"
    else:
        if b"<!DOCTYPE" in raw or b"<!ENTITY" in raw: raise ValueError()
        for e in ET.fromstring(raw).iter():
            if e.tag.split("}")[-1] not in ("item","entry"): continue
            fields={c.tag.split("}")[-1]:c for c in e}
            def val(k):
                return fields[k].text if k in fields else None
            yield (fields["link"].get("href") or val("link"),val("title"),val("pubDate") or val("published") or val("updated"),
                val("summary") or val("description") or val("content") or "")

def fetch(source):
    result=[]
    try:
        req=urllib.request.Request(FEEDS[source],headers={"User-Agent":"PersonalAssistantFeed/1.0"})
        with urllib.request.urlopen(req,timeout=14) as res:
            data=res.read(4000000)
        for url,title,stamp,summary in entries(source,data):
            if not url or not title or not stamp: continue
            uri=urllib.parse.urlsplit(url)
            if uri.scheme!="https" or uri.netloc not in {"AI":["openai.com","www.openai.com"],"JAVA":["spring.io"],"GITHUB":["github.com"]}[source]: continue
            if source=="GITHUB" and len(uri.path.strip("/").split("/"))<2: continue
            if re.search(r"[\s()<>]",url) or len(url)>512: continue
            try:
                try: published=dt.datetime.fromisoformat(stamp)
                except ValueError: published=email.utils.parsedate_to_datetime(stamp)
                if not NOW-dt.timedelta(days=7)<=published<=NOW: continue
            except (TypeError,ValueError):continue
            result.append(dict(source=source,url=url,title=clean(title)[:180],summary=clean(summary)[:300],published=published.astimezone(ZONE).strftime("%Y-%m-%d %H:%M:%S")))
            if len(result)>=30: break
    except Exception as exc: print(source,type(exc).__name__)
    print(source,len(result))
    return result

if __name__=="__main__":
    with ThreadPoolExecutor(3) as pool:
        rows={r["url"]:r for group in pool.map(fetch,FEEDS) for r in group}
    if not rows: raise SystemExit("No fresh source data")
    payload=base64.b64encode(json.dumps(list(rows.values())).encode()).decode()
    sql=f"""
    begin;
    insert into brief_news(source,url,title,summary,published,fetched)
      select source,url,title,summary,published,now() at time zone 'Asia/Shanghai'
      from jsonb_to_recordset(convert_from(decode('{payload}','base64'),'UTF8')::jsonb)
      as t(source text,url text,title text,summary text,published timestamp)
      on conflict(url) do update set fetched=excluded.fetched,title=excluded.title,summary=excluded.summary,published=excluded.published;
    delete from brief_news where published < (now() at time zone 'Asia/Shanghai')-interval '14 days';
    commit;"""
    subprocess.run(["docker","exec","-i","personal-assistant-postgres","sh","-c",
        'psql -Xq -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"'],input=sql.encode(),check=True,timeout=30)

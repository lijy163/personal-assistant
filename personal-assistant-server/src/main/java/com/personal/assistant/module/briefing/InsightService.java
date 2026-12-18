package com.personal.assistant.module.briefing;

import com.fasterxml.jackson.databind.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.scheduling.annotation.Scheduled;
import java.util.*;
import static com.personal.assistant.module.briefing.BriefService.*;

@Component
public record InsightService(JdbcTemplate db,ObjectMapper json,ButlerScheduler messages) {
    static String cut(String value,int n){
        return value.length()<=n?value:value.substring(0,value.offsetByCodePoints(0,Math.min(value.codePointCount(0,value.length()),n-1)));
    }
    JsonNode parse(String text){
        try{return json.readTree(text);}catch(Exception e){throw invalid("生成格式错误");}
    }
    String field(JsonNode node,String key,int max){
        String value=node.path(key).asText("").strip();
        if(value.isEmpty()||value.length()>max)throw invalid("生成字段缺失或过长");
        return value;
    }
    List<Map<String,Object>> search(long uid,String query){
        String q=query.strip().toLowerCase(Locale.ROOT);
        if(q.isEmpty()||q.length()>100)throw invalid("请输入 1 至 100 字");
        var rows=db.queryForList(StudioMaterial.SOURCES+"""
            select ref,left(title,160) title,left(body,1200) body from sources
            where ref not like 'N-%' order by atime desc nulls last,ref limit 800
            """,uid,uid,uid,uid);
        for(var row:rows){
            String body=Objects.toString(row.remove("body"),"");
            row.put("score",InsightMatch.score(q,(String)row.get("title"),body));
            row.put("snippet",cut(body,180));
        }
        rows.sort(Comparator.comparingInt(r->-(int)r.get("score")));
        return rows.stream().limit(45).toList();
    }
    String material(long uid,String q,Long log){
        if(log==null){
            var rows=search(uid,q);
            if(rows.isEmpty())throw invalid("尚无资料");
            return Privacy.json(json,Map.of("question",q,"sources",rows));
        }
        var rows=db.queryForList("""
            select id,title,project_name,left(task_goal,600) goal,left(core_changes,1800) changes,
            left(problem_solution,1300) solution,left(verification_result,600) checks,left(markdown_content,1800) notes
            from dev_log where user_id=? and id=?
            """,uid,log);
        if(rows.isEmpty())throw invalid("记录不存在");
        return Privacy.json(json,rows.get(0));
    }
    long enqueue(long uid,String kind,String title,String material,String key){
        if(material.length()>30000)throw invalid("输入资料过长");
        var t=now();
        var ids=db.queryForList("""
            insert into studio_job(user_id,kind,title,material,period_key,created_at,updated_at)
            values(?,?,?,?,?,?,?) on conflict do nothing returning id
            """,Long.class,uid,kind,Privacy.mask(cut(title,160)),material,key,t,t);
        if(!ids.isEmpty())return ids.get(0);
        db.update("update studio_job set status='WAITING',attempts=0,created_at=?,updated_at=?,material=? where user_id=? and period_key=? and status='FAILED'",t,t,material,uid,key);
        return db.queryForObject("select id from studio_job where user_id=? and period_key=?",Long.class,uid,key);
    }
    String ranked(String text,String material){
        var candidates=new LinkedHashMap<String,String>();
        for(var row:parse(material).path("sources"))candidates.put(row.path("ref").asText(),row.path("title").asText());
        var list=parse(text);
        if(!list.isArray()||list.size()>8)throw invalid("无效搜索结果");
        var out=new StringBuilder();
        for(var row:list){
            String ref=field(row,"ref",25),title=candidates.remove(ref);
            if(title==null)throw invalid("无效来源");
            out.append("[").append(ref).append("] ").append(title).append("\n").append(field(row,"reason",180)).append("\n\n");
        }
        return list.isEmpty()?"未找到有依据的相关资料。":out.toString();
    }
    record Note(long entry,String body){}
    Note learn(long uid,long id,String text,String material){
        var result=parse(text);
        String title=field(result,"title",150),tags=field(result,"tags",200);
        String body="## 问题\n"+field(result,"problem",650)+"\n\n## 解决方法\n"+field(result,"solution",1500)
            +"\n\n## 验证与局限\n"+field(result,"check",600)+"\n\n## 选题判断\n"+field(result,"reason",300);
        long log=parse(material).path("id").asLong();
        var t=now();
        Long entry=db.queryForObject("""
            insert into knowledge_entry(user_id,source_type,source_id,title,markdown_content,project_name,tags,topic,review_at,created_at,updated_at)
            select user_id,'AI_DEV',id,?,?,project_name,?,'开发实践',?,?,? from dev_log where id=? and user_id=? returning id
            """,Long.class,title,body,tags,t.plusDays(7),t,t,log,uid);
        var terms=InsightMatch.terms(title+" "+tags);
        var others=db.queryForList("select id,title,tags from knowledge_entry where user_id=? and id<>? and not archived order by updated_at desc limit 500",uid,entry);
        for(var row:others)row.put("match",InsightMatch.overlap(terms,InsightMatch.terms(row.get("title")+" "+Objects.toString(row.get("tags"),""))));
        others.stream().filter(r->(int)r.get("match")>=20).sorted(Comparator.comparingInt(r->-(int)r.get("match"))).limit(3)
            .forEach(r->db.update("insert into knowledge_link(user_id,source_entry_id,target_entry_id,link_type,created_at) values(?,?,?,'AI_RELATED',?) on conflict do nothing",uid,entry,r.get("id"),t));
        if(result.path("worth").asBoolean(false)){
            var matches=db.queryForList("select title,tags from blog_post where user_id=? order by updated_at desc limit 500",uid);
            boolean duplicate=matches.stream().anyMatch(r->title.equalsIgnoreCase((String)r.get("title"))||InsightMatch.overlap(terms,InsightMatch.terms(r.get("title")+" "+Objects.toString(r.get("tags"),"")))>=75);
            if(!duplicate){
                enqueue(uid,"BLOG",title,Privacy.json(json,Map.of("topic",title,"sources",List.of(Map.of("ref","K-"+entry,"excerpt",body.split("## 选题判断")[0])))),"ARTICLE-"+id);
                body+="\n\n已加入博客草稿队列。";
            }else body+="\n\n存在相似文章，已跳过自动起草。";
        }
        return new Note(entry,body);
    }
    @Scheduled(fixedDelay=300000,initialDelay=65000)
    public void scan(){
        for(var user:db.queryForList("select s.* from insight_setting s join user_account u on u.id=s.user_id where u.enabled and s.since_at is not null")){
            long uid=(long)user.get("user_id");
            try{
                for(var row:db.queryForList("""
                    select c.id,c.project_key,left(c.prompt,500) goal,left(c.final_response,4000) answer,c.finished_at
                    from codex_task c where c.user_id=? and c.status='COMPLETED' and c.finished_at>=?
                    and nullif(trim(c.final_response),'') is not null and not exists
                    (select 1 from dev_log d where d.user_id=c.user_id and d.fingerprint='task-'||c.id)
                    order by c.id limit 10
                    """,uid,user.get("since_at"))){
                    String goal=Privacy.mask((String)row.get("goal")),answer=Privacy.mask((String)row.get("answer"));
                    db.update("""
                        insert into dev_log(user_id,fingerprint,title,project_name,task_goal,core_changes,markdown_content,source,occurred_at,created_at,updated_at)
                        values(?,?,?,?,?,?,?,'CODEX_TASK',?,?,?) on conflict do nothing
                        """,uid,"task-"+row.get("id"),cut(goal,120),row.get("project_key"),goal,answer,answer,row.get("finished_at"),now(),now());
                }
                var logs=db.queryForList("""
                    select id,title from dev_log d where user_id=? and created_at>=? and not exists
                    (select 1 from studio_job j where j.user_id=d.user_id and j.period_key='LEARN-'||d.id) order by id limit 2
                    """,uid,user.get("since_at"));
                for(var log:logs){
                    if(db.queryForObject("select count(*) from studio_job where user_id=? and status in ('WAITING','WORKING')",Integer.class,uid)>=4)break;
                    long id=(long)log.get("id");
                    enqueue(uid,"LEARN",(String)log.get("title"),material(uid,"",id),"LEARN-"+id);
                }
            }catch(RuntimeException ex){org.slf4j.LoggerFactory.getLogger(InsightService.class).warn("知识提炼检查失败 {}",ex.getClass().getSimpleName());}
        }
    }
    @Scheduled(cron="0 10 9 * * MON",zone="Asia/Shanghai")
    public void remind(){
        var day=now().toLocalDate();
        for(var r:db.queryForList("""
            select b.user_id,count(*) n from blog_post b join user_account u on u.id=b.user_id
            where u.enabled and b.status='PUBLISHED' and b.updated_at<? group by b.user_id
            """,day.minusDays(180).atStartOfDay())){
            long uid=(long)r.get("user_id");
            if(db.update("insert into insight_setting(user_id,reminded) values(?,?) on conflict(user_id) do update set reminded=excluded.reminded where insight_setting.reminded is distinct from excluded.reminded",uid,day)>0)
                messages.notify(uid,"博客维护提醒","有 "+r.get("n")+" 篇文章超过 180 天未更新，请在知识工坊核对。","EDITOR",false);
        }
    }
}

package com.personal.assistant.module.briefing;

import com.personal.assistant.common.response.ApiResponse;
import com.personal.assistant.common.security.SecurityContextHelper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import static com.personal.assistant.module.briefing.BriefService.*;

@RestController
@RequestMapping("/api/insights")
public class InsightController {
    private final JdbcTemplate db;
    private final InsightService service;
    public InsightController(JdbcTemplate db,InsightService service){this.db=db;this.service=service;}
    long uid(){return SecurityContextHelper.currentUserId();}
    @GetMapping
    public ApiResponse<?> home(){
        long u=uid();
        var out=new LinkedHashMap<String,Object>();
        out.put("automatic",db.queryForObject("select exists(select 1 from insight_setting where user_id=? and since_at is not null)",Boolean.class,u));
        out.put("logs",db.queryForList("""
            select d.id,d.project_name,d.title,d.occurred_at,j.status,j.entry_id from dev_log d
            left join studio_job j on j.user_id=d.user_id and j.period_key='LEARN-'||d.id
            where d.user_id=? order by d.occurred_at desc limit 60
            """,u));
        out.put("jobs",db.queryForList("""
            select j.id,j.title,j.status,j.kind,j.entry_id,j.created_at,j.result,a.draft_id,a.status as article
            from studio_job j left join studio_job a on a.user_id=j.user_id and a.period_key='ARTICLE-'||j.id
            where j.user_id=? and j.kind in ('LEARN','RECALL') order by j.id desc limit 40
            """,u));
        out.put("links",db.queryForList("""
            select a.title source,b.title target,a.id,b.id target_id from knowledge_link l
            join knowledge_entry a on l.source_entry_id=a.id and a.user_id=l.user_id and not a.archived
            join knowledge_entry b on l.target_entry_id=b.id and b.user_id=l.user_id and not b.archived
            where l.user_id=? order by l.id desc limit 40
            """,u));
        out.put("growth",db.queryForList("""
            select to_char(stamp,'YYYY-MM') period,count(*) filter(where kind=1) logs,count(*) filter(where kind=2) notes,
            count(*) filter(where kind=3) published from (
              select occurred_at stamp,1 kind from dev_log where user_id=?
              union all select created_at,2 from knowledge_entry where user_id=? and not archived
              union all select published_at,3 from blog_post where user_id=? and status='PUBLISHED'
            ) x where stamp is not null group by 1 order by 1 desc limit 12
            """,u,u,u));
        out.put("topics",db.queryForList("""
            select trim(tag) topic,count(*) n from (
              select tags from knowledge_entry where user_id=? and not archived union all
              select tags from dev_log where user_id=?
            ) x cross join lateral regexp_split_to_table(tags,'[,，]') tag where trim(tag)<>'' group by 1 order by 2 desc,1 limit 14
            """,u,u));
        var day=now().toLocalDate();
        out.put("trend",db.queryForList("""
            select day,sum(hits) hits from blog_reads r join blog_post b on b.id=r.post_id
            where b.user_id=? and day>=? group by day order by day
            """,u,day.minusDays(29)));
        var posts=db.queryForList("""
            select b.id,b.title,b.status,b.site,b.view_count,b.updated_at,b.status='PUBLISHED' and b.updated_at<? stale,
            coalesce(r.hits,0) recent,left(b.markdown_content,1400) excerpt from blog_post b left join lateral
            (select sum(hits) hits from blog_reads where post_id=b.id and day>=?) r on true
            where b.user_id=? order by recent desc,b.view_count desc,b.id desc limit 500
            """,day.minusDays(180).atStartOfDay(),day.minusDays(29),u);
        var sets=posts.stream().map(p->InsightMatch.terms((String)p.remove("excerpt"))).toList();
        var duplicates=new ArrayList<Object>();
        for(int i=0;i<posts.size()&&duplicates.size()<30;i++)for(int j=0;j<i&&duplicates.size()<30;j++){
            var a=posts.get(i);var b=posts.get(j);
            boolean same=((String)a.get("title")).strip().equalsIgnoreCase(((String)b.get("title")).strip());
            if(!same&&Math.min(sets.get(i).size(),sets.get(j).size())<8)continue;
            int score=same?100:InsightMatch.overlap(sets.get(i),sets.get(j));
            if(score>=75)duplicates.add(Map.of("a",a,"b",b,"score",score));
        }
        out.put("duplicates",duplicates);out.put("posts",posts);
        return ApiResponse.success(out);
    }
    @PutMapping("/automatic")
    public ApiResponse<?> automatic(@RequestParam boolean enabled){
        db.update("""
            insert into insight_setting(user_id,since_at) values(?,?)
            on conflict(user_id) do update set since_at=case when excluded.since_at is null then null else coalesce(insight_setting.since_at,excluded.since_at) end
            """,uid(),enabled?now():null);
        return ApiResponse.success();
    }
    @GetMapping("/search")
    public ApiResponse<?> search(@RequestParam String q){
        return ApiResponse.success(service.search(uid(),q).stream().filter(r->(int)r.get("score")>0).limit(20).toList());
    }
    @GetMapping("/source")
    public ApiResponse<?> source(@RequestParam String ref){
        long u=uid();
        if(!ref.matches("[KDB]-[0-9]{1,19}"))throw invalid("无效资料");
        var rows=db.queryForList(StudioMaterial.SOURCES+"select ref,title,left(body,20000) body from sources where ref=?",u,u,u,u,ref);
        if(rows.isEmpty())throw invalid("资料不存在");
        return ApiResponse.success(rows.get(0));
    }
    public record Request(String question,Long log,String material){}
    @PostMapping
    @Transactional
    public ApiResponse<?> run(@RequestBody Request input){
        long u=uid();String q=Objects.toString(input.question(),"").strip();
        String data=service.material(u,q,input.log());
        if(input.material()==null)return ApiResponse.success(Map.of("material",data));
        if(!data.equals(input.material()))throw invalid("资料变化，请重新预览");
        db.queryForObject("select id from user_account where id=? for update",Long.class,u);
        if(db.queryForObject("select count(*) from studio_job where user_id=? and status in ('WAITING','WORKING')",Integer.class,u)>=5)throw invalid("队列已满");
        if(input.log()==null){
            if(db.queryForObject("select count(*) from studio_job where user_id=? and material=? and kind='RECALL' and status in ('WAITING','WORKING')",Integer.class,u,data)>0)throw invalid("相同检索正在进行");
            return ApiResponse.success(service.enqueue(u,"RECALL",q,data,null));
        }
        return ApiResponse.success(service.enqueue(u,"LEARN",service.parse(data).path("title").asText(),data,"LEARN-"+input.log()));
    }
}

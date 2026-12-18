package com.personal.assistant.module.briefing;

import com.personal.assistant.module.blog.dto.BlogPostRequest;
import com.personal.assistant.module.blog.service.BlogService;
import com.personal.assistant.module.knowledge.dto.KnowledgeRequest;
import com.personal.assistant.module.knowledge.service.KnowledgeService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.scheduling.annotation.Scheduled;
import java.util.*;
import static com.personal.assistant.module.briefing.BriefService.*;

@Service
public class StudioService {
    private final JdbcTemplate db;
    private final BlogService blogs;
    private final KnowledgeService knowledge;
    private final StudioMaterial source;
    private final InsightService insights;
    public StudioService(JdbcTemplate db,BlogService blogs,KnowledgeService knowledge,StudioMaterial source,InsightService insights){
        this.insights=insights;
        this.db=db;this.blogs=blogs;this.knowledge=knowledge;this.source=source;
    }
    @Transactional
    public Long submit(long uid,StudioMaterial.Input input){
        var data=source.build(uid,input);
        if(!data.available()||!data.digest().equals(input.digest()))throw invalid("数据为空或已变化，请重新预览");
        db.queryForObject("select id from user_account where id=? for update",Long.class,uid);
        if(db.queryForObject("select count(*) from studio_job where user_id=? and status in ('WAITING','WORKING')",Integer.class,uid)>=5)
            throw invalid("已有五项任务在排队，请稍后再试");
        if(db.queryForObject("select count(*) from studio_job where user_id=? and kind=? and material=? and status in ('WAITING','WORKING')",
                Integer.class,uid,input.kind(),data.material())>0)throw invalid("相同任务正在处理");
        var t=now();
        return db.queryForObject("insert into studio_job(user_id,kind,title,material,created_at,updated_at) values(?,?,?,?,?,?) returning id",
                Long.class,uid,input.kind(),Privacy.mask(input.title().strip()),data.material(),t,t);
    }
    @Scheduled(fixedDelay=60000)
    public void expire(){
        var t=now();
        db.update("""
            update studio_job set status=case when attempts>=2 or created_at<? then 'FAILED' else 'WAITING' end,
            updated_at=?,lease=null where (status='WORKING' and updated_at<?) or (status='WAITING' and created_at<?)
            """,t.minusDays(1),t,t.minusMinutes(7),t.minusDays(1));
    }
    // Negative wire ids keep the existing brief relay and its limited credentials separate from brief runs.
    public Map<String,Object> claim(long uid){
        var list=db.queryForList("""
            with next_job as (select id from studio_job where user_id=? and status='WAITING' and attempts<2
              order by id for update skip locked limit 1)
            update studio_job s set status='WORKING',lease=?,attempts=attempts+1,updated_at=? from next_job j
              where s.id=j.id returning -s.id as id,s.lease,s.kind,s.material,s.created_at::date as day
            """,uid,UUID.randomUUID().toString(),now());
        return list.isEmpty()?Map.of():list.get(0);
    }
    @Transactional
    public String finish(long uid,Worker w){
        if(w.lease()==null||w.id()==null||w.id()>=0)throw invalid("缺少凭证");
        var rows=db.queryForList("select kind,title,attempts,material from studio_job where user_id=? and id=? and status='WORKING' and lease=? for update",
                uid,-w.id(),w.lease());
        if(rows.isEmpty())return "STALE";
        var job=rows.get(0);
        if("failed".equals(w.action())){
            String status=(int)job.get("attempts")>=2?"FAILED":"WAITING";
            db.update("update studio_job set status=?,lease=null,updated_at=? where id=? and user_id=?",status,now(),-w.id(),uid);
            return status;
        }
        String text=Privacy.mask(w.content());
        if(!"complete".equals(w.action())||text==null||text.isBlank()||text.length()>6000||text.contains("![")
            ||w.tokens()==null||w.tokens()<0||w.tokens()>10000000)throw invalid("无效的分析结果");
        Long draft=null;
        if("RECALL".equals(job.get("kind")))text=insights.ranked(text,(String)job.get("material"));
        if("LEARN".equals(job.get("kind"))){
            var note=insights.learn(uid,-w.id(),text,(String)job.get("material"));
            db.update("update studio_job set entry_id=? where id=? and user_id=?",note.entry(),-w.id(),uid);
            text=note.body();
        }
        if("BLOG".equals(job.get("kind"))){
            String title=(String)job.get("title"),summary=InsightService.cut(text,150),tags="技术笔记",seo=summary;
            if(text.startsWith("{")){
                var data=insights.parse(text);
                summary=insights.field(data,"summary",300);tags=insights.field(data,"tags",180);
                seo=insights.field(data,"seo",180);text=insights.field(data,"body",4900);
            }
            draft=blogs.create(uid,new BlogPostRequest(title,"studio-"+UUID.randomUUID(),summary,
                    text,null,"技术笔记",tags,false,title,seo,"WORK"));
        }
        db.update("update studio_job set status='DONE',result=?,tokens=?,draft_id=?,updated_at=?,lease=null where id=? and user_id=?",
                text,w.tokens(),draft,now(),-w.id(),uid);
        return "DONE";
    }
    @Transactional
    public Long collect(long uid,long id){
        var rows=db.queryForList("select title,result,entry_id from studio_job where user_id=? and id=? and status='DONE' for update",uid,id);
        if(rows.isEmpty())throw invalid("结果不可用");
        var row=rows.get(0);
        if(row.get("entry_id")!=null)return (Long)row.get("entry_id");
        long entry=knowledge.create(uid,new KnowledgeRequest((String)row.get("title"),(String)row.get("result"),"AI 整理",null,"AI 分析",null,7));
        db.update("update studio_job set entry_id=? where user_id=? and id=?",entry,uid,id);
        return entry;
    }
}

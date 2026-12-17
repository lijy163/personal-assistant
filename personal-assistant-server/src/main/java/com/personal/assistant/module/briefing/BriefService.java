package com.personal.assistant.module.briefing;

import com.personal.assistant.common.exception.*;
import com.personal.assistant.module.reminder.service.NotificationService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;

@Service
public class BriefService {
    static final ZoneId ZONE=ZoneId.of("Asia/Shanghai");
    private final JdbcTemplate db;
    private final BriefMaterial material;
    private final NotificationService notifications;
    public BriefService(JdbcTemplate db,BriefMaterial material,NotificationService notifications){
        this.db=db; this.material=material; this.notifications=notifications;
    }
    static BusinessException invalid(String s){return new BusinessException(ErrorCode.VALIDATION_ERROR,s);}
    static LocalDateTime now(){return LocalDateTime.now(ZONE);}
    public record Settings(String atTime,boolean enabled,String prompt,List<String> sources,Long channelId,boolean fallback){}
    public record Worker(String action,Long id,String lease,String content,Integer tokens){}
    static void validate(String kind,Settings s){
        if(!BriefMaterial.SOURCES.containsKey(kind)||s.atTime()==null||!s.atTime().matches("(?:[01]\\d|2[0-3]):[0-5]\\d")
            ||s.prompt()==null||s.prompt().isBlank()||s.prompt().length()>1200||s.sources()==null||s.sources().isEmpty()
            ||s.sources().size()>3||!BriefMaterial.SOURCES.get(kind).containsAll(s.sources())
            ||new HashSet<>(s.sources()).size()!=s.sources().size()) throw invalid("请检查时间、提示词和数据源");
    }
    @Transactional
    public void configure(long uid,String kind,Settings s){
        validate(kind,s);
        if(s.channelId()!=null && db.queryForObject("select count(*) from notification_channel where user_id=? and id=? and enabled",Integer.class,uid,s.channelId())!=1)
            throw invalid("通道不可用");
        if(db.update("""
            update brief_profile set at_time=?,enabled=?,prompt=?,sources=?,channel_id=?,fallback=?
            where user_id=? and kind=?
            """,s.atTime(),s.enabled(),s.prompt().strip(),String.join(",",s.sources()),s.channelId(),s.fallback(),uid,kind)!=1)
            throw invalid("任务不存在");
        db.update("""
            update brief_run set status='CANCELLED',updated_at=?,lease=null,reason='配置变更，原任务已取消'
            where user_id=? and kind=? and status in ('WAITING','WORKING')
            """,now(),uid,kind);
    }
    public void enqueue(long uid,String kind,boolean preview){
        var at=now();
        if(preview && db.queryForObject("select count(*) from brief_run where user_id=? and preview and created_at>?",Integer.class,uid,at.minusMinutes(10))>=6)
            throw invalid("预览频率过高，请稍后再试");
        if(db.update("""
            insert into brief_run(user_id,kind,day,preview,created_at,updated_at)
            select user_id,kind,?,?,?,? from brief_profile where user_id=? and kind=? and (enabled or ?)
            on conflict do nothing
            """,at.toLocalDate(),preview,at,at,uid,kind,preview)==0) throw invalid("任务已暂停或今天已执行，请查看记录");
    }
    @Scheduled(fixedDelay=60000,initialDelay=15000)
    public void scan(){
        var t=now();
        db.update("""
            insert into brief_run(user_id,kind,day,created_at,updated_at)
            select user_id,kind,?,?,? from brief_profile where enabled
            and (cast(? as date)+cast(at_time as time)) between ? and ? on conflict do nothing
            """,t.toLocalDate(),t,t,t.toLocalDate(),t.minusMinutes(30),t);
        db.update("""
            update brief_run set status='WAITING',lease=null,updated_at=?,reason='本机超时，等待重试'
            where status='WORKING' and updated_at<? and attempts<2
            """,t,t.minusMinutes(6));
        db.update("update brief_run set status='UNKNOWN',reason='推送超时，请人工核对' where status='SENDING' and updated_at<?",t.minusMinutes(5));
        for(var row: db.queryForList("""
            select r.*,p.fallback,p.sources from brief_run r join brief_profile p using(user_id,kind)
            where r.status in ('WAITING','WORKING') and (r.created_at<? or (r.attempts>=2 and r.status='WAITING')) limit 25
            """,t.minusMinutes(15))){
            long id=(long)row.get("id"),uid=(long)row.get("user_id");
            try {
                if(!(boolean)row.get("fallback") || (boolean)row.get("preview") || !row.get("day").toString().equals(t.toLocalDate().toString())){
                    fail(uid,id,"本机未及时完成，未发送");
                    continue;
                }
                String text=build(row);
                if("TECH".equals(row.get("kind"))&&!text.contains("https://")){fail(uid,id,"近七天暂无可核实资讯");continue;}
                complete(uid,id,null,"服务器基础版 · 本机未及时完成\n\n"+text,0);
            } catch(Exception ex){fail(uid,id,"备用数据获取失败");}
        }
    }
    private void fail(long uid,long id,String reason){
        db.update("update brief_run set status='FAILED',reason=?,updated_at=?,lease=null where user_id=? and id=? and status in ('WORKING','WAITING')",reason,now(),uid,id);
    }
    String build(Map<String,Object> r){
        return material.build((long)r.get("user_id"),(String)r.get("kind"),LocalDate.parse(r.get("day").toString()),(String)r.get("sources"));
    }
    @Transactional
    public Map<String,Object> claim(long uid){
        var t=now();
        db.update("update brief_profile set last_seen=? where user_id=?",t,uid);
        String lease=UUID.randomUUID().toString();
        var list=db.queryForList("""
            with candidate as (
              select id from brief_run where user_id=? and day=? and status='WAITING' and attempts<2
              order by preview,id for update skip locked limit 1
            )
            update brief_run r set status='WORKING',lease=?,attempts=attempts+1,updated_at=?
            from candidate c,brief_profile p where r.id=c.id and r.user_id=p.user_id and p.kind=r.kind and (p.enabled or r.preview)
            returning r.id,r.user_id,r.day,r.kind,r.lease,p.title,p.prompt,p.sources,r.preview
            """,uid,t.toLocalDate(),lease,t);
        if(list.isEmpty())return Map.of();
        var job=list.get(0);
                String extra="";
        if(!"TECH".equals(job.get("kind"))){
            try{extra=material.butler().daily(uid,t.toLocalDate());}
            catch(RuntimeException ex){extra="个性化参考暂不可用";}
        }
        job.put("material",Privacy.mask(build(job))+extra);
        job.put("prompt",Privacy.mask((String)job.get("prompt")));
        job.remove("user_id");
        return job;
    }
    public String complete(long uid,long id,String lease,String content,int tokens){
        if(content==null||content.isBlank()||content.length()>12000||tokens<0||tokens>10000000)throw invalid("结果格式错误");
        var t=now();
        var rows=db.queryForList("""
            update brief_run r set status=case when r.preview then 'PREVIEW' else 'SENDING' end,
            origin=?,result=?,tokens=?,updated_at=?,lease=null,reason=null
            from brief_profile p where p.user_id=r.user_id and p.kind=r.kind and (p.enabled or r.preview)
            and r.user_id=? and r.id=? and r.day=? and
            ((? and r.status in ('WAITING','WORKING')) or (r.status='WORKING' and r.lease=?))
            returning r.kind,r.preview,p.title,p.channel_id
            """,lease==null?"SERVER":"CODEX",content,tokens,t,uid,id,t.toLocalDate(),lease==null,lease);
        if(rows.isEmpty())return "STALE";
        var r=rows.get(0);
        if((boolean)r.get("preview"))return "PREVIEW";
        return dispatch(uid,id,r,content);
    }
    private String dispatch(long uid,long id,Map<String,Object> r,String content){
        String status="SENT",reason=null;
        String title=r.get("title")+"｜"+now().toLocalDate();
        try{
            if(r.get("channel_id")==null){
                db.update("insert into notification_log(user_id,title,content,category,success,message,created_at) values(?,?,?,?,true,'仅站内',?)",uid,title,content,r.get("kind"),now());
                status="INBOX";
            } else {
                notifications.sendCategorized(uid,null,(Long)r.get("channel_id"),title,content,(String)r.get("kind"));
            }
        } catch(BusinessException e){
            status=e instanceof NotificationService.Rejected || e.getErrorCode()==ErrorCode.BUSINESS_ERROR ? "REJECTED":"UNKNOWN";
            reason=e.getMessage();
        } catch(Exception e){status="UNKNOWN"; reason="结果不明，请核对通知日志";}
        db.update("update brief_run set status=?,reason=?,updated_at=? where id=? and user_id=?",status,reason,now(),id,uid);
        return status;
    }
    public String retry(long uid,long id){
        var t=now();
        if(db.update("""
            update brief_run r set status='WAITING',attempts=0,updated_at=?,created_at=?,reason=null
            from brief_profile p where r.user_id=? and r.id=? and r.day=? and r.status in ('FAILED','CANCELLED')
            and p.user_id=r.user_id and p.kind=r.kind and (p.enabled or r.preview)
            """,t,t,uid,id,t.toLocalDate())==1)return "WAITING";
        var rows=db.queryForList("""
            update brief_run r set status='SENDING',updated_at=? from brief_profile p
            where r.id=? and r.user_id=? and r.day=? and r.status='REJECTED' and p.enabled
            and p.user_id=r.user_id and p.kind=r.kind returning r.kind,r.result,p.title,p.channel_id
            """,t,id,uid,t.toLocalDate());
        if(rows.isEmpty())throw invalid("只能重试当天明确失败且仍启用的任务");
        return dispatch(uid,id,rows.get(0),(String)rows.get(0).get("result"));
    }
    public String finish(long uid,Worker w){
        if(w.id()==null||w.lease()==null||w.lease().isBlank())throw invalid("缺少领取凭证");
        if("failed".equals(w.action())){
            return db.update("""
              update brief_run set status='WAITING',lease=null,reason='本机生成失败',updated_at=?
              where id=? and user_id=? and status='WORKING' and lease=?
              """,now(),w.id(),uid,w.lease())==1?"RECORDED":"STALE";
        }
        if(!"complete".equals(w.action())) throw invalid("无效操作");
        return complete(uid,w.id(),w.lease(),Privacy.mask(w.content()),w.tokens()==null?0:w.tokens());
    }
}

package com.personal.assistant.module.briefing;

import com.personal.assistant.module.reminder.service.NotificationService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.time.*;
import java.util.*;
import static com.personal.assistant.module.briefing.BriefService.*;

@Component
public record ButlerScheduler(JdbcTemplate db,ButlerData data,NotificationService notifications) {
    static LocalDateTime due(String kind,LocalDate day){
        if(kind.equals("WEEKLY"))return day.with(DayOfWeek.SUNDAY).atTime(21,0);
        var start=ButlerData.span(kind,day).start();
        return start.atTime(9,switch(kind){case "MONTHLY"->0;case "QUARTERLY"->15;default->30;});
    }
    @Scheduled(fixedDelay=60000,initialDelay=40000)
    public void scan(){
        var t=now();
        for(var setting:db.queryForList("select s.* from assistant_setting s join user_account u on s.user_id=u.id where u.enabled")){
            long uid=(long)setting.get("user_id");
            try{
                var created=((java.sql.Timestamp)setting.get("created_at")).toLocalDateTime();
                for(String kind:ButlerData.PERIODS.keySet()){
                    if(!Boolean.TRUE.equals(setting.get(kind.toLowerCase(Locale.ROOT))))continue;
                    var slot=due(kind,t.toLocalDate());
                    if(slot.isAfter(t))slot=due(kind,t.toLocalDate().minusDays(kind.equals("WEEKLY")?7:1));
                    if(slot.isAfter(t)||slot.isBefore(created)||slot.isBefore(t.minusHours(24)))continue;
                    var period=ButlerData.span(kind,slot.toLocalDate().minusDays(1));
                    String key=kind+"-"+period.start();
                    if(Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from studio_job where user_id=? and period_key=?)",Boolean.class,uid,key)))continue;
                    db.update("""
                      insert into studio_job(user_id,kind,period_key,title,material,created_at,updated_at,delivery)
                      values(?,'REPORT',?,?,?,?,?,'PENDING') on conflict do nothing
                      """,uid,key,period.title(kind),data.report(uid,kind,period),t,t);
                }
                deliver(uid,(boolean)setting.get("push"));
                if((boolean)setting.get("alerts"))alerts(uid,created,t);
            }catch(RuntimeException e){
                org.slf4j.LoggerFactory.getLogger(ButlerScheduler.class).warn("管家任务检查失败 {}",e.getClass().getSimpleName());
            }
        }
    }
    private void deliver(long uid,boolean push){
        db.update("update studio_job set delivery='UNKNOWN' where user_id=? and delivery='SENDING' and updated_at<?",uid,now().minusMinutes(10));
        for(var row:db.queryForList("""
            update studio_job set delivery='SENDING',updated_at=? where user_id=? and kind='REPORT' and status='DONE'
              and delivery='PENDING' returning id,title,material
            """,now(),uid)){
            String state;
            try{
                var stats=data.json().readTree((String)row.get("material")).path("本期").path("统计");
                String summary="完成事项 "+stats.path("完成事项").asInt()+" 项，学习 "+stats.path("学习分钟").asInt()
                    +" 分钟，开发记录 "+stats.path("开发记录").asInt()+" 条，打卡 "+stats.path("打卡次数").asInt()+" 次。\n\n详细分析请查看个人 AI 管家的综合报告。";
                state=notify(uid,(String)row.get("title"),summary,"REPORT",push);
            }catch(Exception e){state="UNKNOWN";}
            db.update("update studio_job set delivery=? where id=? and user_id=?",state,row.get("id"),uid);
        }
    }
    private String notify(long uid,String title,String body,String category,boolean push){
        Long channel=push?db.queryForObject("""
           select min(c.id) from brief_profile p join notification_channel c on c.user_id=p.user_id and c.id=p.channel_id
           where p.user_id=? and p.enabled and c.enabled and c.channel_type='SERVER_CHAN'
           """,Long.class,uid):null;
        if(channel!=null){
            try{notifications.sendCategorized(uid,null,channel,title,body,category);return "SENT";}
            catch(RuntimeException e){return "UNKNOWN";}
        }
        db.update("insert into notification_log(user_id,title,content,category,success,message,created_at) values(?,?,?,?,true,'仅站内',?)",
            uid,title,body,category,now());
        return "INBOX";
    }
    void alerts(long uid,LocalDateTime created,LocalDateTime t){
        var flags=db.queryForMap("""
            select (exists(select 1 from brief_profile where user_id=? and enabled)
             and coalesce((select max(last_seen) from brief_profile where user_id=?),?)<?) as offline,
             exists(select 1 from studio_job where user_id=? and status in ('WAITING','WORKING') and created_at<?) as backlog,
             (exists(select 1 from studio_job where user_id=? and (status='FAILED' or delivery='UNKNOWN') and updated_at>=?)
             or exists(select 1 from brief_run where user_id=? and not preview and (status in ('FAILED','UNKNOWN','REJECTED') or origin='SERVER') and updated_at>=?)) as failed
            """,uid,uid,created,t.minusMinutes(30),uid,t.minusMinutes(15),uid,t.minusHours(1).isAfter(created)?t.minusHours(1):created,uid,t.minusHours(1).isAfter(created)?t.minusHours(1):created);
        for(String key:List.of("offline","backlog","failed")){
            String name=switch(key){case "offline"->"本机 Codex 超过 30 分钟未连接";case "backlog"->"AI 任务等待超过 15 分钟";default->"AI 任务失败、降级或回执异常";};
            if(key.equals("failed")&&!Boolean.TRUE.equals(flags.get(key))){
                db.update("delete from assistant_incident where user_id=? and kind=?",uid,key);continue;
            }
            if(Boolean.TRUE.equals(flags.get(key))){
                if(db.update("insert into assistant_incident(user_id,kind,started_at) values(?,?,?) on conflict do nothing",uid,key,t)==1)
                    notify(uid,name,"请检查本机网络、登录状态和 AI 任务记录。同一异常持续期间不重复通知。","AI_ALERT",true);
            }else if(!key.equals("failed")&&db.update("delete from assistant_incident where user_id=? and kind=?",uid,key)==1){
                notify(uid,"AI 服务恢复",key.equals("offline")?"本机已恢复连接。":"队列积压已解除。","AI_ALERT",true);
            }
        }
    }
}

package com.personal.assistant.module.briefing;

import com.personal.assistant.common.response.ApiResponse;
import com.personal.assistant.common.security.SecurityContextHelper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;
import static com.personal.assistant.module.briefing.BriefService.*;

@RestController
@RequestMapping("/api/butler")
public class ButlerController {
    private final JdbcTemplate db;
    private final ButlerData data;
    public ButlerController(JdbcTemplate db,ButlerData data){this.db=db;this.data=data;}
    private long uid(){return SecurityContextHelper.currentUserId();}
    private void ensure(long uid){
        db.update("insert into assistant_setting(user_id,created_at) values(?,?) on conflict do nothing",uid,now());
    }
    public record Settings(boolean daily,boolean alerts,boolean weekly,boolean monthly,boolean quarterly,boolean yearly,boolean push){}
    public record Memory(Long id,String kind,String body,boolean enabled){}
    public record Generation(ButlerData.Question question,String period,LocalDate anchor,String preview){}
    @GetMapping
    public ApiResponse<?> home(){
        long uid=uid();ensure(uid);
        var result=new LinkedHashMap<String,Object>();
        result.put("settings",db.queryForMap("select daily,alerts,weekly,monthly,quarterly,yearly,push from assistant_setting where user_id=?",uid));
        result.put("memory",db.queryForList("select id,kind,body,enabled from assistant_memory where user_id=? order by updated_at desc",uid));
        result.put("jobs",db.queryForList("""
            select id,kind,title,status,created_at,updated_at,delivery,period_key,parent_id from studio_job
            where user_id=? and kind in ('REPORT','CHAT') order by id desc limit 300
            """,uid));
        result.put("issues",db.queryForList("select kind,started_at from assistant_incident where user_id=?",uid));
        result.put("lastSeen",db.queryForObject("select max(last_seen) from brief_profile where user_id=?",LocalDateTime.class,uid));
        result.put("failures",db.queryForList("select id,kind,title from studio_job where user_id=? and status='FAILED' order by id desc limit 15",uid));
        return ApiResponse.success(result);
    }
    @PutMapping("/settings")
    public ApiResponse<?> settings(@RequestBody Settings s){
        long uid=uid();ensure(uid);
        db.update("update assistant_setting set daily=?,alerts=?,weekly=?,monthly=?,quarterly=?,yearly=?,push=? where user_id=?",
            s.daily(),s.alerts(),s.weekly(),s.monthly(),s.quarterly(),s.yearly(),s.push(),uid);
        if(!s.alerts())db.update("delete from assistant_incident where user_id=?",uid);
        return ApiResponse.success();
    }
    @Transactional
    @PostMapping("/memory")
    public ApiResponse<?> remember(@RequestBody Memory m){
        long uid=uid();
        if(m.kind()==null||!Set.of("偏好","目标","规则","背景").contains(m.kind())||m.body()==null||m.body().isBlank()||m.body().length()>300)
            throw invalid("请填写 1 至 300 字记忆");
        String body=Privacy.mask(m.body().strip());
        if(!body.equals(m.body().strip()))throw invalid("记忆中可能包含敏感信息，请移除后保存");
        if(m.id()==null){
            db.queryForObject("select id from user_account where id=? for update",Long.class,uid);
            if(db.queryForObject("select count(*) from assistant_memory where user_id=?",Integer.class,uid)>=30)throw invalid("最多保存 30 条记忆");
            db.update("insert into assistant_memory(user_id,kind,body,enabled,updated_at) values(?,?,?,?,?)",uid,m.kind(),body,m.enabled(),now());
        }else if(db.update("update assistant_memory set kind=?,body=?,enabled=?,updated_at=? where id=? and user_id=?",m.kind(),body,m.enabled(),now(),m.id(),uid)!=1)
            throw invalid("未找到记忆");
        return ApiResponse.success();
    }
    @DeleteMapping("/memory/{id}")
    public ApiResponse<?> forget(@PathVariable long id){
        if(db.update("delete from assistant_memory where id=? and user_id=?",id,uid())!=1)throw invalid("未找到记忆");
        return ApiResponse.success();
    }
    @Transactional
    @PostMapping("/generate")
    public ApiResponse<?> generate(@RequestBody Generation input){
        long uid=uid();
        String text,title,kind;
        Long parent=null;
        if(input.question()!=null){
            kind="CHAT";text=data.context(uid,input.question());title=Privacy.mask(input.question().question());parent=input.question().parent();
        }else{
            if(input.anchor()==null||input.anchor().isAfter(now().toLocalDate())||input.anchor().isBefore(LocalDate.of(2000,1,1))||input.period()==null)
                throw invalid("请选择报告日期");
            var period=ButlerData.span(input.period(),input.anchor());
            kind="REPORT";title=period.title(input.period());text=data.report(uid,input.period(),period);
        }
        if(text.length()>30000)throw invalid("素材过长，请缩小范围");
        if(input.preview()==null)return ApiResponse.success(Map.of("material",text));
        if(!input.preview().equals(text))throw invalid("数据已变化，请重新预览");
        db.queryForObject("select id from user_account where id=? for update",Long.class,uid);
        if(db.queryForObject("select count(*) from studio_job where user_id=? and status in ('WAITING','WORKING') and period_key is null",Integer.class,uid)>=5)
            throw invalid("队列已满，请稍后再试");
        if(db.queryForObject("select count(*) from studio_job where user_id=? and material=? and status in ('WAITING','WORKING')",Integer.class,uid,text)>0)
            throw invalid("同一任务已在队列中");
        var t=now();
        return ApiResponse.success(db.queryForObject("""
            insert into studio_job(user_id,kind,title,parent_id,material,created_at,updated_at) values(?,?,?,?,?,?,?) returning id
            """,Long.class,uid,kind,title,parent,text,t,t));
    }
    @PostMapping("/retry/{id}")
    public ApiResponse<?> retry(@PathVariable long id){
        if(db.update("update studio_job set attempts=0,created_at=?,updated_at=?,status='WAITING',lease=null where user_id=? and id=? and status='FAILED'",now(),now(),uid(),id)!=1)
            throw invalid("只能重试明确失败的任务");
        return ApiResponse.success();
    }
}

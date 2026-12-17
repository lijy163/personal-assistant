package com.personal.assistant.module.briefing;

import com.personal.assistant.common.response.ApiResponse;
import com.personal.assistant.common.security.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
public class BriefController {
    private final JdbcTemplate db;
    private final BriefService service;
    private final StudioService studio;
    public BriefController(JdbcTemplate db,BriefService service,StudioService studio){
        this.db=db;this.service=service;this.studio=studio;
    }
    private long uid(){return SecurityContextHelper.currentUserId();}

    @PostMapping(PatAuthenticationFilter.BRIEF_PATH)
    @PreAuthorize("hasAuthority('brief:worker')")
    public ApiResponse<?> work(@RequestBody BriefService.Worker body){
        long owner=uid();
        if("claim".equals(body.action())){
            var job=service.claim(owner);
            return ApiResponse.success(job.isEmpty()?studio.claim(owner):job);
        }
        return ApiResponse.success(body.id()!=null&&body.id()<0?studio.finish(owner,body):service.finish(owner,body));
    }
    @GetMapping("/api/briefs")
    public ApiResponse<?> dashboard(){
        long uid=uid();
        return ApiResponse.success(Map.of(
            "profiles",db.queryForList("select kind,title,at_time,enabled,prompt,sources,channel_id,fallback,last_seen from brief_profile where user_id=? order by at_time",uid),
            "channels",db.queryForList("select id,name,channel_type from notification_channel where enabled and user_id=? order by id",uid),
            "runs",db.queryForList("""
                select id,kind,day,status,preview,created_at,updated_at,origin,result,reason,tokens,attempts
                from brief_run where user_id=? order by id desc limit 100
                """,uid),
            "usage",db.queryForMap("select coalesce(sum(tokens),0) tokens,count(*) filter(where origin='CODEX') jobs from brief_run where user_id=? and day>=?",uid,BriefService.now().toLocalDate().minusDays(29)),
            "news",db.queryForList("select source,max(published) published,max(fetched) fetched,count(*) total from brief_news where published>=? group by source",BriefService.now().toLocalDate().minusDays(6).atStartOfDay())));
    }
    @PutMapping("/api/briefs/{kind}")
    public ApiResponse<?> save(@PathVariable String kind,@RequestBody BriefService.Settings settings){
        service.configure(uid(),kind,settings); return ApiResponse.success();
    }
    @PostMapping("/api/briefs/{kind}/run")
    public ApiResponse<?> run(@PathVariable String kind,@RequestParam(defaultValue="true") boolean preview){
        service.enqueue(uid(),kind,preview);return ApiResponse.success();
    }
    @PostMapping("/api/briefs/retry/{id}")
    public ApiResponse<?> retry(@PathVariable long id){return ApiResponse.success(service.retry(uid(),id));}

    @GetMapping("/api/messages")
    public ApiResponse<?> messages(@RequestParam(defaultValue="") String category,@RequestParam(defaultValue="") String query,
            @RequestParam(defaultValue="ALL") String filter,@RequestParam(defaultValue="1") int page){
        long uid=uid();
        String where="""
             from notification_log n left join notification_channel c on n.channel_id=c.id and n.user_id=c.user_id
             where n.user_id=? and (?='' or n.category=?) and
             (?='ALL' or (rtrim(?)='UNREAD' and n.read_at is null) or (?='FAILED' and not n.success))
             and position(lower(?) in lower(concat(n.title,' ',n.content,' ',c.name)))>0
            """;
        Object[] args={uid,category,category,filter,filter,filter,query.trim()};
        int offset=Math.max(0,Math.min(page-1,100000))*20;
        return ApiResponse.success(Map.of(
            "items",db.queryForList("""
                select n.id,n.title,n.content,n.category,n.success,n.created_at,n.read_at,c.name channel,
                case when n.category='HISTORY' then null else n.message end receipt
                """+where+" order by n.id desc limit 20 offset "+offset,args),
            "total",db.queryForObject("select count(*)"+where,Long.class,args),
            "unread",db.queryForObject("select count(*) from notification_log where user_id=? and read_at is null",Long.class,uid)));
    }
    @GetMapping("/api/messages/{id}")
    public ApiResponse<?> message(@PathVariable long id){
        var rows=db.queryForList("""
            select n.id,n.title,n.content,n.category,n.success,n.created_at,n.read_at,c.name channel,
              case when n.category='HISTORY' then null else n.message end receipt
            from notification_log n left join notification_channel c on c.id=n.channel_id and c.user_id=n.user_id
            where n.id=? and n.user_id=?
            """,id,uid());
        if(rows.isEmpty())throw BriefService.invalid("消息不存在或不可访问");
        return ApiResponse.success(rows.get(0));
    }
    @PostMapping("/api/messages/{id}/read")
    public ApiResponse<?> read(@PathVariable long id){
        db.update("update notification_log set read_at=? where user_id=? and id=? and read_at is null",BriefService.now(),uid(),id);
        return ApiResponse.success();
    }
    @PostMapping("/api/messages/read-all")
    public ApiResponse<?> readAll(){
        db.update("update notification_log set read_at=? where user_id=? and read_at is null",BriefService.now(),uid());
        return ApiResponse.success();
    }
}

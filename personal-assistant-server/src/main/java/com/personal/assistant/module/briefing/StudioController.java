package com.personal.assistant.module.briefing;

import com.personal.assistant.common.response.ApiResponse;
import com.personal.assistant.common.security.SecurityContextHelper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import static com.personal.assistant.module.briefing.BriefService.invalid;

@RestController
@RequestMapping("/api/studio")
public class StudioController {
    private final JdbcTemplate db;
    private final StudioMaterial source;
    private final StudioService service;
    public StudioController(JdbcTemplate db,StudioMaterial source,StudioService service){
        this.db=db;this.source=source;this.service=service;
    }
    private long uid(){return SecurityContextHelper.currentUserId();}
    @GetMapping("/sources")
    public ApiResponse<?> sources(@RequestParam(defaultValue="") String q){return ApiResponse.success(source.find(uid(),q.strip()));}
    @PostMapping("/preview")
    public ApiResponse<?> preview(@RequestBody StudioMaterial.Input input){return ApiResponse.success(source.build(uid(),input));}
    @PostMapping
    public ApiResponse<?> create(@RequestBody StudioMaterial.Input input){return ApiResponse.success(service.submit(uid(),input));}
    @GetMapping
    public ApiResponse<?> list(){
        return ApiResponse.success(Map.of("jobs",db.queryForList("""
            select id,kind,title,status,created_at,updated_at,draft_id,entry_id,tokens from studio_job
            where user_id=? and kind not in ('CHAT','REPORT','CLOSE','SORT','LEARN','RECALL') order by id desc limit 100
            """,uid()),"online",Boolean.TRUE.equals(db.queryForObject(
            "select coalesce(max(last_seen)>?,false) from brief_profile where user_id=?",Boolean.class,BriefService.now().minusMinutes(8),uid()))));
    }
    @GetMapping("/{id}")
    public ApiResponse<?> get(@PathVariable long id){
        var rows=db.queryForList("select id,kind,title,material,result,status,created_at,draft_id,entry_id,tokens,parent_id,delivery,period_key from studio_job where id=? and user_id=?",id,uid());
        if(rows.isEmpty())throw invalid("记录不存在");
        return ApiResponse.success(rows.get(0));
    }
    @PostMapping("/{id}/collect")
    public ApiResponse<?> collect(@PathVariable long id){return ApiResponse.success(service.collect(uid(),id));}
    @DeleteMapping("/{id}")
    public ApiResponse<?> remove(@PathVariable long id){
        if(db.update("delete from studio_job where id=? and user_id=? and period_key is null",id,uid())!=1)throw invalid("记录不存在");
        return ApiResponse.success();
    }
}

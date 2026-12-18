package com.personal.assistant.module.briefing;

import com.personal.assistant.common.response.ApiResponse;
import com.personal.assistant.common.security.SecurityContextHelper;
import com.personal.assistant.common.exception.*;
import com.personal.assistant.module.blog.dto.BlogPostRequest;
import com.personal.assistant.module.blog.service.BlogService;
import com.personal.assistant.module.knowledge.dto.KnowledgeRequest;
import com.personal.assistant.module.knowledge.service.KnowledgeService;
import com.personal.assistant.module.quicknote.dto.QuickNoteCreateRequest;
import com.personal.assistant.module.quicknote.service.QuickNoteService;
import jakarta.servlet.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import static com.personal.assistant.module.briefing.BriefService.invalid;

@RestController
@RequestMapping("/api/platform")
public class PlatformController {
    private final JdbcTemplate db;
    private final QuickNoteService notes;
    private final KnowledgeService knowledge;
    private final BlogService blogs;
    private final SlowSamples samples;
    public PlatformController(JdbcTemplate db,QuickNoteService notes,KnowledgeService knowledge,BlogService blogs,SlowSamples samples){
        this.db=db;this.notes=notes;this.knowledge=knowledge;this.blogs=blogs;this.samples=samples;
    }
    private long uid(){return SecurityContextHelper.currentUserId();}
    @ModelAttribute
    public void secure(HttpServletRequest req,HttpServletResponse res){
        res.setHeader("Cache-Control","no-store");
        if("80".equals(req.getHeader("X-PA-Port"))||req.getAttribute("sessionId")==null)
            throw new BusinessException(ErrorCode.FORBIDDEN,"请通过 SSH 或 HTTPS 登录后操作");
    }
    @GetMapping
    public ApiResponse<?> home(HttpServletRequest req){
        var sessions=db.queryForList("""
            select s.id,s.device,s.created_at,s.seen_at,s.expires_at,s.id=? as mine
            from login_session s join user_account u on u.id=s.user_id and u.auth_version=s.version
            where s.user_id=? and s.expires_at>now() order by mine desc,s.seen_at desc
            """,req.getAttribute("sessionId"),uid());
        return ApiResponse.success(Map.of("sessions",sessions,"slow",samples.snapshot()));
    }
    @DeleteMapping("/sessions/{id}")
    public ApiResponse<?> revoke(@PathVariable String id,HttpServletRequest req){
        var mine=req.getAttribute("sessionId");
        int n;
        if(id.equals("others"))n=db.update("delete from login_session where user_id=? and id<>?",uid(),mine);
        else{
            UUID target;
            try{target=UUID.fromString(id);}catch(IllegalArgumentException e){throw invalid("设备不存在");}
            n=db.update("delete from login_session where user_id=? and id=? and id<>?",uid(),target,mine);
            if(n==0)throw invalid("设备不存在或为当前会话");
        }
        return ApiResponse.success(n);
    }
    public record Offline(UUID key,Long owner,String content){}
    @PostMapping("/offline")
    @Transactional
    public ApiResponse<?> sync(@RequestBody Offline r){
        long u=uid();
        if(r.key()==null||!Long.valueOf(u).equals(r.owner())||r.content()==null||r.content().isBlank()||r.content().length()>2000)
            throw invalid("请检查账号或笔记内容");
        int n=db.update("insert into portable_receipt(user_id,key) values(?,?) on conflict do nothing",u,"offline-"+r.key());
        if(n>0)notes.create(u,new QuickNoteCreateRequest(r.content()));
        return ApiResponse.success(n);
    }
    public record Item(String title,String body,String tags){}
    public record Bundle(int version,String kind,List<Item> rows){}
    private String source(String kind){
        return switch(kind){
            case "notes" -> "select id,'' title,content body,'' tags from quick_note where status='PENDING' and user_id=?";
            case "knowledge" -> "select id,title,coalesce(markdown_content,'') body,coalesce(tags,'') tags from knowledge_entry where not archived and user_id=?";
            case "articles" -> "select id,title,markdown_content body,coalesce(tags,'') tags from blog_post where user_id=?";
            default -> throw invalid("不支持的资料类型");
        };
    }
    @GetMapping("/export")
    public ApiResponse<?> download(@RequestParam String kind,@RequestParam(defaultValue="0") long after){
        var list=new ArrayList<Item>();long[] cursor={after};int[] bytes={0};boolean[] more={false};
        db.query(source(kind)+" and id>? order by id limit 51",rs->{
            if(more[0])return;
            var item=new Item(rs.getString("title"),rs.getString("body"),rs.getString("tags"));
            bytes[0]+=item.body().length()+item.title().length()+item.tags().length();
            if(!list.isEmpty()&&(bytes[0]>1000000||list.size()>=50)){more[0]=true;return;}
            list.add(item);cursor[0]=rs.getLong("id");
        },uid(),after);
        return ApiResponse.success(Map.of("file",new Bundle(1,kind,list),"next",more[0]?cursor[0]:0));
    }
    static String digest(String value){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}
        catch(Exception e){throw new IllegalStateException(e);}
    }
    static void check(Bundle file){
        if(file.version()!=1||file.kind()==null||file.rows()==null||file.rows().isEmpty()||file.rows().size()>50)throw invalid("迁移文件版本或条数错误");
        boolean note=file.kind().equals("notes"),article=file.kind().equals("articles");
        int total=0;
        for(Item item:file.rows()){
            if(item==null||item.title()==null||item.body()==null||item.tags()==null||(!note&&item.title().isBlank())||
                item.title().length()>(article?200:240)||item.tags().length()>(article?500:1000)||
                ((article||note)&&item.body().isBlank())||item.body().length()>(note?2000:500000)||
                (item.title()+item.tags()+item.body()).indexOf(0)>=0)throw invalid("迁移记录缺少内容或超过长度");
            total+=item.body().length();
        }
        if(total>1000000)throw invalid("请分批迁移");
    }
    @PostMapping("/import")
    @Transactional
    public ApiResponse<?> upload(@RequestBody Bundle file,@RequestParam(defaultValue="") String confirm){
        check(file);
        long u=uid();String kind=file.kind();String query=source(kind);
        db.queryForObject("select id from user_account where id=? for update",Long.class,u);
        var items=new LinkedHashMap<String,Item>();
        for(var r:file.rows()){
            String key=digest(kind+"\0"+r.title()+"\0"+r.body());
            if(items.containsKey(key))continue;
            boolean exists=Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from ("+query+") x where title=? and body=?) or exists(select 1 from portable_receipt where user_id=? and key=?)",
                Boolean.class,u,r.title(),r.body(),u,key));
            if(!exists)items.put(key,r);
        }
        String ticket=digest(u+"|"+kind+"|"+items.keySet()+"|"+file.rows().stream().map(r->digest(r.tags())).toList());
        if(!confirm.isEmpty()){
            if(!ticket.equals(confirm))throw invalid("内容已改变，请重新预览");
            items.forEach((key,r)->{
                if(kind.equals("notes"))notes.create(u,new QuickNoteCreateRequest(r.body()));
                else if(kind.equals("knowledge"))knowledge.create(u,new KnowledgeRequest(r.title(),r.body(),r.tags(),null,"迁移导入",null,7));
                else blogs.create(u,new BlogPostRequest(r.title(),"import-"+UUID.randomUUID(),null,r.body(),null,"迁移导入",r.tags(),false,null,null,"WORK"));
                db.update("insert into portable_receipt(user_id,key) values(?,?)",u,key);
            });
        }
        return ApiResponse.success(Map.of("added",items.size(),"skipped",file.rows().size()-items.size(),"ticket",ticket));
    }
}

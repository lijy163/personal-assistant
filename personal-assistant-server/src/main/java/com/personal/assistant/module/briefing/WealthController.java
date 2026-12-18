package com.personal.assistant.module.briefing;

import com.personal.assistant.common.response.ApiResponse;
import com.personal.assistant.common.security.SecurityContextHelper;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.*;
import java.util.*;
import static com.personal.assistant.module.briefing.BriefService.*;

@RestController
@RequestMapping("/api/wealth")
public class WealthController {
    private final WealthBook book;
    private final JdbcTemplate db;
    private final PortfolioReview portfolio;
    private final WealthAutomation automation;
    public WealthController(WealthBook book,JdbcTemplate db,PortfolioReview portfolio,WealthAutomation automation){
        this.book=book;this.db=db;this.portfolio=portfolio;this.automation=automation;
    }
    private long uid(){return SecurityContextHelper.currentUserId();}
    record Options(boolean closeReview,boolean moneyAlerts){}
    record Request(String kind,String currency,LocalDate day,String preview){}
    @GetMapping
    public ApiResponse<?> view(@RequestParam String currency,@RequestParam String month){
        long uid=uid();
        if(!month.matches("20[0-9]{2}-(0[1-9]|1[0-2])")||YearMonth.parse(month).isAfter(YearMonth.from(now())))throw invalid("月份无效");
        var data=book.view(uid,currency,YearMonth.parse(month));
        data.put("settings",db.queryForList("select close_review,money_alerts,push from assistant_setting where user_id=?",uid));
        return ApiResponse.success(data);
    }
    @GetMapping("/jobs")
    public ApiResponse<?> jobs(){
        return ApiResponse.success(db.queryForList("select id,kind,title,status,delivery,created_at from studio_job where user_id=? and kind in ('CLOSE','SORT') order by id desc limit 50",uid()));
    }
    @GetMapping("/review")
    public ApiResponse<?> review(@RequestParam LocalDate from,@RequestParam LocalDate to){
        if(from.isAfter(to)||to.isAfter(now().toLocalDate())||from.isBefore(to.minusDays(730)))throw invalid("请选择 730 天内的有效区间");
        return ApiResponse.success(portfolio.review(uid(),from,to));
    }
    @PostMapping("/items")
    public ApiResponse<?> save(@RequestBody WealthBook.Item item){book.save(uid(),item);return ApiResponse.success();}
    @DeleteMapping("/items/{id}")
    public ApiResponse<?> delete(@PathVariable long id){book.remove(uid(),id);return ApiResponse.success();}
    @Transactional
    @PostMapping("/nav")
    public ApiResponse<?> nav(@RequestBody PortfolioReview.Nav n){
        long uid=uid();WealthBook.amount(n.equity());WealthBook.amount(n.flow());
        if(n.day()==null||n.day().isAfter(now().toLocalDate())||n.day().isBefore(LocalDate.of(2000,1,1))||n.equity().signum()<=0)throw invalid("快照日期或净值无效");
        book.lock(uid);
        db.update("insert into portfolio_nav(user_id,day,equity,flow) values(?,?,?,?) on conflict(user_id,day) do update set equity=excluded.equity,flow=excluded.flow",uid,n.day(),n.equity(),n.flow());
        PortfolioReview.curve(portfolio.values(uid,LocalDate.of(2000,1,1),now().toLocalDate()));
        return ApiResponse.success();
    }
    @DeleteMapping("/nav/{day}")
    public ApiResponse<?> deleteNav(@PathVariable LocalDate day){
        db.update("delete from portfolio_nav where user_id=? and day=?",uid(),day);return ApiResponse.success();
    }
    @PutMapping("/settings")
    public ApiResponse<?> settings(@RequestBody Options o){
        db.update("""
            insert into assistant_setting(user_id,created_at,close_review,money_alerts) values(?,?,?,?)
            on conflict(user_id) do update set close_review=excluded.close_review,money_alerts=excluded.money_alerts
            """,uid(),now(),o.closeReview(),o.moneyAlerts());return ApiResponse.success();
    }
    @PatchMapping("/confirm/{id}")
    public ApiResponse<?> confirm(@PathVariable long id,@RequestParam long category){
        if(db.update("""
            update finance_transaction t set category_id=c.id,confirmed=true,updated_at=? from finance_category c
            where t.user_id=? and t.id=? and t.category_id is null and c.id=? and c.user_id=t.user_id and c.enabled and c.direction=t.direction
            """,now(),uid(),id,category)!=1)throw invalid("分类不适用或记录已变化，请刷新");
        return ApiResponse.success();
    }
    @Transactional
    @PostMapping("/generate")
    public ApiResponse<?> generate(@RequestBody Request r){
        long uid=uid();
        String value=automation.material(uid,r.kind(),r.currency(),r.day());
        if(r.preview()==null)return ApiResponse.success(Map.of("material",value));
        if(!value.equals(r.preview()))throw invalid("数据已变化，请重新预览");
        book.lock(uid);
        if(db.queryForObject("select count(*) from studio_job where user_id=? and status in ('WAITING','WORKING')",Integer.class,uid)>=5||
          db.queryForObject("select count(*) from studio_job where user_id=? and status in ('WAITING','WORKING') and material=?",Integer.class,uid,value)>0)
            throw invalid("任务已提交或队列已满");
        String title="CLOSE".equals(r.kind())?"盘后复盘 · "+r.day():"分类建议 · "+r.currency();
        return ApiResponse.success(db.queryForObject("insert into studio_job(user_id,kind,title,material,created_at,updated_at) values(?,?,?,?,?,?) returning id",
                Long.class,uid,r.kind(),title,value,now(),now()));
    }
}

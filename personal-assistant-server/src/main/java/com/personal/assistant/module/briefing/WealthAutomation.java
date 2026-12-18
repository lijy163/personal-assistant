package com.personal.assistant.module.briefing;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.scheduling.annotation.Scheduled;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.*;
import java.time.*;
import java.util.*;
import static com.personal.assistant.module.briefing.BriefService.*;

@Component
public record WealthAutomation(JdbcTemplate db, WealthBook book, PortfolioReview portfolio, ObjectMapper json, ButlerScheduler messages){
    String material(long uid,String kind,String currency,LocalDate day){
        if("CLOSE".equals(kind)){
            if(day==null||day.isAfter(now().toLocalDate())||day.isBefore(LocalDate.of(2000,1,1)))throw invalid("无效复盘日期");
            var data=portfolio.close(uid,day);
            if(!Boolean.TRUE.equals(data.get("available")))throw invalid("当日没有可用收盘数据或成交，请先更新行情或交易记录");
            return bounded(data);
        }
        if(!"SORT".equals(kind))throw invalid("无效的分析类型");
        var rows=book.pending(uid,WealthBook.unit(currency));var choices=book.choices(uid);
        if(rows.isEmpty()||choices.isEmpty())throw invalid("请先准备未分类流水和可选分类");
        return bounded(Map.of("items",rows.stream().map(r->Map.of("id",r.get("id"),"direction",r.get("direction"),"label",r.get("label"))).toList(),"categories",choices));
    }
    private String bounded(Object value){
        String text=Privacy.json(json,value);
        if(text.length()>30000)throw invalid("资料过长，请减少条目");
        return text;
    }
    @Scheduled(cron="0 5 0 * * *",zone="Asia/Shanghai")
    public void capture(){
        for(long uid:db.queryForList("select distinct user_id from wealth_item",Long.class))book.daily(uid);
    }
    @Scheduled(fixedDelay=300000,initialDelay=90000)
    public void scan(){
        var t=now();var day=t.toLocalDate();
        for(var row:db.queryForList("select s.* from assistant_setting s join user_account u on u.id=s.user_id where u.enabled")){
            long uid=(long)row.get("user_id");
            try{
                if((boolean)row.get("close_review")&&day.getDayOfWeek().getValue()<=5&&!t.toLocalTime().isBefore(LocalTime.of(15,40))&&t.getHour()<20){
                    String key="CLOSE-"+day;
                    if(!Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from studio_job where user_id=? and period_key=?)",Boolean.class,uid,key))){
                        var detail=portfolio.close(uid,day);
                        if(Boolean.TRUE.equals(detail.get("available")))db.update("""
                            insert into studio_job(user_id,kind,title,material,period_key,delivery,created_at,updated_at)
                            values(?,'CLOSE',?,?,?,'PENDING',?,?) on conflict do nothing
                            """,uid,"盘后复盘 · "+day,bounded(detail),key,t,t);
                    }
                }
                deliver(uid,(boolean)row.get("close_review"),(boolean)row.get("push"),t);
                if((boolean)row.get("money_alerts")&&t.getHour()==10&&t.getMinute()<15)finance(uid,t,(boolean)row.get("push"));
            }catch(RuntimeException ex){org.slf4j.LoggerFactory.getLogger(WealthAutomation.class).warn("财富任务检查失败 {}",ex.getClass().getSimpleName());}
        }
    }
    void deliver(long uid,boolean enabled,boolean push,LocalDateTime t){
        for(var job:db.queryForList("""
            update studio_job set delivery='SENDING',updated_at=? where user_id=? and kind='CLOSE' and delivery='PENDING'
            and (status in ('DONE','FAILED') or created_at<?) returning id,title,status,material,period_key
            """,t,uid,t.minusMinutes(20))){
            String delivery="UNKNOWN";
            try{
                var data=json.readTree((String)job.get("material"));
                String summary="当日成交分组 "+data.path("fills").size()+" 组，自选股有效报价 "+data.path("watch").size()
                    +" 条，已记录失误 "+data.path("mistakes").size()+" 条。\n\n"
                    +("DONE".equals(job.get("status"))?"AI 复盘已生成，请进入财富中心查看。":"本机暂未完成，先查看基础数据，稍后可在财富中心查看任务状态。");
                delivery=messages.notify(uid,(String)job.get("title"),summary,"CLOSE",enabled&&push&&("CLOSE-"+t.toLocalDate()).equals(job.get("period_key")));
            }catch(Exception ignored){/* Ambiguous receipts must not trigger duplicate external messages. */}
            db.update("update studio_job set delivery=? where user_id=? and id=?",delivery,uid,job.get("id"));
        }
    }
    void finance(long uid,LocalDateTime t,boolean push){
        LocalDate d=t.toLocalDate();
        if(db.update("insert into wealth_notice(user_id,notice_key,created_at) values(?,?,?) on conflict do nothing",uid,"daily-"+d,t)==0)return;
        int budget=0,renew=0,large=0;
        for(var b:book.budgets(uid,YearMonth.from(d))){
            if(((BigDecimal)b.get("usage_pct")).intValue()>=((Number)b.get("alert_percent")).intValue()
               ||(d.getDayOfMonth()>=7&&((BigDecimal)b.get("forecast")).compareTo((BigDecimal)b.get("amount"))>0)){
                if(db.update("insert into wealth_notice(user_id,notice_key,created_at) values(?,?,?) on conflict do nothing",uid,"budget-"+b.get("id"),t)>0)budget++;
            }
        }
        for(String unit:db.queryForList("select distinct currency from finance_account where user_id=?",String.class,uid)){
            for(var item:book.recurring(uid,unit)){
                LocalDate next=LocalDate.parse(item.get("next_day").toString());
                if(next.equals(d.plusDays(2))||next.equals(d))renew++;
            }
            for(var item:book.warnings(uid,unit,YearMonth.from(d.minusDays(1)))){
                var time=((java.sql.Timestamp)item.get("transaction_time")).toLocalDateTime();
                if(time.toLocalDate().equals(d.minusDays(1))&&Boolean.TRUE.equals(item.get("large")))large++;
            }
        }
        if(budget+renew+large>0)messages.notify(uid,"账单提醒 · "+d,
            "预算预警 "+budget+" 项，今日或后天可能扣费 "+renew+" 项，昨日大额支出 "+large+" 笔。请在财富中心核实。","MONEY",push);
    }
}

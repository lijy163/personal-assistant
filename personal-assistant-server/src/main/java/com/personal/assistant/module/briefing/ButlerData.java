package com.personal.assistant.module.briefing;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.time.*;
import java.util.*;
import static com.personal.assistant.module.briefing.BriefService.*;

@Component
public record ButlerData(JdbcTemplate db,ObjectMapper json,StudioMaterial studio) {
    static final Map<String,String> PERIODS=Map.of("WEEKLY","周报","MONTHLY","月报","QUARTERLY","季报","YEARLY","年报");
    record Span(LocalDate start,LocalDate end){
        String title(String kind){return PERIODS.get(kind)+" · "+start+" 至 "+end;}
    }
    static Span span(String kind,LocalDate anchor){
        LocalDate start=switch(kind){
            case "WEEKLY" -> anchor.with(DayOfWeek.MONDAY);
            case "MONTHLY" -> anchor.withDayOfMonth(1);
            case "QUARTERLY" -> anchor.withDayOfMonth(1).withMonth(1+(anchor.getMonthValue()-1)/3*3);
            case "YEARLY" -> anchor.withDayOfYear(1);
            default -> throw invalid("报告周期无效");
        };
        return new Span(start,(switch(kind){
            case "WEEKLY" -> start.plusWeeks(1);
            case "MONTHLY" -> start.plusMonths(1);
            case "QUARTERLY" -> start.plusMonths(3);
            default -> start.plusYears(1);
        }).minusDays(1));
    }
    private List<Map<String,Object>> memories(long uid){
        return db.queryForList("select kind,body from assistant_memory where user_id=? and enabled order by id limit 30",uid);
    }
    Map<String,Object> stats(long uid,Span span){
        var a=span.start().atStartOfDay();var b=span.end().plusDays(1).atStartOfDay();
        Map<String,Object> out=new LinkedHashMap<>();
        out.put("开始",span.start().toString());out.put("结束",span.end().toString());
        out.put("统计",db.queryForMap("""
            select (select count(*) from task_item where user_id=? and status='COMPLETED' and status_changed_at>=? and status_changed_at<?) as 完成事项,
              (select coalesce(sum(duration_minutes),0) from learning_record where user_id=? and record_time>=? and record_time<?) as 学习分钟,
              (select count(*) from dev_log where user_id=? and occurred_at>=? and occurred_at<?) as 开发记录,
              (select count(*) from habit_checkin where user_id=? and checkin_date between ? and ?) as 打卡次数,
              (select count(*) from activity_log where user_id=? and occurred_at>=? and occurred_at<?) as 活动记录,
              (select count(*) from knowledge_entry where user_id=? and created_at>=? and created_at<?) as 新增知识
            """,uid,a,b,uid,a,b,uid,a,b,uid,span.start(),span.end(),uid,a,b,uid,a,b));
        out.put("按币种收支含待确认",studio.finance(uid,a,b));
        out.put("完整平仓",db.queryForMap("""
            with trades as (select t.id,sum((case when e.side='BUY' then -1 else 1 end)*e.price*e.quantity
                -e.commission-e.stamp_duty-e.transfer_fee) pnl
              from trading_log t join trading_execution e on e.user_id=t.user_id and e.trade_log_id=t.id
              where t.user_id=? and t.status='CLOSED' and t.closed_at>=? and t.closed_at<?
              group by t.id having sum(case when e.side='BUY' then e.quantity else -e.quantity end)=0
              and max(e.occurred_at)<? and bool_and(e.side in ('BUY','SELL') and e.quantity>0))
            select count(*) as 笔数,count(*) filter(where pnl>0) as 盈利笔数,round(sum(pnl),2) as 净盈亏 from trades
            """,uid,a,b,b));
        return out;
    }
    String report(long uid,String kind,Span period){
        var actual=new Span(period.start(),period.end().isAfter(now().toLocalDate())?now().toLocalDate():period.end());
        var payload=new LinkedHashMap<String,Object>();
        payload.put("报告",period.title(kind));payload.put("本期",stats(uid,actual));
        payload.put("上个完整周期",stats(uid,span(kind,period.start().minusDays(1))));
        payload.put("已确认记忆",memories(uid));payload.put("本期是否结束",period.end().isBefore(now().toLocalDate()));
        return Privacy.json(json,payload);
    }
    String daily(long uid,LocalDate day){
        if(!Boolean.TRUE.equals(db.queryForObject("select exists(select 1 from assistant_setting where user_id=? and daily)",Boolean.class,uid)))return "";
        var data=new LinkedHashMap<String,Object>();
        data.put("已确认记忆",memories(uid));
        data.put("昨日",stats(uid,new Span(day.minusDays(1),day.minusDays(1))));
        data.put("待复习",db.queryForObject("select count(*) from knowledge_entry where user_id=? and not archived and review_at<?",Long.class,uid,day.plusDays(1).atStartOfDay()));
        data.put("本月预算预警",db.queryForList("""
            select coalesce(c.category_name,'总预算') as 项目,round(sum(t.amount)*100/nullif(b.amount,0),1) as 已用百分比
              from finance_budget b join finance_transaction t on t.user_id=b.user_id and (b.category_id is null or b.category_id=t.category_id)
              join finance_account a on a.id=t.account_id and a.user_id=t.user_id and a.currency='CNY'
              left join finance_category c on c.user_id=b.user_id and c.id=b.category_id
              where b.user_id=? and b.period_type='MONTHLY' and b.period_key=? and t.direction='EXPENSE'
              and t.transaction_time>=? and t.transaction_time<?
              group by b.id,c.category_name having sum(t.amount)*100>=b.amount*b.alert_percent and b.amount>0 limit 5
            """,uid,YearMonth.from(day).toString(),day.withDayOfMonth(1).atStartOfDay(),day.plusDays(1).atStartOfDay()));
        return "\n\n### 个性化参考（仅提示重点，不复述记忆原文和具体资产金额）\n"+Privacy.json(json,data);
    }
    public record Question(String question,String keyword,LocalDate start,LocalDate end,List<String> scopes,Long parent){}
    String context(long uid,Question q){
        if(q.question()==null||q.question().isBlank()||q.question().length()>500||q.start()==null||q.end()==null||
            q.end().isAfter(now().toLocalDate())||q.start().isBefore(q.end().minusDays(365))||q.start().isAfter(q.end())||
            q.scopes()==null||q.scopes().isEmpty()||!Set.of("WORK","MONEY","TRADE","NOTES","MEMORY").containsAll(q.scopes()))
            throw invalid("请检查问题、查询范围与日期，最多 366 天");
        var data=new LinkedHashMap<String,Object>();
        data.put("问题",q.question().strip());
        var a=q.start().atStartOfDay();var b=q.end().plusDays(1).atStartOfDay();
        data.put("区间",q.start()+" 至 "+q.end());
        var stats=stats(uid,new Span(q.start(),q.end()));
        if(q.scopes().contains("MEMORY"))data.put("记忆",memories(uid));
        if(q.scopes().contains("WORK")){
            data.put("工作学习",stats.get("统计"));
            data.put("当前未完成事项",db.queryForList("""
                select left(title,100) as 事项,updated_at::date as 最后更新 from task_item
                where user_id=? and not archived and status in ('NOT_STARTED','IN_PROGRESS') order by updated_at,id limit 12
                """,uid));
            data.put("开发记录",db.queryForList("select left(title,120) as 标题,left(core_changes,300) as 变更 from dev_log where user_id=? and occurred_at>=? and occurred_at<? order by occurred_at desc,id desc limit 10",uid,a,b));
        }
        if(q.scopes().contains("MONEY")){
            data.put("收支",stats.get("按币种收支含待确认"));
            data.put("支出前十",db.queryForList("""
                select a.currency as 币种,coalesce(c.category_name,'未分类') as 分类,sum(t.amount) as 支出 from finance_transaction t
                join finance_account a on a.id=t.account_id and a.user_id=t.user_id left join finance_category c on c.id=t.category_id and c.user_id=t.user_id
                where t.user_id=? and t.direction='EXPENSE' and t.transaction_time>=? and t.transaction_time<? group by 1,2 order by 3 desc,1,2 limit 10
                """,uid,a,b));
        }
        if(q.scopes().contains("TRADE")){
            data.put("交易",stats.get("完整平仓"));
            data.put("策略表现",db.queryForList("""
                with t as (select l.id,l.strategy,sum((case when e.side='BUY' then -1 else 1 end)*e.price*e.quantity
                -e.commission-e.stamp_duty-e.transfer_fee) pnl from trading_log l join trading_execution e on e.user_id=l.user_id and e.trade_log_id=l.id
                where l.user_id=? and l.status='CLOSED' and l.closed_at>=? and l.closed_at<? group by l.id
                having sum(case when e.side='BUY' then e.quantity else -e.quantity end)=0 and max(e.occurred_at)<?
                and bool_and(e.side in ('BUY','SELL') and e.quantity>0))
                select coalesce(strategy,'未标注') as 策略,count(*) as 平仓数,round(sum(pnl),2) as 净盈亏 from t group by 1 order by 3 desc,1 limit 15
                """,uid,a,b,b));
        }
        if(q.scopes().contains("NOTES")){
            String query=q.keyword()==null?"":q.keyword().strip();
            if(query.length()>80)throw invalid("关键词过长");
            data.put("资料摘录",db.queryForList(StudioMaterial.SOURCES+"""
                select ref,title,left(body,700) as 摘录 from sources where strpos(lower(concat_ws(' ',title,body)),lower(?))>0
                order by atime desc nulls last,ref limit 6
                """,uid,uid,uid,uid,query));
        }
        if(q.parent()!=null){
            var rows=db.queryForList("select title,left(result,2100) as answer from studio_job where id=? and user_id=? and kind='CHAT' and status='DONE'",q.parent(),uid);
            if(rows.isEmpty())throw invalid("上一轮对话不可用");
            data.put("上一轮",rows.get(0));
        }
        return Privacy.json(json,data);
    }
}

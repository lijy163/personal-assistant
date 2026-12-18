package com.personal.assistant.module.briefing;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.time.*;
import java.math.*;
import java.util.*;
import static com.personal.assistant.module.briefing.BriefService.*;
import static java.math.RoundingMode.HALF_UP;

@Component
public record PortfolioReview(JdbcTemplate db) {
    public record Nav(LocalDate day,BigDecimal equity,BigDecimal flow){}
    public record Trade(String strategy,boolean planned,BigDecimal net,BigDecimal fees,int days){}
    public record CurvePoint(LocalDate day,BigDecimal equity,BigDecimal flow,BigDecimal index,BigDecimal drawdown){}
    static BigDecimal ratio(BigDecimal a,BigDecimal b){
        return b.signum()==0?null:a.divide(b,2,HALF_UP);
    }
    static BigDecimal pct(int a,int b){return ratio(BigDecimal.valueOf(a*100L),BigDecimal.valueOf(b));}
    static List<CurvePoint> curve(List<Nav> values){
        var result=new ArrayList<CurvePoint>();
        BigDecimal index=BigDecimal.valueOf(100),peak=index,previous=null;
        for(Nav n:values){
            // Cash transfers are recorded at the end of each snapshot interval.
            if(previous!=null){
                if(n.equity().subtract(n.flow()).signum()<=0)throw invalid("净入金不能达到或超过期末净值，请检查快照");
                index=index.multiply(n.equity().subtract(n.flow())).divide(previous,10,HALF_UP);
            }
            peak=peak.max(index);
            result.add(new CurvePoint(n.day(),n.equity(),n.flow(),index.setScale(2,HALF_UP),
                ratio(peak.subtract(index).multiply(BigDecimal.valueOf(100)),peak)));
            previous=n.equity();
        }
        return result;
    }
    static Map<String,Object> metrics(List<Trade> trades){
        int wins=0,losses=0,plans=0,streak=0,longest=0,held=0;
        BigDecimal gains=BigDecimal.ZERO,loss=BigDecimal.ZERO,fees=BigDecimal.ZERO;
        for(var x:trades){
            if(x.net().signum()>0){wins++;gains=gains.add(x.net());}
            if(x.net().signum()<0){losses++;loss=loss.subtract(x.net());longest=Math.max(longest,++streak);}else streak=0;
            if(x.planned())plans++;
            fees=fees.add(x.fees());held+=x.days();
        }
        var m=new LinkedHashMap<String,Object>();
        m.put("count",trades.size());m.put("net",gains.subtract(loss).setScale(2,HALF_UP));m.put("fees",fees.setScale(2,HALF_UP));
        m.put("winRate",pct(wins,trades.size()));m.put("planRate",pct(plans,trades.size()));
        m.put("payoff",ratio(gains.multiply(BigDecimal.valueOf(losses)),loss.multiply(BigDecimal.valueOf(wins))));
        m.put("days",ratio(BigDecimal.valueOf(held),BigDecimal.valueOf(trades.size())));
        m.put("lossStreak",longest);m.put("currentLossStreak",streak);
        return m;
    }
    List<Nav> values(long uid,LocalDate from,LocalDate to){
        return db.query("select day,equity,flow from portfolio_nav where user_id=? and day between ? and ? order by day",
            (r,i)->new Nav(r.getDate(1).toLocalDate(),r.getBigDecimal(2),r.getBigDecimal(3)),uid,from,to);
    }
    Map<String,Object> review(long uid,LocalDate from,LocalDate to){
        var a=from.atStartOfDay();var b=to.plusDays(1).atStartOfDay();
        List<Trade> trades=db.query("""
            select coalesce(nullif(t.strategy,''),'未标注'),t.planned,
            sum((case when e.side='SELL' then 1 else -1 end)*e.price*e.quantity-e.commission-e.stamp_duty-e.transfer_fee),
            sum(e.commission+e.stamp_duty+e.transfer_fee),t.closed_at::date-min(e.occurred_at)::date
            from trading_log t join trading_execution e on e.user_id=t.user_id and e.trade_log_id=t.id
            where t.user_id=? and t.status='CLOSED' and t.closed_at>=? and t.closed_at<?
            group by t.id having sum(case when e.side='BUY' then e.quantity else -e.quantity end)=0
              and max(e.occurred_at)<? and bool_and(e.side in ('BUY','SELL') and e.quantity>0)
            order by t.closed_at,t.id
            """,(r,i)->new Trade(r.getString(1),r.getBoolean(2),r.getBigDecimal(3),r.getBigDecimal(4),r.getInt(5)),uid,a,b,b);
        var data=metrics(trades);
        var groups=new TreeMap<String,List<Trade>>();
        for(var t:trades)groups.computeIfAbsent(t.strategy(),k->new ArrayList<>()).add(t);
        data.put("strategies",groups.entrySet().stream().map(e->{var m=metrics(e.getValue());m.put("name",e.getKey());return m;}).toList());
        var mistakes=db.queryForList("""
            select category,count(*) as records,sum(greatest(1,repeat_count)) as occurrences,
            count(*) filter(where status='OPEN') as unresolved from trading_mistake where user_id=? and occurred_date between ? and ?
            group by category order by occurrences desc,category
            """,uid,from,to);
        int all=0,repeats=0;
        for(var m:mistakes){int n=((Number)m.get("occurrences")).intValue();all+=n;repeats+=n-1;}
        data.put("mistakes",mistakes);data.put("repeatRate",pct(repeats,all));
        var points=curve(values(uid,from,to));
        data.put("curve",points);data.put("maxDrawdown",points.size()<2?null:points.stream().map(CurvePoint::drawdown).max(BigDecimal::compareTo).orElse(null));
        data.put("positions",positions(uid,to));return data;
    }
    List<Map<String,Object>> positions(long uid,LocalDate day){
        return db.queryForList("""
            with fills as (
             select t.stock_code,max(t.stock_name) as name,
              sum(case when e.side='BUY' then e.quantity else -e.quantity end) as quantity,
              sum(case when e.occurred_at<? then 0 when e.side='BUY' then e.quantity else -e.quantity end) as change
             from trading_execution e join trading_log t on t.id=e.trade_log_id and t.user_id=e.user_id
             where e.user_id=? and e.occurred_at<? group by t.stock_code)
            select * from fills where quantity<>0 or change<>0 order by stock_code
            """,day.atStartOfDay(),uid,day.plusDays(1).atStartOfDay());
    }
    Map<String,Object> close(long uid,LocalDate day){
        var a=day.atStartOfDay();var b=a.plusDays(1);
        var data=new LinkedHashMap<String,Object>();
        var market=db.queryForList("""
            select shanghai_change,shenzhen_change,chinext_change,rising_count,falling_count,market_stage,quote_time,data_source
            from trading_daily_review where user_id=? and trade_date=? and snapshot_type='FINAL' and collection_status='SUCCESS'
            and quote_time>=? and quote_time<? and (data_source<>'EASTMONEY' or raw_metrics like '%"exchangeTimeVerified":true%')
            order by quote_time desc limit 1
            """,uid,day,day.atTime(15,0),b);
        var fills=db.queryForList("""
            select t.stock_code,t.planned,t.strategy,t.rule_id is not null as linked_rule,
             left(t.rule_checklist_snapshot,160) as checklist,left(t.plan_execution_note,160) as execution_note,
             e.side,sum(e.quantity) as quantity,round(sum(e.quantity*e.price),2) as turnover,
             round(sum(e.commission+e.stamp_duty+e.transfer_fee),2) as fees
            from trading_execution e join trading_log t on t.id=e.trade_log_id and t.user_id=e.user_id
            where e.user_id=? and e.occurred_at>=? and e.occurred_at<? group by t.id,e.side order by t.id,e.side limit 30
            """,uid,a,b);
        var watch=db.queryForList("""
            select stock_code,stock_name,latest_price,change_percent,quote_time from stock_watch_item
            where user_id=? and enabled and market='CN' and quote_time>=? and quote_time<? and change_percent is not null
            order by abs(change_percent) desc,id limit 15
            """,uid,day.atTime(15,0),b);
        data.put("date",day.toString());data.put("market",market);data.put("fills",fills);data.put("watch",watch);
        data.put("available",!market.isEmpty()||!fills.isEmpty()||!watch.isEmpty());
        data.put("positions",positions(uid,day).stream().limit(30).toList());
        data.put("mistakes",db.queryForList("select category,status,left(correction,120) as correction from trading_mistake where user_id=? and occurred_date=? order by id desc limit 12",uid,day));
        data.put("similar",db.queryForList("""
            with history as (
             select t.id,t.strategy,t.stock_code,t.closed_at::date as day,t.planned,
              round(sum((case when e.side='BUY' then -1 else 1 end)*e.price*e.quantity-e.commission-e.stamp_duty-e.transfer_fee),2) as net
             from trading_log t join trading_execution e on e.trade_log_id=t.id and e.user_id=t.user_id
             where t.user_id=? and t.status='CLOSED' and t.closed_at<? and exists(
               select 1 from trading_log l join trading_execution x on x.trade_log_id=l.id and x.user_id=l.user_id
                where l.user_id=t.user_id and x.occurred_at>=? and x.occurred_at<? and (l.stock_code=t.stock_code or nullif(l.strategy,'')=t.strategy))
             group by t.id having sum(case when e.side='BUY' then e.quantity else -e.quantity end)=0 and max(e.occurred_at)<?)
            select * from history order by day desc,id desc limit 10
            """,uid,a,a,b,a));
        return data;
    }
}

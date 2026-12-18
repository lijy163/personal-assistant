package com.personal.assistant.module.briefing;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.*;
import java.time.*;
import java.util.*;
import static com.personal.assistant.module.briefing.BriefService.*;

@Service
public class WealthBook {
    private final JdbcTemplate db;
    public WealthBook(JdbcTemplate db){this.db=db;}
    static final Set<String> TYPES=Set.of("BANK","WECHAT","ALIPAY","STOCK","FUND","GOLD","OTHER","CARD","HOME","CAR","DEBT");
    static final Set<String> UNITS=Set.of("CNY","USD","HKD","EUR","JPY","GBP","SGD","AUD","CAD");
    public record Item(Long id,String name,String kind,String currency,BigDecimal balance){}
    static void amount(BigDecimal n){
        if(n==null||n.scale()>2||n.abs().compareTo(new BigDecimal("10000000000000000"))>=0)throw invalid("金额最多两位小数，整数不超过 16 位");
    }
    static String unit(String unit){
        if(unit==null||!UNITS.contains(unit))throw invalid("不支持的币种");
        return unit;
    }
    void lock(long uid){db.queryForObject("select id from user_account where id=? for update",Long.class,uid);}
    @Transactional
    public void save(long uid,Item item){
        amount(item.balance());unit(item.currency());
        if(item.name()==null||item.name().isBlank()||item.name().length()>80||item.kind()==null||!TYPES.contains(item.kind())||item.balance().signum()<0)
            throw invalid("请检查名称、类型和余额，负债也应填正数");
        lock(uid);
        if(db.queryForObject("select count(*) from wealth_item where user_id=? and currency=? and name=? and id<>?",Integer.class,
                uid,item.currency(),item.name().strip(),item.id()==null?-1L:item.id())>0)throw invalid("同一币种下名称重复");
        if(item.id()==null)db.update("insert into wealth_item(user_id,name,kind,currency,balance,updated_at) values(?,?,?,?,?,?)",
                uid,item.name().strip(),item.kind(),item.currency(),item.balance(),now());
        else if(db.update("update wealth_item set name=?,kind=?,balance=?,updated_at=? where id=? and user_id=? and currency=?",
                item.name().strip(),item.kind(),item.balance(),now(),item.id(),uid,item.currency())!=1)throw invalid("记录不存在或币种已变更");
        snapshot(uid,item.currency());
    }
    @Transactional
    public void remove(long uid,long id){
        lock(uid);
        var list=db.queryForList("delete from wealth_item where id=? and user_id=? returning currency",String.class,id,uid);
        if(list.isEmpty())throw invalid("记录不存在");
        snapshot(uid,list.get(0));
    }
    void snapshot(long uid,String unit){
        db.update("""
            insert into wealth_snapshot(user_id,currency,day,assets,debts)
            select ?,?,?,coalesce(sum(balance) filter(where kind not in ('CARD','HOME','CAR','DEBT')),0),
              coalesce(sum(balance) filter(where kind in ('CARD','HOME','CAR','DEBT')),0)
            from wealth_item where user_id=? and currency=?
            on conflict(user_id,currency,day) do update set assets=excluded.assets,debts=excluded.debts
            """,uid,unit,now().toLocalDate(),uid,unit);
    }
    @Transactional
    public void daily(long uid){
        lock(uid);
        for(var currency:db.queryForList("select distinct currency from wealth_item where user_id=?",String.class,uid))snapshot(uid,currency);
    }
    Map<String,Object> view(long uid,String currency,YearMonth month){
        unit(currency);
        var a=month.atDay(1).atStartOfDay();var b=month.plusMonths(1).atDay(1).atStartOfDay();
        var data=new LinkedHashMap<String,Object>();
        data.put("items",db.queryForList("select id,name,kind,currency,balance,updated_at from wealth_item where user_id=? and currency=? order by balance desc,id",uid,currency));
        data.put("trend",db.queryForList("""
            select day,assets,debts,assets-debts as net from wealth_snapshot where user_id=? and currency=? order by day desc limit 366
            """,uid,currency));
        data.put("legacy",currency.equals("CNY")?db.queryForList("select snapshot_date as day,total_assets-total_liabilities as net from finance_net_worth_snapshot where user_id=? order by snapshot_date desc limit 12",uid):List.of());
        data.put("flow",db.queryForList("""
            select to_char(t.transaction_time,'YYYY-MM') as month,
              coalesce(sum(t.amount) filter(where direction='INCOME'),0) as income,
              coalesce(sum(t.amount) filter(where direction='EXPENSE'),0) as expense,
              count(*) filter(where not t.confirmed) as pending
            from finance_transaction t join finance_account a on t.account_id=a.id and a.user_id=t.user_id
            where t.user_id=? and a.currency=? and t.transaction_time>=? and t.transaction_time<? and direction in ('EXPENSE','INCOME')
            group by 1 order by 1 desc
            """,uid,currency,a.minusMonths(5),b));
        data.put("categories",db.queryForList("""
            select coalesce(c.category_name,'未分类') as category,sum(t.amount) as spend,count(*) as entries
            from finance_transaction t join finance_account a on a.id=t.account_id and a.user_id=t.user_id
            left join finance_category c on c.id=t.category_id and c.user_id=t.user_id
            where t.user_id=? and a.currency=? and t.direction='EXPENSE' and t.transaction_time>=? and t.transaction_time<?
            group by 1 order by 2 desc,1 limit 20
            """,uid,currency,a,b));
        data.put("budgets",currency.equals("CNY")?budgets(uid,month):List.of());
        data.put("recurring",recurring(uid,currency));
        data.put("warnings",warnings(uid,currency,month));
        data.put("pending",pending(uid,currency));
        data.put("choices",choices(uid));
        return data;
    }
    List<Map<String,Object>> budgets(long uid,YearMonth month){
        var t=now();
        var days=month.equals(YearMonth.from(t))?t.getDayOfMonth():month.lengthOfMonth();
        return db.queryForList("""
            with spend as (select b.id,coalesce(c.category_name,'总预算') as category,b.amount,b.alert_percent,
               coalesce(sum(t.amount),0) as spent
              from finance_budget b left join finance_category c on c.user_id=b.user_id and c.id=b.category_id
              left join finance_transaction t on t.user_id=b.user_id and (b.category_id is null or b.category_id=t.category_id)
                and t.direction='EXPENSE' and t.transaction_time>=? and t.transaction_time<?
                and exists(select 1 from finance_account a where a.id=t.account_id and a.user_id=t.user_id and a.currency='CNY')
              where b.user_id=? and b.period_type='MONTHLY' and b.period_key=? and b.amount>0 group by b.id,c.category_name)
            select *,round(spent*100/amount,1) as usage_pct,round(spent*? / ?,2) as forecast from spend order by usage_pct desc
            """,month.atDay(1).atStartOfDay(),month.plusMonths(1).atDay(1).atStartOfDay(),uid,month.toString(),month.lengthOfMonth(),days);
    }
    List<Map<String,Object>> recurring(long uid,String currency){
        var t=now();
        return db.queryForList("""
            with entries as (
             select coalesce(nullif(trim(t.merchant),''),nullif(trim(t.description),'')) as label,t.amount,t.transaction_time::date as paid
             from finance_transaction t join finance_account a on a.id=t.account_id and t.user_id=a.user_id
             where t.user_id=? and a.currency=? and t.direction='EXPENSE' and t.transaction_time between ? and ?
            ), gaps as (
             select *,paid-lag(paid) over(partition by label order by paid) as gap from entries where label is not null
            ), series as (
             select label,round(avg(amount),2) as expected,count(*) as times,max(paid) as last_day,round(avg(gap))::int as days
             from gaps group by label having count(*)>=3 and min(amount)>0 and max(amount)<=min(amount)*1.15
             and ((min(gap)>=26 and max(gap)<=35) or (min(gap)>=6 and max(gap)<=8) or (min(gap)>=85 and max(gap)<=96)))
            select *,case when days between 26 and 35 then (last_day+interval '1 month')::date
             when days>=85 then (last_day+interval '3 months')::date else last_day+7 end as next_day
            from series order by next_day limit 100
            """,uid,currency,t.minusMonths(12),t);
    }
    List<Map<String,Object>> warnings(long uid,String currency,YearMonth month){
        var start=month.atDay(1).atStartOfDay();
        return db.queryForList("""
            with expenses as (
              select t.id,t.transaction_time,t.amount,coalesce(nullif(t.merchant,''),t.description) as label
              from finance_transaction t join finance_account a on a.id=t.account_id and a.user_id=t.user_id
              where t.user_id=? and a.currency=? and t.direction='EXPENSE' and t.transaction_time>=? and t.transaction_time<?
            ), checked as (
              select *,transaction_time-lag(transaction_time) over(partition by label,amount order by transaction_time,id)<=interval '10 minutes' and nullif(label,'') is not null as duplicate,
               amount>=greatest(?,coalesce((select avg(amount)*3 from expenses where transaction_time<?),0)) as large
              from expenses)
            select * from checked where transaction_time>=? and (duplicate or large) order by transaction_time desc limit 60
            """,uid,currency,start.minusMonths(3),start.plusMonths(1),currency.equals("JPY")?20000:1000,start,start);
    }
    List<Map<String,Object>> pending(long uid,String currency){
        return db.queryForList("""
            select t.id,t.direction,t.amount,t.transaction_time,left(concat_ws(' ',t.merchant,t.description),100) as label,
              coalesce((select r.category_id from finance_category_rule r join finance_category c on c.id=r.category_id and c.user_id=r.user_id
                 where r.user_id=t.user_id and r.enabled and c.enabled and c.direction=t.direction and length(trim(r.keyword))>0
                 and strpos(lower(concat_ws(' ',t.merchant,t.description)),lower(r.keyword))>0 order by r.priority desc,r.id limit 1),
                (select h.category_id from finance_transaction h join finance_category c on c.id=h.category_id and c.user_id=h.user_id
                 where h.user_id=t.user_id and h.confirmed and h.direction=t.direction and c.direction=t.direction and c.enabled
                 and coalesce(nullif(h.merchant,''),h.description)=coalesce(nullif(t.merchant,''),t.description)
                 and nullif(coalesce(nullif(t.merchant,''),t.description),'') is not null
                 group by h.category_id order by count(*) desc,max(h.transaction_time) desc,h.category_id limit 1)) as suggestion
            from finance_transaction t join finance_account a on a.id=t.account_id and a.user_id=t.user_id
            where t.user_id=? and a.currency=? and t.category_id is null and t.direction in ('INCOME','EXPENSE')
            order by t.transaction_time desc,t.id desc limit 30
            """,uid,currency);
    }
    List<Map<String,Object>> choices(long uid){
        return db.queryForList("select id,direction,category_name from finance_category where user_id=? and enabled order by id",uid);
    }
}

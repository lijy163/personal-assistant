package com.personal.assistant.module.briefing;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.time.*;
import java.util.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import static com.personal.assistant.module.briefing.BriefService.invalid;

@Component
public record StudioMaterial(JdbcTemplate db,ObjectMapper json) {
    public record Input(String kind,String title,List<String> ids,LocalDate end,Integer days,String digest){}
    public record Snapshot(String material,String digest,boolean available){}
    static final Set<String> KINDS=Set.of("KNOWLEDGE","BLOG","FINANCE","STOCK");
    static final String SOURCES="""
        with sources as (
          select 'K-'||id as ref,title,concat_ws(' ',topic,tags,markdown_content) as body,updated_at as atime
            from knowledge_entry where user_id=? and not archived
          union all select 'D-'||id,title,concat_ws(' ',task_goal,core_changes,markdown_content),occurred_at
            from dev_log where user_id=?
          union all select 'N-'||id,left(content,60),content,created_at from quick_note where user_id=?
          union all select 'B-'||id,title,markdown_content,updated_at from blog_post where user_id=?
        )
        """;
    public List<Map<String,Object>> find(long uid,String q){
        if(q.length()>100)throw invalid("关键词过长");
        return db.queryForList(SOURCES+"""
            select ref,title,left(body,120) as snippet from sources
            where strpos(lower(concat_ws(' ',title,body)),lower(?))>0
            order by (strpos(lower(title),lower(?))>0) desc,atime desc nulls last,ref limit 40
            """,uid,uid,uid,uid,q,q);
    }
    static void validate(Input r){
        if(r.kind()==null||!KINDS.contains(r.kind())||r.title()==null||r.title().isBlank()||r.title().length()>160)
            throw invalid("请填写主题，最多 160 字");
        if(Set.of("KNOWLEDGE","BLOG").contains(r.kind())){
            if(r.ids()==null||r.ids().isEmpty()||r.ids().size()>6||new HashSet<>(r.ids()).size()!=r.ids().size()
                ||r.ids().stream().anyMatch(s->s==null||!s.matches("[KDBN]-[0-9]{1,19}")))throw invalid("请选择 1 至 6 份资料");
        }else if(r.days()==null||!Set.of(7,30,90).contains(r.days())||r.end()==null||r.end().isAfter(BriefService.now().toLocalDate())
            ||r.end().isBefore(LocalDate.of(2000,1,1)))throw invalid("请选择有效的分析区间");
    }
    public Snapshot build(long uid,Input r){
        validate(r);
        Map<String,Object> payload=new LinkedHashMap<>();
        payload.put("topic",r.title().strip());
        boolean available=true;
        if(Set.of("KNOWLEDGE","BLOG").contains(r.kind())){
            List<Map<String,Object>> items=new ArrayList<>();
            for(String ref:r.ids()){
                var row=db.queryForList(SOURCES+"select ref,title,left(body,2400) as excerpt,length(body)>2400 as truncated from sources where ref=?",
                        uid,uid,uid,uid,ref);
                if(row.size()!=1)throw invalid("资料已变更或不可访问");
                items.add(row.get(0));
            }
            payload.put("sources",items);
        }else{
            LocalDate start=r.end().minusDays(r.days()-1);
            var a=start.atStartOfDay();
            var b=r.end().plusDays(1).atStartOfDay();
            payload.put("start",start.toString());payload.put("end",r.end().toString());
            if("FINANCE".equals(r.kind())){
                var totals=finance(uid,a,b);
                available=!totals.isEmpty();
                payload.put("totals",totals);
                payload.put("previous",finance(uid,a.minusDays(r.days()),a));
                payload.put("categories",db.queryForList("""
                    select coalesce(a.currency,'未知') currency,coalesce(c.category_name,'未分类') category,sum(t.amount) amount
                    from finance_transaction t left join finance_account a on a.id=t.account_id and a.user_id=t.user_id
                    left join finance_category c on c.id=t.category_id and c.user_id=t.user_id
                    where t.user_id=? and t.transaction_time>=? and t.transaction_time<? and t.direction='EXPENSE'
                    group by 1,2 order by amount desc,1,2 limit 15
                    """,uid,a,b));
            }else{
                var trades=db.queryForList("""
                    with closed as (
                      select t.id,t.stock_code,t.planned,t.strategy,
                        sum((case when e.side='SELL' then 1 else -1 end)*e.price*e.quantity
                          -e.commission-e.stamp_duty-e.transfer_fee) pnl,
                        sum(e.commission+e.stamp_duty+e.transfer_fee) fees
                      from trading_log t join trading_execution e on e.trade_log_id=t.id and e.user_id=t.user_id
                      where t.user_id=? and t.status='CLOSED' and t.closed_at>=? and t.closed_at<?
                      group by t.id having sum(case when e.side='BUY' then e.quantity else -e.quantity end)=0
                        and max(e.occurred_at)<? and bool_and(e.side in ('BUY','SELL') and e.quantity>0)
                    )
                    select coalesce(strategy,'未标注') strategy,planned,count(*) trades,count(*) filter(where pnl>0) wins,
                      round(sum(pnl),2) net,round(sum(fees),2) fees,round(min(pnl),2) worst
                    from closed group by 1,2 order by 1,2
                    """,uid,a,b,b);
                var mistakes=db.queryForList("""
                    select category,count(*) total from trading_mistake where user_id=? and occurred_date between ? and ?
                    group by category order by total desc,category limit 10
                    """,uid,start,r.end());
                var executions=db.queryForList("""
                    select t.stock_code, e.side,count(*) fills,round(sum(e.price*e.quantity),2) turnover
                    from trading_execution e join trading_log t on t.id=e.trade_log_id and t.user_id=e.user_id
                    where e.user_id=? and e.occurred_at>=? and e.occurred_at<? group by 1,2 order by turnover desc,1,2 limit 20
                    """,uid,a,b);
                payload.put("closed",trades);payload.put("mistakes",mistakes);payload.put("executions",executions);
                available=!(trades.isEmpty()&&mistakes.isEmpty()&&executions.isEmpty());
            }
        }
        try{
            String text=json.writeValueAsString(payload);
            if(text.length()>30000)throw invalid("素材过长，请缩短范围");
            return new Snapshot(text,HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest((r.kind()+text).getBytes(StandardCharsets.UTF_8))),available);
        }catch(java.security.NoSuchAlgorithmException|com.fasterxml.jackson.core.JsonProcessingException e){throw new IllegalStateException(e);}
    }
    private List<Map<String,Object>> finance(long uid,LocalDateTime a,LocalDateTime b){
        return db.queryForList("""
            select coalesce(a.currency,'未知') currency,count(*) records,count(*) filter(where not t.confirmed) pending,
              coalesce(sum(t.amount) filter(where t.direction='INCOME'),0) income,
              coalesce(sum(t.amount) filter(where t.direction='EXPENSE'),0) expense,
              sum(case when t.direction='INCOME' then t.amount else -t.amount end) balance
            from finance_transaction t left join finance_account a on a.id=t.account_id and a.user_id=t.user_id
            where t.user_id=? and t.transaction_time>=? and t.transaction_time<? and t.direction in ('INCOME','EXPENSE')
            group by 1 order by 1
            """,uid,a,b);
    }
}

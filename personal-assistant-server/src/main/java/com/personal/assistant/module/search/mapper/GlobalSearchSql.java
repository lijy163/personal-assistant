package com.personal.assistant.module.search.mapper;

public final class GlobalSearchSql {
    private GlobalSearchSql() {}

    // Literal substring matching handles Chinese word boundaries and %, _ without wildcard surprises.
    public static String sql() {
        return """
            with entries as (
                select 'TASK' as type,id,title as title,concat_ws(' ',tags,remark,status) as body,updated_at as occurred_at,case when item_type='LIFE' then '/life' else '/work' end as route
                  from task_item where user_id=#{uid} and (#{type}='' or #{type}='TASK')
                union all
                select 'DEVLOG' as type,id,title as title,concat_ws(' ',project_name,task_goal,core_changes,tags,markdown_content) as body,occurred_at as occurred_at,'/devlogs' as route
                  from dev_log where user_id=#{uid} and (#{type}='' or #{type}='DEVLOG')
                union all
                select 'FINANCE' as type,id,concat(coalesce(merchant,'账单交易'),' · ',amount) as title,concat_ws(' ',description,note) as body,transaction_time as occurred_at,'/finance' as route
                  from finance_transaction where user_id=#{uid} and (#{type}='' or #{type}='FINANCE')
                union all
                select 'QUICK_NOTE' as type,id,left(content,60) as title,content as body,created_at as occurred_at,'/dashboard' as route
                  from quick_note where user_id=#{uid} and (#{type}='' or #{type}='QUICK_NOTE')
                union all
                select 'LEARNING' as type,id,coalesce(summary_type,'学习总结') as title,concat_ws(' ',markdown_content,tags) as body,created_at as occurred_at,'/learning/summaries' as route
                  from learning_summary where user_id=#{uid} and (#{type}='' or #{type}='LEARNING')
                union all
                select 'STOCK' as type,id,concat(stock_name,' ',stock_code) as title,concat_ws(' ',industry,reason,remark,tags) as body,created_at as occurred_at,'/stocks' as route
                  from stock_watch_item where user_id=#{uid} and (#{type}='' or #{type}='STOCK')
                union all
                select 'TRADING_REVIEW' as type,id,concat(trade_date,' ',market_stage) as title,concat_ws(' ',auto_conclusion,manual_judgment,sectors,core_stocks) as body,created_at as occurred_at,'/trading-reviews' as route
                  from trading_daily_review where user_id=#{uid} and (#{type}='' or #{type}='TRADING_REVIEW')
                union all
                select 'TRADE' as type,id,concat(stock_name,' ',stock_code) as title,concat_ws(' ',buy_logic,sell_logic,notes) as body,created_at as occurred_at,'/trading-reviews' as route
                  from trading_log where user_id=#{uid} and (#{type}='' or #{type}='TRADE')
                union all
                select 'INBOX' as type,id,left(content,60) as title,concat_ws(' ',content,tags,remark) as body,created_at as occurred_at,'/inbox' as route
                  from inbox_item where user_id=#{uid} and (#{type}='' or #{type}='INBOX')
                union all
                select 'KNOWLEDGE' as type,id,title as title,concat_ws(' ',tags,project_name,topic,markdown_content) as body,updated_at as occurred_at,'/knowledge' as route
                  from knowledge_entry where user_id=#{uid} and (#{type}='' or #{type}='KNOWLEDGE')
                union all
                select 'BLOG' as type,id,title as title,concat_ws(' ',summary,tags,category,markdown_content) as body,updated_at as occurred_at,'/blog/manage/'||id as route
                  from blog_post where user_id=#{uid} and (#{type}='' or #{type}='BLOG')
                union all
                select 'MESSAGE' as type,id,title as title,content as body,created_at as occurred_at,'/messages?message='||id as route
                  from notification_log where user_id=#{uid} and (#{type}='' or #{type}='MESSAGE')
                union all
                select 'ACTIVITY' as type,id,left(content,60) as title,concat_ws(' ',content,tags) as body,occurred_at as occurred_at,'/activity' as route
                  from activity_log where user_id=#{uid} and (#{type}='' or #{type}='ACTIVITY')
                union all
                select 'CALENDAR' as type,id,title as title,description as body,start_at as occurred_at,'/calendar' as route
                  from calendar_custom_event where user_id=#{uid} and (#{type}='' or #{type}='CALENDAR')
                union all
                select 'REMINDER' as type,id,title as title,content as body,remind_time as occurred_at,'/reminders' as route
                  from reminder where user_id=#{uid} and (#{type}='' or #{type}='REMINDER')
            ), matches as (
              select *,strpos(lower(coalesce(title,'')),lower(#{keyword})) t,
                strpos(lower(coalesce(body,'')),lower(#{keyword})) b from entries
            )
            select type,id,coalesce(title,'未命名') as title,
                substr(coalesce(body,''),greatest(b-40,1),200) as snippet,occurred_at,route
              from matches where t>0 or b>0
              order by case when lower(title)=lower(#{keyword}) then 0 when t=1 then 1 when t>1 then 2 else 3 end,
                occurred_at desc nulls last,type,id desc limit 100
            """;
    }
}

package com.personal.assistant.module.dashboard.controller;

import com.personal.assistant.common.response.ApiResponse;
import com.personal.assistant.common.security.SecurityContextHelper;
import com.personal.assistant.module.calendar.service.CalendarService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import java.time.*;
import java.util.*;

@RestController
public class WorkbenchController {
    private final JdbcTemplate db;
    private final CalendarService calendar;
    public WorkbenchController(JdbcTemplate db, CalendarService calendar){this.db=db;this.calendar=calendar;}

    @GetMapping("/api/dashboard/notes/{id}")
    public ApiResponse<?> note(@PathVariable long id){
        var notes=db.queryForList("select content from quick_note where user_id=? and id=?",
                SecurityContextHelper.currentUserId(),id);
        return ApiResponse.success(notes.stream().findFirst().orElse(null));
    }

    @GetMapping("/api/dashboard/workbench")
    public ApiResponse<?> workbench(){
        long uid=SecurityContextHelper.currentUserId();
        LocalDate today=LocalDate.now(ZoneId.of("Asia/Shanghai"));
        var start=today.atStartOfDay();
        var end=start.plusDays(1);
        Map<String,Object> data=new LinkedHashMap<>();
        data.put("day",today.toString());
        data.put("tasks",db.queryForList("""
            select id,title,item_type,priority,plan_time,deadline,status,
                (deadline is not null and deadline<localtimestamp) overdue
              from task_item where user_id=? and not archived and status in ('NOT_STARTED','IN_PROGRESS')
              and (deadline<? or plan_time<? or (deadline is null and plan_time is null))
              order by (deadline<localtimestamp) desc nulls last,
                case priority when 'URGENT' then 0 when 'HIGH' then 1 else 2 end,
                coalesce(plan_time,deadline) nulls last,id desc limit 30
            """,uid,end,end));
        data.put("events",calendar.list(uid,start,end,Set.of("CUSTOM","REMINDER","LEARNING_PLAN","LEARNING_REVIEW","TRADING_PLAN"),Set.of())
            .stream().filter(e->!"CANCELLED".equals(e.status())).limit(30).toList());
        data.put("messages",db.queryForList("""
            select id,title,category,content,created_at,read_at from notification_log
            where user_id=? and category in ('MORNING','TECH','EVENING','WEATHER') and success
            order by id desc limit 6
            """,uid));
        data.put("recent",db.queryForList("""
            select * from (
                select title,updated_at,'知识' kind,'/knowledge' route from knowledge_entry where user_id=? and not archived
                union all select title,updated_at,'博客','/blog/manage/'||id from blog_post where user_id=?
                union all select title,occurred_at,'开发','/devlogs' from dev_log where user_id=?
                union all select left(content,80),occurred_at,'活动','/activity' from activity_log where user_id=?
            ) recent order by updated_at desc nulls last limit 6
            """,uid,uid,uid,uid));
        data.put("trend",db.queryForList("""
            select to_char(transaction_time,'MM-DD') AS day,sum(amount) amount from finance_transaction
            where user_id=? and transaction_time>=? and transaction_time<? and direction='EXPENSE'
            group by 1
            """,uid,start.minusDays(6),end));
        data.put("stats",db.queryForMap("""
            select (select count(*) from notification_log where user_id=? and read_at is null) unread,
                   (select count(*) from habit_checkin where user_id=? and checkin_date=?) checkins,
                   (select count(*) from task_item where user_id=? and status='COMPLETED'
                     and status_changed_at>=? and status_changed_at<?) completed
            """,uid,uid,today,uid,start,end));
        return ApiResponse.success(data);
    }
}

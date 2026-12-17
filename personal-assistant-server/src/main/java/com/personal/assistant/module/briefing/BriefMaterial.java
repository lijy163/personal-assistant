package com.personal.assistant.module.briefing;

import com.personal.assistant.module.calendar.service.CalendarService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.time.*;
import java.util.*;

@Component
public record BriefMaterial(JdbcTemplate db, CalendarService calendar,ButlerData butler) {
    static final Map<String,List<String>> SOURCES = Map.of(
        "MORNING", List.of("WEATHER","TASK","CALENDAR"),
        "TECH", List.of("AI","JAVA","GITHUB"),
        "EVENING", List.of("TASK","CALENDAR"));

    String build(long uid, String kind, LocalDate day, String sources) {
        List<String> sections = new ArrayList<>();
        for (String key : sources.split(",")) {
            switch (key) {
                case "WEATHER" -> {
                    var weather = db.queryForList("""
                        select content from notification_log where user_id=? and category='WEATHER'
                        and success and created_at>=? and created_at<? order by id desc limit 1
                        """,String.class,uid,day.atStartOfDay(),day.plusDays(1).atStartOfDay());
                    sections.add("### 深圳天气\n"+(weather.isEmpty() ? "暂无当日天气，请查看深圳市气象局。" : weather.get(0)));
                }
                case "TASK" -> {
                    if ("EVENING".equals(kind)) {
                        var done = db.queryForList("""
                           select title from task_item where user_id=? and status='COMPLETED'
                           and status_changed_at>=? and status_changed_at<? order by status_changed_at desc limit 12
                           """,String.class,uid,day.atStartOfDay(),day.plusDays(1).atStartOfDay());
                        sections.add(section("今日完成",done));
                    }
                    var tasks = db.queryForList("""
                        select concat(priority,' · ',title,'（',coalesce(to_char(coalesce(deadline,plan_time),'YYYY-MM-DD HH24:MI'),'未排期'),'）')
                        from task_item where user_id=? and archived=false and status in ('NOT_STARTED','IN_PROGRESS')
                        and (coalesce(deadline,plan_time) is null or coalesce(deadline,plan_time)<?)
                        order by coalesce(deadline,plan_time) nulls last, id desc limit 12
                        """,String.class,uid,day.plusDays("EVENING".equals(kind)?2:1).atStartOfDay());
                    sections.add(section("未完成 · 截止时间优先，未设截止则显示计划时间",tasks));
                    if ("MORNING".equals(kind)) {
                        var upcoming = db.queryForList("""
                            select concat(to_char(coalesce(deadline,plan_time),'MM-DD HH24:MI'),' · ',title)
                            from task_item where user_id=? and archived=false and status in ('NOT_STARTED','IN_PROGRESS')
                            and coalesce(deadline,plan_time)>=? and coalesce(deadline,plan_time)<?
                            order by coalesce(deadline,plan_time),id limit 12
                            """,String.class,uid,day.plusDays(1).atStartOfDay(),day.plusDays(8).atStartOfDay());
                        sections.add(section("未来七天待办",upcoming));
                    }
                }
                case "CALENDAR" -> {
                    LocalDate date = "EVENING".equals(kind)?day.plusDays(1):day;
                    var list = calendar.list(uid,date.atStartOfDay(),date.plusDays(1).atStartOfDay(),
                        Set.of("CUSTOM","REMINDER","LEARNING_PLAN","LEARNING_REVIEW"),Set.of()).stream()
                        .filter(e->!"CANCELLED".equals(e.status())).limit(12)
                        .map(e->(e.allDay()?"全天":e.startAt().toLocalTime().toString())+" "+e.title()+(e.conflict()?"（时间冲突）":"")).toList();
                    sections.add(section(date+" 日程",list));
                }
                default -> {
                    var items=db.queryForList("""
                        select concat(to_char(published,'YYYY-MM-DD'),' [',title,'](',url,') ',left(summary,150))
                        from brief_news where source=? and published>=? and published<=?
                        order by published desc limit 4
                        """,String.class,key,day.minusDays(6).atStartOfDay(),LocalDateTime.now(BriefService.ZONE));
                    sections.add(section(key+" · 近七天",items));
                }
            }
        }
        return String.join("\n\n",sections);
    }

    private String section(String heading,List<String> lines) {
        return "### "+heading+"\n"+(lines.isEmpty()?"暂无可核实记录":String.join("\n",lines.stream().map(s->"- "+s).toList()));
    }
}

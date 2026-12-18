package com.personal.assistant.module.briefing;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.util.*;
import java.time.*;

@Component
public class SlowSamples {
    private final JdbcTemplate db;
    private final Deque<Sample> samples=new ArrayDeque<>();
    private volatile Instant last;
    public SlowSamples(JdbcTemplate db){this.db=db;}
    record Sample(String operation,String relation,String waitType,long millis,Instant at){}
    // Only allow known table names to leave PostgreSQL, never query text or arguments.
    @Scheduled(fixedDelay=2000,initialDelay=20000)
    public void collect(){
        var rows=db.query("""
            select case when lower(split_part(trim(a.query),' ',1)) in ('select','update','insert','delete','with')
              then upper(split_part(trim(a.query),' ',1)) else 'OTHER' end,
              coalesce(t.tablename,'—'),coalesce(a.wait_event_type,'CPU / 运行'),
              (extract(epoch from (clock_timestamp()-a.query_start))*1000)::bigint
            from pg_stat_activity a left join pg_tables t on t.schemaname='public'
              and t.tablename=substring(lower(a.query) from '(?:from|update|into)[[:space:]]+([a-z_][a-z_0-9]*)')
            where a.datname=current_database() and a.usename=current_user and a.state='active'
              and a.pid<>pg_backend_pid() and a.query_start<clock_timestamp()-interval '500 milliseconds'
              and a.backend_type='client backend' limit 20
            """,(rs,n)->new Sample(rs.getString(1),rs.getString(2),rs.getString(3),rs.getLong(4),Instant.now()));
        synchronized(samples){
            last=Instant.now();
            samples.addAll(rows);
            while(samples.size()>500||(!samples.isEmpty()&&samples.peek().at().isBefore(last.minus(Duration.ofHours(24)))))samples.remove();
        }
    }
    Map<String,Object> snapshot(){
        synchronized(samples){
            return Map.of("checked",last==null?"":last.toString(),"count",samples.size(),
                "worst",samples.stream().sorted(Comparator.comparingLong(Sample::millis).reversed()).limit(12).toList());
        }
    }
    @Scheduled(cron="0 30 4 * * *",zone="Asia/Shanghai")
    public void cleanup(){db.update("delete from login_session where expires_at<=now()");}
}

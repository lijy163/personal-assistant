package com.personal.assistant.module.reminder.service;

import com.personal.assistant.common.exception.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public record WeatherDelivery(JdbcTemplate db, NotificationService notifications) {
    public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    public String status(Long uid, LocalDate day) {
        return db.queryForObject("select coalesce(max(status),'NONE') from weather_delivery where user_id=? and report_date=?",
                String.class, uid, day);
    }

    public String deliver(Long uid, LocalDate day, String source, String content) {
        if (!day.equals(LocalDate.now(ZONE))) throw new BusinessException(ErrorCode.VALIDATION_ERROR,"早报日期不是深圳今天");
        Long channel = db.queryForObject("""
            select min(id) from notification_channel where enabled and channel_type='SERVER_CHAN' and user_id=?
            """, Long.class, uid);
        if (channel == null) throw new BusinessException(ErrorCode.BUSINESS_ERROR,"没有启用的方糖通道");
        // Commit before calling the provider. A timeout or crash must never cause a second submission.
        int claimed = db.update("""
            insert into weather_delivery(user_id, report_date, source, status) values (?,?,?,'SENDING')
            on conflict (user_id,report_date) do update set source=excluded.source,status='SENDING',
              attempts=weather_delivery.attempts+1, updated_at=now()
            where weather_delivery.status='REJECTED' and weather_delivery.attempts<2
              and weather_delivery.updated_at < now()-interval '1 minute'
            """, uid, day, source);
        if (claimed == 0) {
            String state = status(uid,day);
            if ("ACCEPTED".equals(state)) return "ALREADY_ACCEPTED";
            throw new BusinessException(ErrorCode.INTEGRATION_ERROR, "今日推送状态 " + state);
        }
        String title = "深圳天气早报｜" + day.format(DateTimeFormatter.ofPattern("M月d日 EEEE", Locale.CHINA));
        try {
            notifications.send(uid, null, channel, title, content);
        } catch (RuntimeException failure) {
            finish(uid, day, failure instanceof NotificationService.Rejected ? "REJECTED" : "UNKNOWN");
            throw failure;
        }
        finish(uid, day, "ACCEPTED");
        return "ACCEPTED";
    }

    private void finish(Long uid, LocalDate day, String state) {
        db.update("update weather_delivery set status=?, updated_at=now() where user_id=? and report_date=?",
                state, uid, day);
    }
}

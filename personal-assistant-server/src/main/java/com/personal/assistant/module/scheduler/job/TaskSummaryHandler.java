package com.personal.assistant.module.scheduler.job;

import com.personal.assistant.module.task.service.WorkdayTaskReminderService;
import java.time.*;
import org.springframework.stereotype.Component;

@Component
public record TaskSummaryHandler(WorkdayTaskReminderService service) implements JobHandler {
    public String type() { return "TASK_SUMMARY"; }
    public String execute(String config) { throw new IllegalStateException("需要任务所属用户"); }
    public String executeFor(Long userId, String config) {
        service.sendSummaryFor(LocalDate.now(ZoneId.of("Asia/Shanghai")), userId);
        return "待办摘要检查完成";
    }
}

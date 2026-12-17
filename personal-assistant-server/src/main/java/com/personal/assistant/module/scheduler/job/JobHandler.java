package com.personal.assistant.module.scheduler.job;

public interface JobHandler {
    String type();
    String execute(String configJson);
    default String executeFor(Long userId, String configJson) { return execute(configJson); }
}

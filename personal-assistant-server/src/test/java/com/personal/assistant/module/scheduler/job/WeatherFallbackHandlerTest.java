package com.personal.assistant.module.scheduler.job;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WeatherFallbackHandlerTest {
    @Test void formatsLocalForecastAndRejectsStaleData() throws Exception {
        var data = new ObjectMapper().readTree("""
            {"daily":{"time":["2026-12-17"],"temperature_2m_min":[15],"temperature_2m_max":[20],
            "weather_code":[61],"precipitation_probability_max":[75]},"hourly":{"precipitation_probability":[0,75]}}
            """);
        var day = LocalDate.parse("2026-12-17");
        var result = WeatherFallbackHandler.format(data,day);
        assertTrue(result.contains("75%"));
        assertTrue(result.contains("建议带伞"));
        assertTrue(result.contains("未核验"));
        assertThrows(IllegalStateException.class, () -> WeatherFallbackHandler.format(data,day.plusDays(1)));
    }
}

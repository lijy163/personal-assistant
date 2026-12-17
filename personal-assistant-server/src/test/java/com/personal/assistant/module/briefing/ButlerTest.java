package com.personal.assistant.module.briefing;
import java.time.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class ButlerTest{
    @Test void periods(){
        var day=LocalDate.of(2024,2,29);
        assertEquals(day,ButlerData.span("MONTHLY",day).end());
        assertEquals(LocalDate.of(2024,3,31),ButlerData.span("QUARTERLY",day).end());
        assertEquals(LocalDate.of(2024,1,1),ButlerData.span("YEARLY",day).start());
        assertEquals(LocalDateTime.of(2024,3,3,21,0),ButlerScheduler.due("WEEKLY",day));
        assertEquals(LocalDateTime.of(2024,1,1,9,30),ButlerScheduler.due("YEARLY",day));
    }
    @Test void mask(){
        for(String input:new String[]{"138 1234 5678","abc@example.com","token=example1234","192.168.0.1","sk-abcdefghij","密码：example","6222021234567890000"})
            assertEquals("[已脱敏]",Privacy.mask(input));
        assertEquals("2026-12-17 收入 2500.50",Privacy.mask("2026-12-17 收入 2500.50"));
    }
}

package com.personal.assistant.module.briefing;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import com.personal.assistant.module.reminder.service.NotificationService;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BriefServiceTest {
    @Test void filtersSourcesAndTime(){
        BriefService.validate("TECH",new BriefService.Settings("08:00",true,"test",List.of("AI","JAVA"),1L,true));
        for(String slot:List.of("25:00","12:60","8:30","00:00:00"))
            assertThrows(RuntimeException.class,()->BriefService.validate("TECH",new BriefService.Settings(slot,true,"a",List.of("AI"),1L,true)));
        assertThrows(RuntimeException.class,()->BriefService.validate("TECH",new BriefService.Settings("08:00",true,"a",List.of("TASK"),1L,true)));
    }
    @Test void staleResultDoesNotPush(){
        var notify=mock(NotificationService.class);
        var service=new BriefService(mock(JdbcTemplate.class),null,notify);
        assertEquals("STALE",service.complete(5,1,"expired","report",10));
        verifyNoInteractions(notify);
    }
    @Test void requiresLease(){
        var service=new BriefService(null,null,null);
        assertThrows(RuntimeException.class,()->service.finish(1,new BriefService.Worker("complete",1L,null,"x",3)));
    }
}

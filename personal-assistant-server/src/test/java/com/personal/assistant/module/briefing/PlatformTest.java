package com.personal.assistant.module.briefing;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.personal.assistant.module.briefing.PlatformController.*;
import static com.personal.assistant.common.security.JwtTokenService.device;

class PlatformTest {
    @Test void deviceMinimization(){
        assertEquals("Windows · Edge",device("Windows Chrome/123 Edg/123 private"));
        assertEquals("iPhone · 微信",device("iPhone Safari MicroMessenger"));
        assertNotNull(device(null));
    }
    @Test void transferBounds(){
        var item=new Item("例","内容","示例");
        check(new Bundle(1,"articles",List.of(item)));
        assertThrows(RuntimeException.class,()->check(new Bundle(2,"articles",List.of(item))));
        assertThrows(RuntimeException.class,()->check(new Bundle(1,"notes",List.of(new Item("","x".repeat(2001),"")))));
        assertThrows(RuntimeException.class,()->check(new Bundle(1,"knowledge",java.util.Collections.nCopies(51,item))));
    }
}

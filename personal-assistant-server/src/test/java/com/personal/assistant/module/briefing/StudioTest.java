package com.personal.assistant.module.briefing;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static com.personal.assistant.module.briefing.StudioMaterial.*;

class StudioTest {
    @Test void boundedSources(){
        validate(new Input("BLOG","中文",List.of("K-1","D-2"),null,null,null));
        for(var ids:List.of(List.of("K-1","K-1"),List.of("X-1"),List.of("K-1 OR 1=1"),List.of("N-1","K-2","K-3","D-4","B-5","K-6","K-7")))
            assertThrows(RuntimeException.class,()->validate(new Input("KNOWLEDGE","问答",ids,null,null,null)));
    }
    @Test void boundedWindows(){
        var today=BriefService.now().toLocalDate();
        validate(new Input("STOCK","复盘",null,today,30,null));
        assertThrows(RuntimeException.class,()->validate(new Input("FINANCE","账单",null,today,31,null)));
        assertThrows(RuntimeException.class,()->validate(new Input("FINANCE","账单",null,today.plusDays(1),7,null)));
        assertThrows(RuntimeException.class,()->validate(new Input("OTHER","主题",null,today,7,null)));
    }
}

package com.personal.assistant.module.briefing;
import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

class InsightTest {
    InsightService service=new InsightService(null,new ObjectMapper(),null);
    @Test void synonyms(){
        assertTrue(InsightMatch.score("重复导入","幂等处理","")>InsightMatch.score("重复导入","排版",""));
        assertTrue(InsightMatch.score("登录","JWT","")>0);
    }
    @Test void overlap(){
        var a=InsightMatch.terms("Spring 数据库导入");
        assertEquals(100,InsightMatch.overlap(a,a));
        assertEquals(0,InsightMatch.overlap(a,InsightMatch.terms("游泳")));
    }
    @Test void grounding(){
        String material="{\"sources\":[{\"ref\":\"K-7\",\"title\":\"原文\"}]}";
        String row="{\"ref\":\"K-7\",\"reason\":\"相关\"}";
        assertTrue(service.ranked("["+row+"]",material).contains("原文"));
        assertThrows(RuntimeException.class,()->service.ranked("["+row+","+row+"]",material));
        assertThrows(RuntimeException.class,()->service.ranked("["+row.replace("K-7","K-8")+"]",material));
    }
}

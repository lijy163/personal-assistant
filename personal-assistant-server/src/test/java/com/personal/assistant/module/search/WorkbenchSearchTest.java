package com.personal.assistant.module.search;

import com.personal.assistant.module.search.mapper.GlobalSearchSql;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WorkbenchSearchTest {
    @Test void everySourceIsScopedAndUsesLiteralMatching(){
        String[] queries=GlobalSearchSql.sql().split("union all");
        assertEquals(15,queries.length);
        for(String query:queries){
            assertTrue(query.contains("user_id=#{uid}"));
            assertTrue(query.contains("#{type}"));
        }
        assertTrue(GlobalSearchSql.sql().contains("strpos("));
        assertFalse(GlobalSearchSql.sql().contains("${"));
    }
}

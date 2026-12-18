package com.personal.assistant.module.briefing;
import static com.personal.assistant.module.briefing.PortfolioReview.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.time.LocalDate;
import java.math.BigDecimal;
import static org.junit.jupiter.api.Assertions.*;
class PortfolioReviewTest{
    static BigDecimal b(long n){return BigDecimal.valueOf(n);}
    @Test void cashTransfersAreNotPerformance(){
        var day=LocalDate.of(2026,1,1);
        var data=curve(List.of(new Nav(day,b(1000),b(0)),new Nav(day.plusDays(1),b(1500),b(500)),
            new Nav(day.plusDays(2),b(1200),b(0)),new Nav(day.plusDays(3),b(1100),b(-100))));
        assertEquals("100.00",data.get(1).index().toString());
        assertEquals("20.00",data.get(3).drawdown().toString());
        assertThrows(RuntimeException.class,()->curve(List.of(new Nav(day,b(100),b(0)),new Nav(day.plusDays(1),b(50),b(80)))));
    }
    @Test void strategies(){
        var a=new Trade("a",true,b(100),b(2),4);var c=new Trade("b",false,b(-50),b(1),1);
        var m=metrics(List.of(a,c,c,a));
        assertEquals("2.00",m.get("payoff").toString());assertEquals("50.00",m.get("planRate").toString());
        assertEquals(2,m.get("lossStreak"));assertEquals(0,m.get("currentLossStreak"));assertEquals("100.00",m.get("net").toString());
        assertNull(metrics(List.of(a)).get("payoff"));assertNull(metrics(List.of()).get("winRate"));
    }
    @Test void rejectInvalidMoney(){
        assertThrows(RuntimeException.class,()->WealthBook.amount(new BigDecimal("0.009")));
        assertThrows(RuntimeException.class,()->WealthBook.unit("CNY+USD"));
    }
}

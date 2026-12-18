package com.personal.assistant.module.briefing;

import java.util.*;
import java.util.regex.Pattern;

public final class InsightMatch {
    private InsightMatch(){}
    private static final Pattern TOKEN=Pattern.compile("[a-z][a-z0-9+#.-]{1,30}|[\\p{IsHan}]+");
    private static final List<String> GROUPS=List.of("登录 登陆 鉴权 认证 login jwt 权限 401","卡顿 延迟 性能 超时 慢查询 timeout","数据库 查询 索引 sql postgres mysql","重复 去重 幂等 唯一约束 冲突","部署 发布 上线 docker 容器","推送 通知 消息 方糖","故障 报错 异常 error 失败","缓存 缓存失效 redis","连接 网络 断开 断线 重连");
    static Set<String> terms(String text){
        var keys=new HashSet<String>();
        var m=TOKEN.matcher(text.toLowerCase(Locale.ROOT));
        while(m.find()){
            String s=m.group();
            if(s.charAt(0)<128)keys.add(s);
            else for(int i=1;i<s.length();i++)keys.add(s.substring(i-1,i+1));
        }
        return keys;
    }
    static int score(String q,String title,String body){
        var query=terms(q);var head=terms(title);var all=terms(body);
        int n=title.toLowerCase(Locale.ROOT).contains(q)?100:body.toLowerCase(Locale.ROOT).contains(q)?45:0;
        for(String word:query)n+=head.contains(word)?6:all.contains(word)?2:0;
        String full=(title+" "+body).toLowerCase(Locale.ROOT);
        for(String group:GROUPS){
            var words=List.of(group.split(" "));
            if(words.stream().anyMatch(q::contains)&&words.stream().anyMatch(full::contains))n+=4;
        }
        return n;
    }
    public static int overlap(Set<String> a,Set<String> b){
        if(a.isEmpty()||b.isEmpty())return 0;
        var small=a.size()<b.size()?a:b;
        var large=small==a?b:a;
        int common=0;
        for(String word:small)if(large.contains(word))common++;
        return 200*common/(a.size()+b.size());
    }
}

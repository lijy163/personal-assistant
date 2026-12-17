package com.personal.assistant.module.briefing;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.util.*;
import java.util.regex.Pattern;

public final class Privacy {
    private Privacy(){}
    private static final Pattern SENSITIVE=Pattern.compile(
        "(?i)-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?(?:-----END [A-Z ]*PRIVATE KEY-----|\\z)"
        +"|(?:password|passwd|secret|api[_-]?key|token|authorization|密码|密钥|验证码)\\s*[\"']?\\s*[:=：]\\s*[\"']?(?:Bearer\\s+)?[^\\s\"',;，；}]+"
        +"|(?:bearer\\s+|sk-|pa_pat_|ghp_|github_pat_|SCT)[a-z0-9._~-]{8,}"
        +"|[\\w.+-]+@[\\w.-]+\\.[a-z]{2,}|(?<!\\d)(?:\\+?86[- ]?)?1[3-9]\\d[- ]?\\d{4}[- ]?\\d{4}(?!\\d)"
        +"|(?<!\\d)(?:\\d[ -]?){15,18}[\\dX](?!\\d)|(?<!\\d)(?:10|127|192\\.168|172\\.(?:1[6-9]|2\\d|3[01]))(?:\\.\\d{1,3}){2,3}(?!\\d)"
        +"|eyJ[\\w-]+\\.eyJ[\\w-]+\\.[\\w-]+");
    public static String mask(String s){return s==null?null:SENSITIVE.matcher(s).replaceAll("[已脱敏]");}
    static String json(ObjectMapper mapper,Object input){
        try{
            JsonNode tree=mapper.valueToTree(input);
            scrub(tree);
            return mapper.writeValueAsString(tree);
        }catch(Exception e){throw new IllegalStateException("素材处理失败",e);}
    }
    private static void scrub(JsonNode node){
        if(node instanceof ObjectNode obj){
            obj.fields().forEachRemaining(e->{
                if(e.getValue().isTextual())obj.put(e.getKey(),mask(e.getValue().asText()));
                else scrub(e.getValue());
            });
        }else if(node instanceof ArrayNode array){
            for(int i=0;i<array.size();i++){
                if(array.get(i).isTextual())array.set(i,TextNode.valueOf(mask(array.get(i).asText())));
                else scrub(array.get(i));
            }
        }
    }
}

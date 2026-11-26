
package dev.jarvis.server.chat;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.http.HttpHeaders;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

final class GeminiErrors {
    enum Kind { DAILY_QUOTA_EXHAUSTED,RPM_LIMIT_EXCEEDED,TPM_LIMIT_EXCEEDED,RATE_LIMIT_UNKNOWN,
        MODEL_UNAVAILABLE,AUTHENTICATION_FAILED,INVALID_SCHEMA,PROVIDER_OVERLOADED,FREE_TIER_UNAVAILABLE,PROVIDER_TIMEOUT,PROVIDER_RESPONSE_INVALID }
    record Error(Kind kind,Instant retryAt,boolean zeroQuota){}
    static Instant nextReset(Instant now){
        ZoneId pacific=ZoneId.of("America/Los_Angeles");
        return now.atZone(pacific).toLocalDate().plusDays(1).atStartOfDay(pacific).toInstant();
    }
    static Error classify(int status,JsonNode body,HttpHeaders headers,Instant now){
        var metrics=new ArrayList<String>(); collect(body,metrics);
        String names=String.join(" ",metrics).toLowerCase(Locale.ROOT);
        boolean zero=hasZero(body);
        Instant retry=retryAt(body,headers,now);
        Kind kind=switch(status){
            case 401,403 -> Kind.AUTHENTICATION_FAILED;
            case 402 -> Kind.FREE_TIER_UNAVAILABLE;
            case 404 -> Kind.MODEL_UNAVAILABLE;
            case 429 -> names.contains("perday")||names.contains("per_day") ? Kind.DAILY_QUOTA_EXHAUSTED
                : names.contains("tokensperminute")||names.contains("tokens_per_minute") ? Kind.TPM_LIMIT_EXCEEDED
                : names.contains("requestsperminute")||names.contains("requests_per_minute") ? Kind.RPM_LIMIT_EXCEEDED
                : Kind.RATE_LIMIT_UNKNOWN;
            case 500,502,503,504 -> Kind.PROVIDER_OVERLOADED;
            default -> status==400 && (body.path("error").path("code").asText().equals("failed_precondition") || body.path("error").path("status").asText().equals("FAILED_PRECONDITION"))
                ? Kind.FREE_TIER_UNAVAILABLE : Kind.INVALID_SCHEMA;
        };
        return new Error(kind,kind==Kind.DAILY_QUOTA_EXHAUSTED ? nextReset(now) : retry,zero);
    }
    private static void collect(JsonNode node,List<String> out){
        if(node.isObject()) node.fields().forEachRemaining(e->{
            if(Set.of("quotaId","quotaMetric","quota_id","quota_metric","quota_limit").contains(e.getKey())&&e.getValue().isTextual())
                out.add(e.getValue().asText());
            else collect(e.getValue(),out);
        });
        else if(node.isArray())node.forEach(n->collect(n,out));
    }
    private static boolean hasZero(JsonNode n){
        if(n.isObject()){
            for(var it=n.fields();it.hasNext();){var e=it.next();
                if(Set.of("quotaValue","quota_value","limit").contains(e.getKey())&&e.getValue().asText().equals("0"))return true;
                if(hasZero(e.getValue()))return true;
            }
        }else if(n.isArray())for(var child:n)if(hasZero(child))return true;
        return false;
    }
    private static Instant retryAt(JsonNode n,HttpHeaders headers,Instant now){
        String header=headers.firstValue("Retry-After").orElse("");
        try{return now.plusSeconds(Math.min(86400,Math.max(0,Long.parseLong(header))));}catch(NumberFormatException ignored){}
        try{return ZonedDateTime.parse(header,DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();}catch(java.time.format.DateTimeParseException ignored){}
        String duration=find(n,"retryDelay"); if(duration==null)duration=find(n,"retry_delay");
        try{if(duration!=null && duration.matches("[0-9]+(\\.[0-9]+)?s"))
            return now.plusMillis(Math.min(86400000,(long)(Double.parseDouble(duration.substring(0,duration.length()-1))*1000)));}
        catch(NumberFormatException ignored){}
        return now.plusSeconds(1);
    }
    private static String find(JsonNode n,String name){
        if(n.isObject()){if(n.path(name).isTextual())return n.path(name).asText();for(var it=n.elements();it.hasNext();){String s=find(it.next(),name);if(s!=null)return s;}}
        else if(n.isArray())for(var child:n){String s=find(child,name);if(s!=null)return s;}
        return null;
    }
}

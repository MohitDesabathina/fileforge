package forge;

import java.util.*;
import tools.jackson.databind.json.JsonMapper;

final class Schema {
    private static final java.util.regex.Pattern ACCOUNT=java.util.regex.Pattern.compile("A[0-9]{6}");
    private static final java.util.regex.Pattern AMOUNT=java.util.regex.Pattern.compile("[0-9]{1,8}");
    static final JsonMapper JSON=JsonMapper.builder()
        .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    enum Format { CSV, JSONL, FIXED }
    record Result(String code,Integer amount,String reason){}
    static String generate(Format fmt,int line){
        String code=String.format(Locale.ROOT,"A%06d",line);
        int amount=line%17==0?0:line%99999+1;
        return switch(fmt){
            case CSV -> code+","+amount;
            case FIXED -> code+String.format(Locale.ROOT,"%08d",amount);
            case JSONL -> "{\"code\":\""+code+"\",\"amount\":"+amount+"}";
        };
    }
    static Result parse(Format fmt,String row){
        if(fmt==null||row==null||row.isBlank()||row.length()>128)return bad("Invalid row length");
        String code,units;
        try{
            switch(fmt){
                case CSV -> {
                    String[] fields=row.split(",",-1);
                    if(fields.length!=2)return bad("Expected two columns");
                    code=fields[0];units=fields[1];
                }
                case FIXED -> {
                    if(row.length()!=15)return bad("Expected 15 characters");
                    code=row.substring(0,7);units=row.substring(7);
                }
                case JSONL -> {
                    var node=JSON.readTree(row);
                    if(!node.isObject()||node.size()!=2||!node.path("code").isString()||
                       !node.path("amount").isIntegralNumber())return bad("Expected code and integer amount");
                    code=node.get("code").asString();units=node.get("amount").toString();
                }
                default -> throw new IllegalArgumentException();
            }
            if(!ACCOUNT.matcher(code).matches())return bad("Invalid account");
            if(!AMOUNT.matcher(units).matches())return bad("Invalid amount");
            int amount=Integer.parseInt(units);
            return amount==0?bad("Invalid amount"):new Result(code,amount,null);
        }catch(tools.jackson.core.JacksonException malformed){return bad("Malformed JSON");}
    }
    static Result bad(String reason){return new Result(null,null,reason);}
}

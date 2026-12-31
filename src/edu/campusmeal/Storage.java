package edu.campusmeal;

import java.util.LinkedHashMap;
import java.util.Map;
import static edu.campusmeal.Domain.cents;

/** Only the optional-ingredient parser from the full project's CSV storage layer. */
final class Storage {
    private Storage() {}

    public static Map<String,Integer> parseOptional(String text) {
        Map<String,Integer> out=new LinkedHashMap<>();
        if (text.isBlank()) return out;
        for(String term:text.split("[|；;]")) {
            String[] pair=term.strip().split("[:：]",-1);
            if(pair.length!=2 || pair[0].isBlank()) throw new IllegalArgumentException("可选配料格式为：香菜:0.00|葱花:0.00");
            if(out.putIfAbsent(pair[0].strip(),cents(pair[1].strip()))!=null) throw new IllegalArgumentException("可选配料重复："+pair[0]);
        }
        return out;
    }
}

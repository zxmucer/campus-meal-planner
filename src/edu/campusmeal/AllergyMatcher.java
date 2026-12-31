package edu.campusmeal;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** 过敏筛选使用配料名称和明确的类别关系，避免把菜名搜索规则当作过敏判断。 */
final class AllergyMatcher {
    enum Finding { NO_RECORDED_MATCH, MATCH, UNCLEAR }

    private enum Food {
        DAIRY(null, "乳制品", "乳及乳制品", "乳和乳制品", "奶及奶制品", "乳类", "奶类", "奶制品", "乳", "奶",
            "milk", "dairy", "乳清", "乳清粉", "乳清蛋白", "酪蛋白", "酪蛋白酸钠", "奶酪", "芝士", "乳酪",
            "奶油", "淡奶油", "黄油", "奶粉", "乳粉", "鲜奶", "全脂奶", "脱脂奶", "低脂奶", "乳糖",
            "酸奶", "酸乳", "发酵乳", "炼乳", "butter", "cheese", "milk powder", "whey", "casein", "sodium caseinate"),
        COW_MILK(DAIRY, "牛奶", "牛乳", "cow milk", "cow's milk"),
        GOAT_MILK(DAIRY, "羊奶", "羊乳", "山羊奶", "goat milk", "goat's milk"),
        EGG(null, "蛋", "蛋类", "蛋制品", "蛋类及其制品", "蛋黄", "蛋清", "蛋粉", "全蛋液", "全蛋粉", "egg", "eggs"),
        CHICKEN_EGG(EGG, "鸡蛋", "鸡蛋粉", "鸡蛋白"),
        DUCK_EGG(EGG, "鸭蛋"),
        QUAIL_EGG(EGG, "鹌鹑蛋"),
        SOY(null, "大豆", "黄豆", "大豆制品", "大豆及其制品", "豆腐", "豆浆", "豆奶", "大豆磷脂",
            "大豆油", "soy", "soybean", "soybeans", "tofu", "soy milk"),
        NUT(null, "坚果", "坚果类"),
        PEANUT(NUT, "花生", "花生米", "花生仁", "花生油", "花生酱", "peanut", "peanuts"),
        TREE_NUT(NUT, "树坚果", "tree nut", "tree nuts"),
        WALNUT(TREE_NUT, "核桃", "胡桃", "walnut"),
        CASHEW(TREE_NUT, "腰果", "cashew"),
        ALMOND(TREE_NUT, "杏仁", "巴旦木", "杏仁奶", "almond", "almond milk"),
        HAZELNUT(TREE_NUT, "榛子", "hazelnut"),
        PISTACHIO(TREE_NUT, "开心果", "pistachio"),
        PINE_NUT(TREE_NUT, "松子", "pine nut"),
        GLUTEN(null, "麸质", "含麸质谷物", "含有麸质的谷物", "gluten"),
        WHEAT(GLUTEN, "小麦", "小麦粉", "小麦面粉", "wheat"),
        BARLEY(GLUTEN, "大麦", "barley"),
        RYE(GLUTEN, "黑麦", "rye"),
        OAT(GLUTEN, "燕麦", "燕麦奶", "燕麦乳", "oat", "oat milk"),
        COCONUT(null, "椰子", "椰奶", "椰浆", "coconut", "coconut milk"),
        SEAFOOD(null, "海鲜", "海产", "seafood"),
        FISH(SEAFOOD, "鱼", "鱼类", "鱼类及其制品", "鱼肉", "fish"),
        BASS(FISH, "鲈鱼", "bass"),
        COD(FISH, "鳕鱼", "cod"),
        SALMON(FISH, "三文鱼", "鲑鱼", "salmon"),
        CARP(FISH, "鲤鱼", "carp"),
        CRUCIAN(FISH, "鲫鱼"),
        GRASS_CARP(FISH, "草鱼"),
        TUNA(FISH, "金枪鱼", "吞拿鱼", "tuna"),
        HAIRTAIL(FISH, "带鱼", "hairtail"),
        CROAKER(FISH, "黄鱼", "黄花鱼", "croaker"),
        POMFRET(FISH, "鲳鱼", "pomfret"),
        CRUSTACEAN(SEAFOOD, "甲壳类", "甲壳纲类", "甲壳纲类动物", "crustacean"),
        SHRIMP(CRUSTACEAN, "虾", "虾类", "龙虾", "明虾", "对虾", "河虾", "基围虾", "罗氏虾", "虾仁",
            "虾皮", "虾干", "虾米", "shrimp", "prawn", "lobster"),
        CRAB(CRUSTACEAN, "蟹", "蟹类", "螃蟹", "crab"),
        SHELLFISH(SEAFOOD, "贝类", "贝", "蛤", "蛤蜊", "蚝", "生蚝", "牡蛎", "贻贝", "扇贝"),
        SQUID(SEAFOOD, "鱿鱼", "squid"),
        OCTOPUS(SEAFOOD, "章鱼", "octopus"),
        SESAME(null, "芝麻", "白芝麻", "黑芝麻", "芝麻油", "sesame"),
        TOMATO(null, "番茄", "西红柿", "tomato"),
        CHICKEN(null, "鸡肉", "鸡胸肉", "鸡腿肉", "chicken");

        private final Food category;
        private final List<String> names;

        Food(Food category, String... names) {
            this.category = category;
            this.names = List.of(names);
        }
    }

    private static final Map<String,Food> NAMES = names();
    private static final Set<String> GENERIC = Set.of("配料", "成分", "调料", "调味料", "酱料", "香料",
        "香辛料", "食用油", "植物油", "植物奶", "淀粉", "面粉", "蛋白", "适量", "未填写", "其他", "其它");
    private static final Pattern UNCERTAIN = Pattern.compile(
        "不详|不明|未知|不确定|不清楚|待核|待确认|未核实|未确认|未标注|可能含|可能有|或含|不能排除|"
        + "交叉接触|共用设备|同线生产|未注明|复合调味|混合调味|混合香辛料|复配配料|混合配料|"
        + "其[他它](?:调味料|调料|配料)|(?:秘制|特制|自制)酱|奶精|植物奶油|人造奶油|风味|见包装|见标签|"
        + "may contain|unknown|unverified|traces of");
    private static final Pattern INGREDIENT_NOTE=Pattern.compile("配料|配方|成分|调料|调味|酱料|过敏|ingredient|allergen");
    private static final Pattern PARTS = Pattern.compile("[()\\[\\]{}:、,;/|+]+");
    private static final Pattern DECLARATION = Pattern.compile("^(?:含有|包含|含|contains?\\b)\\s*");
    private static final Pattern AMOUNT = Pattern.compile("(?:适量|少量|若干)$");

    private AllergyMatcher() {}

    static Finding assess(Set<String> recorded, Set<String> requested, String notes) {
        List<String> names = requested.stream().map(AllergyMatcher::normalize).filter(name -> !name.isEmpty()).toList();
        String note=normalize(notes);
        boolean unclear=INGREDIENT_NOTE.matcher(note).find()&&UNCERTAIN.matcher(note).find();
        for (String label : recorded) {
            String value = normalize(label);
            if (UNCERTAIN.matcher(value).find()) {
                unclear = true;
                continue;
            }
            for (String part : PARTS.split(value)) {
                String component = DECLARATION.matcher(part.strip()).replaceFirst("");
                if (GENERIC.contains(AMOUNT.matcher(component).replaceFirst("").strip())) unclear = true;
                if (names.stream().anyMatch(name -> matches(component, name))) return Finding.MATCH;
            }
        }
        return unclear ? Finding.UNCLEAR : Finding.NO_RECORDED_MATCH;
    }

    private static boolean matches(String recorded, String requested) {
        if (recorded.equals(requested)) return true;
        Food actual = NAMES.get(recorded);
        Food wanted = NAMES.get(requested);
        if (wanted == null) return recorded.contains(requested);
        if (actual != null) return includes(wanted, actual) || includes(actual, wanted);
        // 中文配料名称允许带修饰词；单字和英文别名仅按整项匹配。
        // 否则“奶”会误匹配椰奶，“egg”也会误匹配 eggplant。
        return NAMES.entrySet().stream().anyMatch(entry ->
            entry.getKey().length() > 1 && entry.getKey().codePoints().anyMatch(code -> Character.UnicodeScript.of(code) == Character.UnicodeScript.HAN)
                && (includes(wanted, entry.getValue()) || includes(entry.getValue(), wanted))
                && recorded.contains(entry.getKey()));
    }

    private static boolean includes(Food category, Food item) {
        for (Food current = item; current != null; current = current.category)
            if (current == category) return true;
        return false;
    }

    private static Map<String,Food> names() {
        Map<String,Food> names = new HashMap<>();
        for (Food food : Food.values())
            for (String name : food.names) names.put(name, food);
        return Map.copyOf(names);
    }

    private static String normalize(String name) {
        return Normalizer.normalize(name, Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT);
    }
}

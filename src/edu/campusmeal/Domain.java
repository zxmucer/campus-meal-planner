package edu.campusmeal;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.*;

/** 共享数据约定：金额使用整数分；菜单、请求和结果均使用不可变对象。 */
public final class Domain {
    private Domain() {}

    public enum Mode {
        EVERYDAY("日常吃饭", "先看菜品搭配，再比窗口和价格"),
        ECONOMY("经济配餐", "预算之内，价格优先"),
        LIGHT("减脂饮食偏好", "参考已知食材与做法"),
        FITNESS("健身饮食偏好", "关注蛋白质来源搭配");
        public final String label, hint;
        Mode(String label, String hint) { this.label = label; this.hint = hint; }
        @Override public String toString() { return label; }
    }

    public enum Kind {
        COMPLETE("整份餐", "如面食、盖饭，单份即可作为套餐"),
        STAPLE("主食", "与单点菜组合"),
        DISH("单点菜", "按份计价"),
        CATALOG("菜单单品", "饮品、小食等可查价，但不单独组成套餐");
        public final String label, hint;
        Kind(String label, String hint) { this.label = label; this.hint = hint; }
        @Override public String toString() { return label; }
    }

    public record Rules(int maxDishes, boolean requireVegetable, boolean requireProtein) {
        public Rules {
            if (maxDishes < 1 || maxDishes > 2) throw new IllegalArgumentException("单点菜数量只支持 1–2 道");
        }
        public static Rules defaults() { return new Rules(2, false, false); }
        public String description() {
            return "同一食堂 · 整份餐，或 1 份主食 + 1–" + maxDishes + " 道单点菜"
                + (requireVegetable ? " · 至少含一道蔬菜标签" : "")
                + (requireProtein ? " · 至少含一道蛋白来源标签" : "");
        }
    }

    public record PickupWindow(String canteen, String floor, String window) {
        public String label() { return canteen + " · " + floor + " · " + window; }
    }

    public record Promotion(String name, int price, LocalDate start, LocalDate end, DayOfWeek weekday, String requirement) {
        public Promotion {
            name = clean(name);
            requirement = clean(requirement);
            if (name.isBlank() || name.length() > 50 || requirement.length() > 160)
                throw new IllegalArgumentException("活动名称需要 1–50 个字符，领取条件最多 160 个字符");
            if (start == null || end == null || end.isBefore(start)) throw new IllegalArgumentException("请填写有效的活动起止日期");
            if (weekday != null && end.toEpochDay() - start.toEpochDay()
                < Math.floorMod(weekday.getValue() - start.getDayOfWeek().getValue(), 7))
                throw new IllegalArgumentException("起止日期内没有选定的星期几");
            if (price <= 0 || price > 100_000) throw new IllegalArgumentException("优惠价应大于 0 且不超过 1000 元");
        }
        public boolean activeOn(LocalDate date) {
            return !date.isBefore(start) && !date.isAfter(end) && (weekday == null || date.getDayOfWeek() == weekday);
        }
        public boolean conditional() { return !requirement.isBlank(); }
        public String schedule() {
            if (start.equals(end) && weekday == null) return start.toString();
            return start + " 至 " + end + (weekday == null ? "" : " · 每周" + "一二三四五六日".charAt(weekday.getValue()-1));
        }
        @Override public String toString() {
            return name + " · " + money(price) + " · " + schedule() + (conditional() ? " · " + requirement : "");
        }
    }

    public static final String REGULAR_MENU = "常规";

    public record MenuItem(String id, String name, Kind kind, int price,
                           Set<String> ingredients, Map<String, Integer> optional,
                           Set<String> allergens, boolean verified, Set<String> tags,
                           String supplyDate, Set<String> meals,
                           String canteen, String floor, String window,
                           boolean available, String photo, String source,
                           boolean demo, String notes, List<Promotion> promotions) {
        public MenuItem(String id, String name, Kind kind, int price, Set<String> ingredients, Map<String,Integer> optional,
                        Set<String> allergens, boolean verified, Set<String> tags, String supplyDate, Set<String> meals,
                        String canteen, String floor, String window, boolean available, String photo, String source,
                        boolean demo, String notes) {
            this(id, name, kind, price, ingredients, optional, allergens, verified, tags, supplyDate, meals, canteen, floor,
                window, available, photo, source, demo, notes, List.of());
        }
        public MenuItem {
            id = clean(id); name = clean(name); supplyDate = clean(supplyDate);
            canteen = clean(canteen); floor = clean(floor); window = clean(window);
            photo = clean(photo); source = clean(source); notes = clean(notes);
            ingredients = immutableSet(ingredients); allergens = immutableSet(allergens);
            tags = immutableSet(tags); meals = immutableSet(meals);
            optional = Collections.unmodifiableMap(new LinkedHashMap<>(optional));
            promotions = List.copyOf(promotions);
            if (!id.matches("[A-Za-z0-9_-]+")) throw new IllegalArgumentException("编号只能包含英文字母、数字、下划线和短横线");
            if (name.isBlank() || kind == null) throw new IllegalArgumentException("请填写菜名和类别");
            if (price < 0 || price > 100_000 || price == 0 && !supplyDate.equals(REGULAR_MENU))
                throw new IllegalArgumentException("菜价应在 0–1000 元之间，常规菜单可用 0 表示现场询价");
            if (promotions.size() > 20) throw new IllegalArgumentException("每道菜最多可设置 20 条优惠活动");
            if (promotions.stream().anyMatch(offer -> offer.price() >= price))
                throw new IllegalArgumentException("优惠价需要低于该菜的原价");
            if (ingredients.isEmpty() && (verified || !supplyDate.equals(REGULAR_MENU)))
                throw new IllegalArgumentException("请至少填写一种已知主要食材");
            if (meals.isEmpty() || !Set.of("早餐", "午餐", "晚餐").containsAll(meals))
                throw new IllegalArgumentException("请选择有效的供应餐次");
            if (supplyDate.equals("*")) {
                if (!demo) throw new IllegalArgumentException("实采菜品必须填写明确的供应日期");
            } else if (!supplyDate.equals(REGULAR_MENU)) {
                try { LocalDate.parse(supplyDate); }
                catch (Exception e) { throw new IllegalArgumentException("供应日期应为 yyyy-MM-dd；演示菜品可填 *"); }
            }
            if (canteen.isBlank() || floor.isBlank() || window.isBlank() || source.isBlank())
                throw new IllegalArgumentException("请填写食堂、楼层、窗口及资料来源");
            int discount = 0;
            for (var entry : optional.entrySet()) {
                if (entry.getKey().isBlank() || entry.getValue() < 0)
                    throw new IllegalArgumentException("可选配料名称不能为空，去掉配料的降价金额不能为负");
                if (ingredients.stream().anyMatch(x -> matches(x, entry.getKey()) || matches(entry.getKey(), x)))
                    throw new IllegalArgumentException("固定主要食材与可选配料不能重复：" + entry.getKey());
                discount = Math.addExact(discount, entry.getValue());
            }
            if (discount > price) throw new IllegalArgumentException("可选配料的降价总额不能超过菜价");
            if (!photo.isBlank() && (!photo.startsWith("photos/") || photo.contains("..") || photo.contains("\\")))
                throw new IllegalArgumentException("照片路径必须位于 data/photos/ 下");
        }
        public PickupWindow pickupWindow() { return new PickupWindow(canteen, floor, window); }
        public String location() { return pickupWindow().label(); }
        public boolean regular() { return supplyDate.equals(REGULAR_MENU); }
        public boolean fixedPrice() { return price > 0; }
        public boolean availableOn(LocalDate date) {
            return supplyDate.equals("*") || regular() || supplyDate.equals(date.toString());
        }
        public boolean served(LocalDate date, String meal) {
            return available && availableOn(date) && meals.contains(meal);
        }
        public MenuItem withPhoto(String path) {
            return new MenuItem(id, name, kind, price, ingredients, optional, allergens, verified,
                tags, supplyDate, meals, canteen, floor, window, available, path, source, demo, notes, promotions);
        }
        public MenuItem withAvailability(boolean serving) {
            return new MenuItem(id, name, kind, price, ingredients, optional, allergens, verified,
                tags, supplyDate, meals, canteen, floor, window, serving, photo, source, demo, notes, promotions);
        }
        public MenuItem withPromotions(List<Promotion> next) {
            return new MenuItem(id, name, kind, price, ingredients, optional, allergens, verified,
                tags, supplyDate, meals, canteen, floor, window, available, photo, source, demo, notes, next);
        }
    }

    public record Request(int budget, Mode mode, LocalDate date, String meal,
                          Set<String> wanted, Set<String> avoided, Set<String> allergies, int maxWindows) {
        public Request(int budget, Mode mode, LocalDate date, String meal,
                       Set<String> wanted, Set<String> avoided, Set<String> allergies) {
            this(budget, mode, date, meal, wanted, avoided, allergies, 0);
        }
        public Request {
            validateBudget(budget);
            if (maxWindows < 0 || maxWindows > 3) throw new IllegalArgumentException("取餐窗口上限不正确");
            Objects.requireNonNull(mode); Objects.requireNonNull(date);
            if (!Set.of("早餐", "午餐", "晚餐").contains(meal)) throw new IllegalArgumentException("请选择餐次");
            wanted = immutableSet(wanted); avoided = immutableSet(avoided); allergies = immutableSet(allergies);
        }
        public boolean permits(Plan plan) { return maxWindows == 0 || plan.windowCount() <= maxWindows; }
    }

    public record Selection(MenuItem item, Set<String> omitted, Promotion promotion) {
        public Selection(MenuItem item, Set<String> omitted) { this(item, omitted, null); }
        public Selection {
            Objects.requireNonNull(item);
            omitted = immutableSet(omitted);
            if (!item.optional.keySet().containsAll(omitted))
                throw new IllegalArgumentException("只能去掉已明确可选的配料");
            if (promotion != null && (promotion.conditional() || !item.promotions().contains(promotion)))
                throw new IllegalArgumentException("活动价必须对应此菜的直接优惠");
        }
        public static Selection priced(MenuItem item, Set<String> omitted, LocalDate date) {
            if (item.promotions().isEmpty()) return new Selection(item, omitted);
            Selection regular = new Selection(item, omitted);
            int regularPrice = regular.regularPrice();
            Promotion offer = item.promotions().stream()
                .filter(rule -> rule.activeOn(date) && !rule.conditional() && rule.price() < regularPrice)
                .min(Comparator.comparingInt(Promotion::price).thenComparing(Promotion::name)).orElse(null);
            return offer == null ? regular : new Selection(item, omitted, offer);
        }
        public int regularPrice() { return item.price - omitted.stream().mapToInt(x -> item.optional.get(x)).sum(); }
        public int price() { return promotion == null ? regularPrice() : promotion.price(); }
        public Set<String> remainingIngredients() {
            Set<String> result = new LinkedHashSet<>(item.ingredients);
            item.optional.keySet().stream().filter(x -> !omitted.contains(x)).forEach(result::add);
            return result;
        }
        public String label() { return item.name + (omitted.isEmpty() ? "" : "（不加" + String.join("、", omitted) + "）")
            + (promotion == null ? "" : " · " + promotion.name()); }
    }

    public record Plan(List<Selection> items) {
        public Plan {
            items = List.copyOf(items);
            if (items.stream().map(s -> s.item.id).distinct().count() != items.size())
                throw new IllegalArgumentException("同一套餐中不能重复添加同一道菜");
        }
        public int price() { return items.stream().mapToInt(Selection::price).sum(); }
        public int windowCount() { return (int) items.stream().map(s -> s.item.pickupWindow()).distinct().count(); }
        public String label() { return String.join(" + ", items.stream().map(s -> s.item.name).toList()); }
        public String key() {
            return String.join("|", items.stream().map(s -> s.item.id + ":" +
                String.join("/", new TreeSet<>(s.omitted))).sorted().toList());
        }
        public boolean hasDemo() { return items.stream().anyMatch(s -> s.item.demo); }
    }

    static final int MAX_BUDGET_CENTS = 100_000;

    static void validateBudget(int budget) {
        if (budget <= 0 || budget > MAX_BUDGET_CENTS) throw new IllegalArgumentException("预算应大于 0 且不超过 1000 元");
    }

    public static String clean(String value) { return value == null ? "" : value.strip(); }
    public static Set<String> terms(String text) {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        for (String term : clean(text).split("[,，、;；|\\r\\n]+")) if (!term.isBlank()) set.add(term.strip());
        return Collections.unmodifiableSet(set);
    }
    public static Set<String> immutableSet(Collection<String> values) {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        for (String v : values) if (!clean(v).isEmpty()) set.add(clean(v));
        return Collections.unmodifiableSet(set);
    }
    static final Map<String, String> MENU_ALIASES = Map.of(
        "西红柿", "番茄", "马铃薯", "土豆", "洋芋", "土豆", "西蓝花", "西兰花", "肉沫", "肉末");

    static String menuText(String text) {
        String result = Normalizer.normalize(clean(text), Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        for (var alias : MENU_ALIASES.entrySet()) result = result.replace(alias.getKey(), alias.getValue());
        return result;
    }

    private static String normalized(String text) {
        return menuText(text).replace("鸡胸肉", "鸡肉").replace("鸡腿肉", "鸡肉")
            .replace("蛋类", "蛋").replace("乳制品", "奶").replace("奶类", "奶").replace("黄豆", "大豆")
            .replace("豆腐", "大豆豆腐").replace("豆浆", "大豆豆浆").replace("花生米", "花生");
    }
    public static boolean matches(String actual, String term) {
        if(clean(term).isBlank())return false;
        String a=normalized(actual),t=normalized(term);
        if(a.contains(t))return true;
        List<String> group=switch(t){
            case "海鲜" -> List.of("鱼","虾","蟹","蛤","蚝","贝","鱿鱼","章鱼");
            case "甲壳类" -> List.of("虾","蟹");
            case "贝类" -> List.of("蛤","蚝","贝","贻贝");
            case "坚果" -> List.of("花生","核桃","腰果","杏仁","榛子","开心果","松子");
            case "麸质" -> List.of("小麦","大麦","黑麦");
            default -> List.of();
        };
        return group.stream().anyMatch(a::contains);
    }
    public static boolean anyMatch(Collection<String> values, String term) {
        return values.stream().anyMatch(v -> matches(v, term));
    }
    public static int cents(String value) {
        if (!clean(value).matches("\\d+(\\.\\d{1,2})?")) throw new IllegalArgumentException("金额请填写最多两位小数的数字");
        try { return new BigDecimal(value.strip()).setScale(2, RoundingMode.UNNECESSARY).movePointRight(2).intValueExact(); }
        catch (ArithmeticException e) { throw new IllegalArgumentException("金额超出支持范围"); }
    }
    public static String yuan(int cents) { return BigDecimal.valueOf(cents, 2).toPlainString(); }
    public static String money(int cents) { return "¥" + yuan(cents); }
}

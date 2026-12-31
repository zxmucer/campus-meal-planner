package edu.campusmeal;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;
import static edu.campusmeal.Domain.*;

/** A 模块：硬条件筛选 → 按模板组合 → 预算与搜索检查 → 可解释排序。 */
public final class Recommender {
    public enum EmptyReason { NONE, NO_SOURCE_DATA, DATE_OR_MEAL, UNVERIFIED, WANTED, BUDGET, ALLERGY, AVOIDED, WINDOWS, OTHER }
    public record Result(List<Plan> plans, int eligibleItems, Map<String, Integer> rejected, String message,
                         EmptyReason emptyReason, int minimumBudget) {
        public Result(List<Plan> plans, int eligibleItems, Map<String,Integer> rejected, String message, EmptyReason emptyReason) {
            this(plans, eligibleItems, rejected, message, emptyReason, 0);
        }
        public int unresolvedAllergyItems() { return rejected.getOrDefault(UNCLEAR_ALLERGY, 0); }
    }

    private static final String NOT_SERVED = "未在所选日期 / 餐次供应";
    private static final String UNVERIFIED = "配料信息未核实";
    private static final String KNOWN_ALLERGY = "已知过敏成分";
    private static final String UNCLEAR_ALLERGY = "配料表述不明确，请核对菜单资料";
    private static final String FIXED_AVOIDED = "含不能去掉的忌口成分";
    private static final String DISH_AVOIDED = "菜名在排除列表中";

    private record Merit(int price, int windows, int score) {}
    private record Ranked(Plan plan, String key, Merit merit) {}
    private record Priced(Selection selection, int price) {}
    record CanteenChoice(Plan plan, int rank) {}
    record Adjustment(String field, String canteen, int value) {}
    @FunctionalInterface
    private interface CombinationVisitor {
        void visit(Plan plan, int price);
    }
    private enum StapleFamily { RICE, NOODLES, WHEAT_FOODS, PORRIDGE, CORN_OR_TUBERS, OTHER }
    private static final Pattern NOODLE_NAME = Pattern.compile("面$|面条|意面|拉面|米线|米粉|河粉|粉丝|粉$|馕粉");
    private static final Pattern WHEAT_FOOD_NAME = Pattern.compile("馒头|馍|窝头|花卷|包子|菜包|肉包|豆包|饺|馄饨|抄手|烧麦|烧饼|饼$|糖三角|发糕|肉笼");
    private static final Pattern SPICY_NAME = Pattern.compile("酸辣|麻辣|香辣|辣白菜|辣子|辣椒|辣酱|辣油|剁椒|泡椒|尖椒|烧椒|麻椒|辣味|胡辣汤|水煮肉片|水煮鱼");
    private static final Pattern NON_SPICY_NAME = Pattern.compile("不辣|免辣|无辣");
    private static final Set<String> RICE_INGREDIENTS = Set.of("大米", "稻米", "糙米", "紫米", "白米", "米饭", "杂粮饭");
    private static final Set<String> NOODLE_INGREDIENTS = Set.of("面条", "米线", "米粉", "河粉", "粉丝", "意面");
    private static final int VARIETY_SCORE_RANGE = 2;
    private static final int FEATURED_FOOD_LIMIT = 2;

    public Result recommend(List<MenuItem> menu, Request request, Rules rules) {
        Map<String, Integer> rejected = new LinkedHashMap<>();
        List<Selection> constraintEligible = new ArrayList<>();
        List<Selection> eligible = new ArrayList<>();
        for (MenuItem item : menu) {
            String reason = rejection(item, request);
            if (!reason.isEmpty()) { rejected.merge(reason, 1, Integer::sum); continue; }
            Selection selection = select(item, request);
            constraintEligible.add(selection);
            if (selection.price() > request.budget()) { rejected.merge("单品超出预算", 1, Integer::sum); continue; }
            eligible.add(selection);
        }
        Map<String, Ranked> candidates = new LinkedHashMap<>();
        visitQualified(eligible, request, rules, (plan, merit) -> {
            String key = plan.key();
            candidates.putIfAbsent(key, new Ranked(plan, key, merit));
        });
        List<Plan> plans = candidates.values().stream().sorted(planOrder(request.mode())).map(Ranked::plan).toList();
        EmptyState state = plans.isEmpty() ? diagnose(menu, request, rules, constraintEligible, rejected) :
            new EmptyState(EmptyReason.NONE, "已找到 " + plans.size() + " 份符合条件的套餐");
        return new Result(plans, eligible.size(), Collections.unmodifiableMap(rejected), state.message(), state.reason(), state.minimumBudget());
    }

    Map<String,CanteenChoice> bestByCanteen(List<MenuItem> menu, Request request, Rules rules) {
        List<Selection> eligible = new ArrayList<>();
        for (MenuItem item : menu) {
            if (!rejection(item, request).isEmpty()) continue;
            Selection selection = select(item, request);
            if (selection.price() <= request.budget()) eligible.add(selection);
        }
        Comparator<Merit> order = meritOrder(request.mode());
        // Keep the distinct ranking tiers, but only retain one actual plan per canteen.
        Set<Merit> tiers = new HashSet<>();
        Map<String,Ranked> best = new HashMap<>();
        visitQualified(eligible, request, rules, (plan, merit) -> {
            tiers.add(merit);
            String canteen = plan.items().getFirst().item().canteen();
            Ranked current = best.get(canteen);
            int position = current == null ? -1 : order.compare(merit, current.merit());
            if (position > 0) return;
            String key = plan.key();
            if (position < 0 || key.compareTo(current.key()) < 0)
                best.put(canteen, new Ranked(plan, key, merit));
        });
        Map<Merit,Integer> ranks = new HashMap<>();
        for (Merit merit : tiers.stream().sorted(order).toList()) ranks.put(merit, ranks.size() + 1);
        Map<String,CanteenChoice> choices = new HashMap<>();
        best.forEach((canteen, candidate) -> choices.put(canteen,
            new CanteenChoice(candidate.plan(), ranks.get(candidate.merit()))));
        return choices;
    }

    private static Comparator<Merit> meritOrder(Mode mode) {
        Comparator<Merit> byPrice = Comparator.comparingInt(Merit::price);
        Comparator<Merit> byWindows = Comparator.comparingInt(Merit::windows);
        return mode == Mode.ECONOMY ? byPrice.thenComparing(byWindows)
            : Comparator.comparingInt(Merit::score).reversed().thenComparing(byWindows).thenComparing(byPrice);
    }

    private static Comparator<Ranked> planOrder(Mode mode) {
        return Comparator.comparing(Ranked::merit, meritOrder(mode)).thenComparing(Ranked::key);
    }

    private void visitQualified(List<Selection> selections, Request request, Rules rules, BiConsumer<Plan,Merit> visitor) {
        visitCombinations(selections, rules, request.budget(), (plan, price) -> {
            int windows = plan.windowCount();
            if (request.maxWindows() > 0 && windows > request.maxWindows()) return;
            if (!matchesContent(plan, request, rules)) return;
            visitor.accept(plan, new Merit(price, windows, score(plan, request.mode())));
        });
    }

    private boolean matchesContent(Plan plan, Request request, Rules rules) {
        return (!rules.requireVegetable() || hasTag(plan, "蔬菜")) &&
            (!rules.requireProtein() || hasTag(plan, "蛋白来源")) && matchesWanted(plan, request);
    }

    Adjustment singleAdjustment(List<MenuItem> menu, Request request, Rules rules, Set<String> canteens) {
        List<Selection> choices = menu.stream().filter(item -> canteens.contains(item.canteen()))
            .filter(item -> rejection(item, request).isEmpty()).map(item -> select(item, request)).toList();
        Comparator<Adjustment> byValue = Comparator.comparingInt(Adjustment::value).thenComparing(Adjustment::canteen);
        class Changes { Adjustment budget; Adjustment windows; }
        Changes changes = new Changes();
        visitCombinations(choices, rules, MAX_BUDGET_CENTS, (plan, price) -> {
            if (!matchesContent(plan, request, rules)) return;
            String canteen = plan.items().getFirst().item().canteen();
            int windows = plan.windowCount();
            boolean moreWindows = request.maxWindows() != 0 && windows > request.maxWindows();
            if (price <= request.budget() && moreWindows) {
                Adjustment candidate = new Adjustment("windows", canteen, windows);
                if (changes.windows == null || byValue.compare(candidate, changes.windows) < 0) changes.windows = candidate;
            }
            if (price > request.budget() && !moreWindows) {
                Adjustment candidate = new Adjustment("budget", canteen, price);
                if (changes.budget == null || byValue.compare(candidate, changes.budget) < 0) changes.budget = candidate;
            }
        });
        // Prefer a viable option without asking the member to spend more.
        return changes.windows != null ? changes.windows : changes.budget;
    }

    /** 先选同档或接近的不同菜品，候选不足时再补入相似搭配。 */
    public static List<Plan> shortlist(List<Plan> ranked, int limit, Mode mode) {
        if (limit <= 0 || ranked.isEmpty()) return List.of();
        Recommender engine = new Recommender();
        List<Plan> featured = new ArrayList<>(Math.min(ranked.size(), limit));
        List<Plan> repeated = new ArrayList<>();
        Map<String, Integer> foodUses = new HashMap<>();
        Map<String, Integer> sourceUses = new HashMap<>();
        boolean diversify = mode != Mode.ECONOMY && !ranked.getFirst().hasDemo();
        int lowestComparableScore = engine.score(ranked.getFirst(), mode) - VARIETY_SCORE_RANGE;
        int start = 0;
        while (start < ranked.size() && featured.size() < limit) {
            Merit tier = engine.featuredTier(ranked.get(start), mode);
            int end = start + 1;
            while (end < ranked.size() && tier.equals(engine.featuredTier(ranked.get(end), mode))) end++;
            if (diversify && tier.score() < lowestComparableScore) {
                appendRepeated(featured, repeated, limit);
                diversify = false;
            }
            if (featured.size() == limit) break;
            int tierLimit = diversify ? end - start : limit - featured.size();
            List<Plan> choices = rotateStaples(ranked.subList(start, end), tierLimit);
            boolean varyProtein = diversify && (mode == Mode.FITNESS || mode == Mode.EVERYDAY);
            if (varyProtein && mode == Mode.FITNESS) {
                choices.sort(Comparator.comparingInt(Plan::windowCount));
                choices = rotateProtein(choices);
            }
            for (Plan plan : choices) {
                if (featured.size() == limit) break;
                if (diversify) {
                    List<String> names = plan.items().stream().map(selection -> menuText(selection.item().name())).distinct().toList();
                    Set<String> sources = varyProtein ? proteinSources(plan).keySet() : Set.of();
                    if (names.stream().anyMatch(name -> foodUses.getOrDefault(name, 0) >= FEATURED_FOOD_LIMIT)
                        || varyProtein && names.size() == 1 && foodUses.containsKey(names.getFirst())
                        || !sources.isEmpty() && sources.stream().allMatch(s -> sourceUses.getOrDefault(s, 0) >= FEATURED_FOOD_LIMIT)) {
                        if (repeated.size() < limit) repeated.add(plan);
                        continue;
                    }
                    names.forEach(name -> foodUses.merge(name, 1, Integer::sum));
                    sources.forEach(s -> sourceUses.merge(s, 1, Integer::sum));
                }
                featured.add(plan);
            }
            start = end;
        }
        if (diversify) appendRepeated(featured, repeated, limit);
        return List.copyOf(featured);
    }

    private static void appendRepeated(List<Plan> featured, List<Plan> repeated, int limit) {
        featured.addAll(repeated.subList(0, Math.min(repeated.size(), limit - featured.size())));
    }

    // 仅按窗口登记的配料归类。肉丝、肉片不推断肉种，也不估算蛋白质克数。
    private static String proteinFamily(String ingredient) {
        return switch (ingredient) {
            case "鸡蛋", "滑蛋", "鸭蛋", "鹌鹑蛋", "煎蛋" -> "蛋";
            case "鸡肉", "鸡腿", "鸡块", "鸡排", "鸡丝", "鸡胸", "鸡胸肉", "鸡翅", "手撕鸡", "海南鸡", "烤鸭", "鸭腿", "鸭肉" -> "禽";
            case "牛肉", "肥牛", "牛腩" -> "牛";
            case "羊肉", "肥羊" -> "羊";
            case "猪肉", "五花肉", "猪排", "肉末", "肉沫", "肉片", "肉丝", "排骨" -> "其他肉";
            case "烤鱼", "鱼片", "鱼", "虾仁", "虾", "鱿鱼" -> "水产";
            case "豆腐", "豆腐皮", "豆干", "豆浆", "千张", "黄豆" -> "豆";
            default -> "";
        };
    }

    private static Map<String,String> proteinSources(Plan plan) {
        Map<String,String> sources = new LinkedHashMap<>();
        for (Selection s : plan.items()) {
            if (s.item().kind() == Kind.STAPLE || !s.item().tags().contains("蛋白来源")) continue;
            for (String part : s.remainingIngredients()) {
                String family = proteinFamily(part);
                if (!family.isEmpty()) sources.putIfAbsent(family, part);
            }
        }
        return sources;
    }

    // 同分时保留首选，每类先展示一份，剩余的仍按原主食轮换顺序补齐。
    private static List<Plan> rotateProtein(List<Plan> choices) {
        Set<String> seen = new HashSet<>();
        List<Plan> first = new ArrayList<>(), rest = new ArrayList<>();
        for (Plan plan : choices) {
            boolean fresh = seen.addAll(proteinSources(plan).keySet());
            (first.isEmpty() || fresh ? first : rest).add(plan);
        }
        first.addAll(rest);
        return first;
    }

    private Merit featuredTier(Plan plan, Mode mode) {
        return mode == Mode.ECONOMY ? new Merit(plan.price(), plan.windowCount(), 0) : new Merit(0, 0, score(plan, mode));
    }

    // 输入已经过预算、餐次、忌口等硬条件校验。按目标分组，再在每组内轮换主食。
    List<Plan> drawByGoal(List<Plan> eligible, int limit, Mode mode, Random random) {
        if (limit <= 0 || eligible.isEmpty()) return List.of();
        if (mode == Mode.EVERYDAY) return sampleDraws(eligible, limit, random);
        int minimum = eligible.stream().mapToInt(Plan::price).min().orElseThrow();
        Map<Integer,List<Plan>> pools = new TreeMap<>();
        for (Plan plan : eligible) {
            int group;
            if (mode == Mode.ECONOMY) {
                // 最低价到最低价 + 2 元为第一档，抽完才进入下一档。金额单位为分。
                group = Math.max(0, plan.price() - minimum - 1) / 200;
            } else {
                var score = preferenceScore(plan, mode);
                if (mode == Mode.FITNESS) {
                    group = (score.protein() > 0 ? 0 : 2) + (score.friedPenalty() > 0 ? 1 : 0);
                } else {
                    boolean marked = score.vegetables() > 0 || score.steamed() > 0;
                    group = score.friedPenalty() + score.spicyPenalty() > 0 ? 2 : marked ? 0 : 1;
                }
            }
            pools.computeIfAbsent(group, key -> new ArrayList<>()).add(plan);
        }
        var batch = new ArrayList<Plan>(Math.min(limit, eligible.size()));
        for (List<Plan> pool : pools.values()) {
            batch.addAll(sampleDraws(pool, limit - batch.size(), random));
            if (batch.size() == limit) break;
        }
        return List.copyOf(batch);
    }

    static List<Plan> sampleDraws(List<Plan> candidates, int limit, Random random) {
        if (limit <= 0 || candidates.isEmpty()) return List.of();
        Map<Selection, StapleFamily> families = new IdentityHashMap<>();
        Map<StapleFamily, List<Plan>> pools = new EnumMap<>(StapleFamily.class);
        for (Plan plan : candidates) {
            StapleFamily family = families.computeIfAbsent(plan.items().getFirst(), Recommender::stapleFamily);
            pools.computeIfAbsent(family, ignored -> new ArrayList<>()).add(plan);
        }
        var queues = new ArrayList<Deque<Plan>>();
        for (List<Plan> pool : pools.values()) {
            Collections.shuffle(pool, random);
            queues.add(new ArrayDeque<>(pool));
        }
        Collections.shuffle(queues, random);
        var drawn = new ArrayList<Plan>(Math.min(candidates.size(), limit));
        appendRotation(drawn, queues, limit);
        return List.copyOf(drawn);
    }

    private static final class StapleChoices {
        final Set<String> featuredDishes = new HashSet<>();
        final Deque<Plan> distinct = new ArrayDeque<>();
        final Deque<Plan> similar = new ArrayDeque<>();

        void add(Plan plan, int limit) {
            if (distinct.size() == limit) return;
            List<String> names = mealDishes(plan);
            if (Collections.disjoint(featuredDishes, names)) {
                featuredDishes.addAll(names);
                distinct.addLast(plan);
            } else if (similar.size() < limit) {
                similar.addLast(plan);
            }
        }
    }

    private static List<String> mealDishes(Plan plan) {
        return plan.items().stream().filter(selection -> selection.item().kind() != Kind.STAPLE)
            .map(selection -> menuText(selection.item().name())).distinct().toList();
    }

    private static List<Plan> rotateStaples(List<Plan> ranked, int limit) {
        Map<Selection, StapleFamily> families = new IdentityHashMap<>();
        Map<StapleFamily, StapleChoices> byFamily = new LinkedHashMap<>();
        for (Plan plan : ranked) {
            StapleFamily type = families.computeIfAbsent(plan.items().getFirst(), Recommender::stapleFamily);
            byFamily.computeIfAbsent(type, unused -> new StapleChoices()).add(plan, limit);
        }
        List<Plan> featured = new ArrayList<>(Math.min(ranked.size(), limit));
        appendRotation(featured, byFamily.values().stream().map(group -> group.distinct).toList(), limit);
        appendRotation(featured, byFamily.values().stream().map(group -> group.similar).filter(queue -> !queue.isEmpty()).toList(), limit);
        return featured;
    }

    private static void appendRotation(List<Plan> featured, List<Deque<Plan>> families, int limit) {
        var rotation = new ArrayDeque<>(families);
        while (!rotation.isEmpty() && featured.size() < limit) {
            var family = rotation.removeFirst();
            featured.add(family.removeFirst());
            if (!family.isEmpty()) rotation.addLast(family);
        }
    }

    // 只限定套餐的主食或整份餐，保留同食堂单点菜供组合。
    List<MenuItem> personalMenu(List<MenuItem> menu, Request request, String canteen, String staple) {
        if (canteen.isBlank() && staple.isBlank()) return menu;
        StapleFamily family;
        try { family = staple.isBlank() ? null : StapleFamily.valueOf(staple); }
        catch (IllegalArgumentException invalid) { throw new IllegalArgumentException("请选择菜单中的主食类型"); }
        return menu.stream()
            .filter(item -> canteen.isBlank() || item.canteen().equals(canteen))
            .filter(item -> family == null || item.kind() == Kind.DISH
                || item.kind() != Kind.CATALOG && stapleFamily(select(item, request)) == family)
            .toList();
    }

    private static StapleFamily stapleFamily(Selection base) {
        String name = base.item().name().replaceFirst("[（(].*$", "").strip();
        if (name.contains("粥") || name.contains("稀饭")) return StapleFamily.PORRIDGE;
        if (name.endsWith("饭") || name.endsWith("饭套餐") || name.contains("饭团") || name.equals("紫米")) return StapleFamily.RICE;
        if (name.equals("玉米") || name.equals("红薯") || name.equals("紫薯") || name.equals("贝贝瓜"))
            return StapleFamily.CORN_OR_TUBERS;
        if (NOODLE_NAME.matcher(name).find() || name.startsWith("小面")) return StapleFamily.NOODLES;
        if (WHEAT_FOOD_NAME.matcher(name).find() || name.endsWith("包") || name.equals("锅贴")) return StapleFamily.WHEAT_FOODS;
        Set<String> ingredients = base.remainingIngredients();
        if (!Collections.disjoint(ingredients, NOODLE_INGREDIENTS)) return StapleFamily.NOODLES;
        if (!Collections.disjoint(ingredients, RICE_INGREDIENTS)) return StapleFamily.RICE;
        return StapleFamily.OTHER;
    }

    public String rejection(MenuItem item, Request request) {
        return rejection(item, request, true);
    }

    private String rejection(MenuItem item, Request request, boolean requireVerified) {
        if (!item.served(request.date(), request.meal())) return NOT_SERVED;
        if (!item.fixedPrice()) return "该菜品须到窗口询价";
        if (item.kind() == Kind.CATALOG) return "仅在菜单中展示的单品";
        if (!request.allergies().isEmpty()) {
            Set<String> recorded = new LinkedHashSet<>(item.ingredients());
            recorded.addAll(item.optional().keySet()); recorded.addAll(item.allergens());
            AllergyMatcher.Finding finding = AllergyMatcher.assess(recorded, request.allergies(), item.notes());
            if (finding == AllergyMatcher.Finding.MATCH) return KNOWN_ALLERGY;
            if (item.demo()) return UNVERIFIED;
            if (requireVerified && finding == AllergyMatcher.Finding.UNCLEAR) return UNCLEAR_ALLERGY;
            if (requireVerified && !item.verified()) return UNVERIFIED;
        }
        if (request.avoided().stream().anyMatch(term -> menuText(item.name()).equals(menuText(term))))
            return DISH_AVOIDED;
        Set<String> fixedKnown=new LinkedHashSet<>(item.ingredients());
        for(String allergen:item.allergens())
            if(!item.optional().containsKey(allergen))fixedKnown.add(allergen);
        if (request.avoided().stream().anyMatch(term -> anyMatch(fixedKnown, term)))
            return FIXED_AVOIDED;
        return "";
    }

    private Selection select(MenuItem item, Request request) {
        Set<String> omitted = new LinkedHashSet<>();
        for (String ingredient : item.optional().keySet())
            if (request.avoided().stream().anyMatch(term -> matches(ingredient, term))) omitted.add(ingredient);
        return Selection.priced(item, omitted, request.date());
    }

    private void visitCombinations(List<Selection> choices, Rules rules, int ceiling, CombinationVisitor visitor) {
        List<Priced> staples = new ArrayList<>();
        Map<String,List<Priced>> dishesByCanteen = new HashMap<>();
        for (Selection selection : choices) {
            int price = selection.price();
            switch (selection.item().kind()) {
                case STAPLE -> staples.add(new Priced(selection, price));
                case DISH -> dishesByCanteen.computeIfAbsent(selection.item().canteen(), unused -> new ArrayList<>())
                    .add(new Priced(selection, price));
                case COMPLETE -> {
                    if (price <= ceiling) visitor.visit(new Plan(List.of(selection)), price);
                }
                case CATALOG -> { }
            }
        }
        // 每份主食只搭配同一食堂、同一资料来源的单点菜。
        for (Priced staple : staples) {
            MenuItem item = staple.selection().item();
            List<Priced> dishes = dishesByCanteen.getOrDefault(item.canteen(), List.of());
            for (int i = 0; i < dishes.size(); i++) {
                Priced first = dishes.get(i);
                int pairPrice = staple.price() + first.price();
                if (first.selection().item().demo() != item.demo() || pairPrice > ceiling) continue;
                visitor.visit(new Plan(List.of(staple.selection(), first.selection())), pairPrice);
                if (rules.maxDishes() != 2) continue;
                for (int j = i + 1; j < dishes.size(); j++) {
                    Priced second = dishes.get(j);
                    int total = pairPrice + second.price();
                    if (second.selection().item().demo() == item.demo() && total <= ceiling)
                        visitor.visit(new Plan(List.of(staple.selection(), first.selection(), second.selection())), total);
                }
            }
        }
    }

    private record EmptyState(EmptyReason reason, String message, int minimumBudget) {
        EmptyState(EmptyReason reason, String message) { this(reason, message, 0); }
    }

    private EmptyState diagnose(List<MenuItem> menu, Request request, Rules rules, List<Selection> choices,
                                Map<String, Integer> rejected) {
        if (menu.isEmpty()) return new EmptyState(EmptyReason.NO_SOURCE_DATA, "当前菜单来源没有菜品。可查看菜单管理。");
        List<MenuItem> served = menu.stream().filter(i -> i.served(request.date(), request.meal())).toList();
        if (served.isEmpty()) return new EmptyState(EmptyReason.DATE_OR_MEAL,
            request.date() + " " + request.meal() + " 没有可供应的菜品。可换一个日期或餐次。");
        boolean incompleteRecords = rejected.containsKey(UNVERIFIED) || rejected.containsKey(UNCLEAR_ALLERGY);
        if (incompleteRecords && (choices.isEmpty() || hasUnverifiedOption(served, choices, request, rules)))
            return new EmptyState(EmptyReason.UNVERIFIED,
                "部分菜品的配料未核实或表述不明确，已从过敏筛选中排除。请核对该餐次的实采菜单。");
        if (choices.isEmpty()) {
            if (rejected.getOrDefault(KNOWN_ALLERGY, 0) == served.size())
                return new EmptyState(EmptyReason.ALLERGY, "该餐次可供应的菜品都记录了需要避开的过敏成分。可查看其他餐次。");
            if (rejected.getOrDefault(FIXED_AVOIDED, 0) + rejected.getOrDefault(DISH_AVOIDED, 0) == served.size())
                return new EmptyState(EmptyReason.AVOIDED, "该餐次可供应的菜品都在排除范围内。可核对排除条件或查看其他餐次。");
            return new EmptyState(EmptyReason.OTHER, "现有过敏、忌口或配料核实条件下，没有可组合的菜品。可核对菜单资料或餐次。");
        }
        List<String> missing = request.wanted().stream().filter(term -> choices.stream().noneMatch(s -> matchesWanted(s, term))).toList();
        if (!missing.isEmpty()) return new EmptyState(EmptyReason.WANTED, "在符合当前食材条件的菜品中找不到「" +
            String.join("、", missing) + "」。可核对想吃的食物或换一个餐次。");

        // 只在没有结果时忽略价格上限计算诊断；过敏、忌口和来源限制仍生效。
        class MatchScan { boolean hasStructure; boolean windowLimitBlocked; int lowest = Integer.MAX_VALUE; }
        MatchScan scan = new MatchScan();
        visitCombinations(choices, rules, Integer.MAX_VALUE, (plan, price) -> {
            if (!structureIssues(plan, rules).isEmpty()) return;
            scan.hasStructure = true;
            if (!matchesWanted(plan, request)) return;
            if (request.permits(plan)) scan.lowest = Math.min(scan.lowest, price);
            else if (price <= request.budget()) scan.windowLimitBlocked = true;
        });
        if (scan.windowLimitBlocked) return new EmptyState(EmptyReason.WINDOWS,
            "有满足预算和食材条件的套餐，但需要到更多窗口取餐。可以调整窗口上限。");
        if (scan.lowest != Integer.MAX_VALUE && scan.lowest > request.budget())
            return new EmptyState(EmptyReason.BUDGET, "满足其他条件的套餐最低 " + money(scan.lowest) +
                "，超出预算 " + money(request.budget()) + "。可核对预算或换一个餐次。", scan.lowest);
        if (scan.hasStructure && scan.lowest == Integer.MAX_VALUE && !request.wanted().isEmpty())
            return new EmptyState(EmptyReason.WANTED, "可组成的套餐无法同时包含「" + String.join("、", request.wanted()) +
                "」。可核对想吃的食物或换一个餐次。");
        return new EmptyState(EmptyReason.OTHER, "请核对餐次、预算和食材条件，并确认同一食堂有符合规则的整份餐或主食和单点菜。");
    }

    private boolean hasUnverifiedOption(List<MenuItem> served, List<Selection> verified, Request request, Rules rules) {
        // 未核实的菜品只用于判断提示类型，不加入推荐结果。
        List<Selection> diagnostic = new ArrayList<>(verified);
        served.stream().filter(item -> {
            String reason = rejection(item, request);
            return (reason.equals(UNVERIFIED) || reason.equals(UNCLEAR_ALLERGY)) && rejection(item, request, false).isEmpty();
        })
            .map(item -> select(item, request)).forEach(diagnostic::add);
        boolean[] found = {false};
        visitCombinations(diagnostic, rules, request.budget(), (plan, price) -> {
            if (!found[0] && request.permits(plan) && structureIssues(plan, rules).isEmpty() && matchesWanted(plan, request)) found[0] = true;
        });
        return found[0];
    }

    public boolean matchesWanted(Plan plan, Request request) {
        return request.wanted().stream().allMatch(term -> plan.items().stream().anyMatch(s -> matchesWanted(s, term)));
    }

    private boolean matchesWanted(Selection selection, String term) {
        // 搜菜名时，已去掉的配料不能凭菜名重新算作包含。
        return anyMatch(selection.remainingIngredients(), term) ||
            (!anyMatch(selection.omitted(), term) && matches(selection.item().name(), term));
    }

    public List<String> structureIssues(Plan plan, Rules rules) {
        List<String> issues = new ArrayList<>();
        if (plan.hasDemo() && plan.items().stream().anyMatch(s -> !s.item().demo()))
            issues.add("演示菜品与实采菜品不能组成同一套餐");
        if (plan.items().stream().map(s -> s.item().canteen()).distinct().count() > 1)
            issues.add("套餐菜品须来自同一食堂");
        long complete = plan.items().stream().filter(s -> s.item().kind() == Kind.COMPLETE).count();
        long staples = plan.items().stream().filter(s -> s.item().kind() == Kind.STAPLE).count();
        long dishes = plan.items().stream().filter(s -> s.item().kind() == Kind.DISH).count();
        if (!(complete == 1 && plan.items().size() == 1) &&
            !(complete == 0 && staples == 1 && dishes >= 1 && dishes <= rules.maxDishes()))
            issues.add("需要一份整份餐，或一份主食搭配 1–" + rules.maxDishes() + " 道菜");
        if (rules.requireVegetable() && !hasTag(plan, "蔬菜")) issues.add("缺少带蔬菜标签的菜品");
        if (rules.requireProtein() && !hasTag(plan, "蛋白来源")) issues.add("缺少带蛋白来源标签的菜品");
        return issues;
    }

    public List<String> validate(Plan plan, Request request, Rules rules) {
        List<String> issues = new ArrayList<>(structureIssues(plan, rules));
        if (plan.price() > request.budget()) issues.add("总价超出预算");
        if (!request.permits(plan)) issues.add("超过设定的取餐窗口上限");
        if (!matchesWanted(plan, request)) issues.add("未包含所有想吃的食物");
        for (Selection s : plan.items()) {
            String rejected = rejection(s.item(), request);
            if (!rejected.isBlank()) issues.add(s.item().name() + "：" + rejected);
            if (!s.item().promotions().isEmpty() && !Objects.equals(s.promotion(), Selection.priced(s.item(), s.omitted(), request.date()).promotion()))
                issues.add(s.item().name() + "：活动价格有变化，请重新生成推荐");
            if (request.avoided().stream().anyMatch(term -> anyMatch(s.remainingIngredients(), term)))
                issues.add(s.item().name() + "：仍含排除食材");
        }
        return issues.stream().distinct().toList();
    }

    public int score(Plan plan, Mode mode) {
        return preferenceScore(plan, mode).total();
    }

    record PreferenceScore(int vegetables, int steamed, int protein, int friedPenalty, int spicyPenalty) {
        int total() { return vegetables + steamed + protein - friedPenalty - spicyPenalty; }
        String explanation() {
            List<String> parts = new ArrayList<>();
            if (vegetables > 0) parts.add("蔬菜 +" + vegetables);
            if (steamed > 0) parts.add("蒸煮 +" + steamed);
            if (protein > 0) parts.add("蛋白来源 +" + protein);
            if (friedPenalty > 0) parts.add("油炸 −" + friedPenalty);
            if (spicyPenalty > 0) parts.add("辣味 −" + spicyPenalty);
            if (parts.isEmpty()) return "没有命中本次偏好的加减分项。";
            return "偏好得分 " + total() + "（" + String.join("，", parts) + "）。分数仅用于排序。";
        }
    }

    PreferenceScore preferenceScore(Plan plan, Mode mode) {
        if (mode == Mode.ECONOMY) return new PreferenceScore(0, 0, 0, 0, 0);
        int vegetables = 0, steamed = 0, protein = 0, fried = 0, spicy = 0;
        for (Selection selection : plan.items()) {
            Set<String> tags = selection.item().tags();
            if (tags.contains("油炸")) fried++;
            if (mode == Mode.LIGHT && spicy(selection)) spicy++;
            if (selection.item().kind() == Kind.STAPLE) continue;
            if (tags.contains("蔬菜")) vegetables = 1;
            if (tags.contains("蒸煮")) steamed = 1;
            if (hasIngredientTag(selection, "蛋白来源")) protein = 1;
        }
        if (mode == Mode.EVERYDAY) return new PreferenceScore(2 * vegetables, 0, 2 * protein, 0, 0);
        return mode == Mode.LIGHT ? new PreferenceScore(4 * vegetables, 3 * steamed, 0, 4 * fried, 4 * spicy)
            : new PreferenceScore(2 * vegetables, 2 * steamed, 5 * protein, 4 * fried, 0);
    }

    private static boolean spicy(Selection selection) {
        String name = selection.item().name();
        return !NON_SPICY_NAME.matcher(name).find() && SPICY_NAME.matcher(name).find()
            || selection.remainingIngredients().stream().anyMatch(part -> SPICY_NAME.matcher(part).find());
    }

    /** 用于结果列表的短理由；详情仍保留每道菜的依据。 */
    public String summary(Plan plan, Request request) {
        List<String> parts = new ArrayList<>();
        List<String> wanted = wantedEvidence(plan, request, false);
        if (!wanted.isEmpty()) parts.add(wanted.getFirst());
        else {
            List<String> tags = positiveTags(request.mode()).stream().filter(tag -> plan.items().stream()
                .anyMatch(s -> s.item().kind() != Kind.STAPLE && hasIngredientTag(s, tag))).toList();
            var sources = request.mode() == Mode.FITNESS ? proteinSources(plan).values() : List.<String>of();
            if (!sources.isEmpty()) parts.add("蛋白来源：" + String.join("、", sources));
            else if (!tags.isEmpty()) parts.add("已标注" + String.join("、", tags));
            else {
                Selection lead = leadingDish(plan);
                if (lead != null && !lead.remainingIngredients().isEmpty())
                    parts.add("含" + lead.remainingIngredients().iterator().next());
            }
        }
        if ((request.mode() == Mode.LIGHT || request.mode() == Mode.FITNESS) && hasTag(plan, "油炸"))
            parts.add("含油炸菜");
        if (request.mode() == Mode.LIGHT && plan.items().stream().anyMatch(Recommender::spicy))
            parts.add("有辣味线索");
        List<Selection> adjusted = plan.items().stream().filter(s -> !s.omitted().isEmpty()).toList();
        if (!adjusted.isEmpty()) {
            parts.add(omissionEvidence(adjusted.getFirst()));
            if (adjusted.size() > 1) parts.add("另有" + (adjusted.size() - 1) + "道调整配料");
        }
        plan.items().stream().filter(dish -> dish.promotion() != null).findFirst().ifPresent(dish ->
            parts.add(dish.promotion().name() + " " + money(dish.price())));
        parts.add(budgetEvidence(plan, request));
        return String.join(" · ", parts);
    }

    public List<String> reasons(Plan plan, Request request) {
        List<String> result = new ArrayList<>();
        result.add("总价 " + money(plan.price()) + "，" + budgetEvidence(plan, request));
        if (request.mode() != Mode.ECONOMY) result.add(preferenceScore(plan, request.mode()).explanation());
        List<String> wanted = wantedEvidence(plan, request, true);
        result.addAll(wanted);
        List<String> modeTags = new ArrayList<>(positiveTags(request.mode()));
        if (request.mode() == Mode.LIGHT || request.mode() == Mode.FITNESS) modeTags.add("油炸");
        boolean foundTag = false;
        for (Selection s : plan.items()) {
            List<String> tags = modeTags.stream().filter(tag -> hasIngredientTag(s, tag))
                .filter(tag -> s.item().kind() != Kind.STAPLE || tag.equals("油炸")).toList();
            if (tags.isEmpty()) continue;
            result.add(s.item().name() + "的已记录标签：" + String.join("、", tags) +
                (tags.contains("油炸") ? "（油炸标签降低排序优先级）" : ""));
            foundTag = true;
        }
        if (wanted.isEmpty() && !foundTag) {
            Selection lead = leadingDish(plan);
            if (lead != null && !lead.remainingIngredients().isEmpty())
                result.add(lead.item().name() + "含" + String.join("、", lead.remainingIngredients()));
        }
        if (request.mode() == Mode.LIGHT) {
            for (Selection s : plan.items())
                if (spicy(s)) result.add(s.item().name() + "的菜名或已登记配料有辣味线索，降低清淡优先级");
        }
        result.add(switch (request.mode()) {
            case ECONOMY -> "优先比总价，同价优先少跑窗口。价格和窗口数相同，推荐会换主食和菜品。";
            case EVERYDAY -> "优先搭配有蔬菜和蛋白来源标签的菜。得分接近时，轮换主食和配菜。";
            case LIGHT -> "按配菜或整份餐的已记录标签打分。得分接近时，优先多展示几种菜。";
            case FITNESS -> "同分时优先展示不同的蛋白来源。只参考已登记的食材和做法，未测算营养含量。";
        });
        if (request.maxWindows() > 0) result.add("需到 " + plan.windowCount() + " 个窗口，上限为 " + request.maxWindows());
        for (Selection s : plan.items()) {
            if (!s.omitted().isEmpty()) result.add(s.item().name() + "：" + omissionEvidence(s));
            if (s.promotion() != null)
                result.add(s.item().name() + " · " + s.promotion().name() + " · 优惠价 " + money(s.price()) + "（原价 " + money(s.item().price()) + "）");
        }
        if (plan.hasDemo()) result.add("含演示菜品：价格、食材、做法和位置均待实地核对");
        if (plan.items().stream().anyMatch(s -> !s.item().verified())) result.add("存在配料未完全核实的菜品");
        if (!request.allergies().isEmpty()) result.add("已按录入的过敏成分筛选，取餐前仍需向窗口确认配料和接触情况");
        return result;
    }

    private List<String> positiveTags(Mode mode) {
        return switch (mode) {
            case EVERYDAY -> List.of("蔬菜", "蛋白来源");
            case LIGHT -> List.of("蒸煮", "蔬菜");
            case FITNESS -> List.of("蛋白来源", "蔬菜", "蒸煮");
            case ECONOMY -> List.of();
        };
    }

    private List<String> wantedEvidence(Plan plan, Request request, boolean includeDish) {
        Set<String> reasons = new LinkedHashSet<>();
        for (String term : request.wanted()) {
            String dish = null;
            String ingredient = null;
            for (Selection s : plan.items()) {
                Optional<String> matchedIngredient = s.remainingIngredients().stream().filter(i -> matches(i, term)).findFirst();
                if (matchedIngredient.isPresent()) { dish = s.item().name(); ingredient = matchedIngredient.get(); break; }
                if (dish == null && matchesWanted(s, term)) dish = s.item().name();
            }
            if (ingredient != null) reasons.add((includeDish ? dish : "") + "含" + ingredient);
            else if (dish != null) reasons.add("匹配菜名「" + dish + "」");
        }
        return List.copyOf(reasons);
    }

    private Selection leadingDish(Plan plan) {
        return plan.items().stream().filter(s -> s.item().kind() != Kind.STAPLE).findFirst()
            .orElse(plan.items().isEmpty() ? null : plan.items().getFirst());
    }

    private String omissionEvidence(Selection selection) {
        if (selection.promotion() != null)
            return "不加" + String.join("、", selection.omitted()) + "，按 " + selection.promotion().name() + " 活动价";
        int discount = selection.item().price() - selection.regularPrice();
        return "不加" + String.join("、", selection.omitted()) + "，" +
            (discount == 0 ? "价格不变" : "少 " + money(discount));
    }

    private String budgetEvidence(Plan plan, Request request) {
        int remaining = request.budget() - plan.price();
        return remaining >= 0 ? "预算剩 " + money(remaining) : "超预算 " + money(-remaining);
    }

    private static boolean hasIngredientTag(Selection selection, String tag) {
        if (!selection.item().tags().contains(tag)) return false;
        if (!tag.equals("蛋白来源") || selection.omitted().isEmpty()) return true;
        // 只有已知的蛋白来源被拿掉时才复核，不用不完整的配料表否定原有标签。
        return selection.omitted().stream().noneMatch(item -> !proteinFamily(item).isEmpty())
            || selection.remainingIngredients().stream().anyMatch(item -> !proteinFamily(item).isEmpty());
    }

    private boolean hasTag(Plan plan, String tag) { return plan.items().stream().anyMatch(s -> hasIngredientTag(s, tag)); }
}

package edu.campusmeal;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import static edu.campusmeal.Domain.*;

public final class RankingVerification {
    private static final LocalDate DATE = LocalDate.of(2026, 11, 28);

    public static void main(String[] args) {
        var recommender = new Recommender();
        var rules = Rules.defaults();
        MenuItem staple = item("R", Kind.STAPLE, 200, "A", "窗口甲", "");
        MenuItem protein = item("P", Kind.DISH, 600, "A", "窗口甲", "蛋白来源|蒸煮");
        MenuItem fried = item("F", Kind.DISH, 600, "A", "窗口乙", "蛋白来源|油炸");
        MenuItem sameProtein = item("S", Kind.DISH, 600, "A", "窗口甲", "蛋白来源|蒸煮");
        MenuItem extraWindow = item("W", Kind.DISH, 600, "A", "窗口乙", "蛋白来源|蒸煮");
        List<MenuItem> menu = List.of(staple, protein, fried, sameProtein, extraWindow);

        var fitness = recommender.recommend(menu, request(1400, Mode.FITNESS, "", "", 0), rules).plans();
        check(fitness.getFirst().price() == 800 && fitness.getFirst().windowCount() == 1, "equal tags don't reward adding a second dish");
        check(recommender.score(plan(staple, protein), Mode.FITNESS) == recommender.score(plan(staple, protein, sameProtein), Mode.FITNESS),
            "each positive preference label scores at most once");
        check(recommender.score(plan(staple, protein), Mode.FITNESS) > recommender.score(plan(staple, fried), Mode.FITNESS),
            "steamed protein outranks similarly priced fried protein");
        var economy = recommender.recommend(List.of(staple, extraWindow, protein), request(800, Mode.ECONOMY, "", "", 0), rules).plans();
        check(economy.getFirst().price() == 800 && economy.getFirst().windowCount() == 1 && economy.getLast().windowCount() == 2,
            "economy preserves cents and breaks price ties by pickup count");
        var limited = request(1400, Mode.FITNESS, "", "", 1);
        var shortlisted = recommender.recommend(menu, limited, rules).plans();
        check(!shortlisted.isEmpty() && shortlisted.stream().allMatch(plan -> plan.windowCount() == 1), "window limit filters the full pool");
        check(!recommender.validate(plan(staple, fried), limited, rules).isEmpty(), "edited plan is rechecked against the window limit");
        check(recommender.recommend(List.of(staple, fried), limited, rules).emptyReason() == Recommender.EmptyReason.WINDOWS,
            "the empty state identifies the window constraint");
        Plan plain = plan(item("plain", "普通盖饭", Kind.COMPLETE, 600, "A", "甲", ""));
        Plan marked = plan(staple, protein);
        Plan oily = plan(staple, fried);
        Plan hot = plan(item("hot", "麻辣拌面", Kind.COMPLETE, 801, "A", "甲", "蔬菜"));
        var pool = List.of(oily, plain, hot, marked);
        for (int seed = 0; seed < 20; seed++) {
            var cheap = recommender.drawByGoal(pool, 4, Mode.ECONOMY, new Random(seed));
            check(cheap.size() == 4 && cheap.getLast() == hot && Set.copyOf(cheap).size() == 4,
                "draw uses the cheapest two-yuan band first including its upper boundary");
            check(recommender.drawByGoal(pool, 2, Mode.FITNESS, new Random(seed)).equals(List.of(marked, oily)),
                "draw prioritizes labeled protein and then non-fried choices");
            check(recommender.drawByGoal(pool, 2, Mode.LIGHT, new Random(seed)).equals(List.of(marked, plain)),
                "light draw prefers steamed choices and defers spicy and fried meals");
        }
        verifyVariety(recommender, rules);
        verifyProteinRotation(recommender);
        verifyPersonalMenu(recommender, rules);
        verifyFreshDishesAndLightRanking(recommender, rules);
        verifyMenuAliases(recommender, rules);
        verifyCanteenChoices(recommender, menu);
        verifySharedCanteenAdjustment(recommender);
        System.out.println("QUALITY PASS RANKING");

        List<MenuItem> largerMenu = new ArrayList<>();
        for (int canteen = 0; canteen < 4; canteen++) {
            for (int n = 0; n < 6; n++) largerMenu.add(item("r" + canteen + "_" + n, Kind.STAPLE, 100, "A" + canteen, "同一个窗口", ""));
            for (int n = 0; n < 24; n++) largerMenu.add(item("d" + canteen + "_" + n, Kind.DISH, 100, "A" + canteen, "同一个窗口", "蔬菜"));
        }
        var mixedMenuRequest = request(1500, Mode.LIGHT, "", "", 1);
        long start = System.nanoTime();
        var scale = recommender.recommend(largerMenu, mixedMenuRequest, rules).plans();
        check(Recommender.shortlist(scale, 12, Mode.LIGHT).size() == 12, "a menu with only one staple family still fills the shortlist");
        long timeMs = (System.nanoTime() - start) / 1_000_000;
        check(scale.size() == 7_200 && scale.stream().map(Plan::key).distinct().count() == 7_200, "120 dishes produce 7200 distinct plans");
        check(scale.stream().allMatch(plan -> plan.price() <= 1500 && plan.windowCount() == 1), "large candidate set respects fixed rules");
        System.out.println("PERFORMANCE 120 menu items, 7200 plans, " + timeMs + " ms (limit 3000 ms)");
        check(timeMs <= 3000, "recommendation latency exceeds the classroom workload target");
        long compareStart = System.nanoTime();
        var frontier = PlanTradeoffs.frontier(scale, Mode.LIGHT, recommender);
        long compareMs = (System.nanoTime() - compareStart) / 1_000_000;
        check(frontier.size() == 1 && frontier.getFirst().equivalentCount() == 576
            && frontier.getFirst().metrics().price() == 200, "same-score plans keep the cheapest equivalent group");
        check(compareMs <= 3000, "comparison latency exceeds the classroom workload target");
        System.out.println("COMPARISON PERFORMANCE 7200 plans, " + compareMs + " ms (limit 3000 ms)");
        System.out.println("QUALITY PASS PERFORMANCE");
    }

    private static void verifySharedCanteenAdjustment(Recommender recommender) {
        var rice = item("common-rice", Kind.STAPLE, 100, "共同食堂", "主食窗口", "");
        var greens = item("greens", Kind.DISH, 300, "共同食堂", "青菜窗口", "蔬菜");
        var other = item("other-meal", Kind.COMPLETE, 300, "另一食堂", "面食窗口", "蔬菜");
        var menu = List.of(rice, greens, other);
        var rules = new Rules(1, true, false);
        var mine = request(400, Mode.EVERYDAY, "白菜", "", 1);
        var friend = request(400, Mode.EVERYDAY, "", "other-meal", 2);
        var me = new GroupDining.Member("甲", mine);
        var team = List.of(me, new GroupDining.Member("乙", friend));
        var groups = GroupDining.recommend(menu, team, DATE, "午餐", rules);
        check(groups.meetings().isEmpty(), "the members start with different eligible canteens");
        var assistance = GroupDining.assist(menu, groups.availability(), me, rules);
        check(assistance.canteens().equals(List.of("另一食堂")) &&
            new Recommender.Adjustment("windows", "共同食堂", 2).equals(assistance.adjustment()),
            "the adjustment can recommend a second window while keeping the same cost and food");
        check(recommender.singleAdjustment(menu, request(399, Mode.EVERYDAY, "", "", 1), rules, Set.of("共同食堂")) == null,
            "do not promise a joint option when both budget and windows would have to change");
        check(recommender.singleAdjustment(menu, request(300, Mode.ECONOMY, "", "", 2), rules, Set.of("共同食堂"))
            .equals(new Recommender.Adjustment("budget", "共同食堂", 400)),
            "give the exact minimum in the other members' shared canteen");
        var egg = item("eggs", Kind.DISH, 300, "共同食堂", "鸡蛋窗口", "蛋白来源");
        check(new Recommender.Adjustment("windows", "共同食堂", 3).equals(recommender.singleAdjustment(
            List.of(rice, greens, egg), request(700, Mode.EVERYDAY, "", "", 2),
            new Rules(2, true, true), Set.of("共同食堂"))), "the precise larger window count can be three");
        var allergy = new Request(300, Mode.ECONOMY, DATE, "午餐", Set.of(), Set.of(), Set.of("白菜"), 2);
        check(recommender.singleAdjustment(menu, allergy, rules, Set.of("共同食堂")) == null,
            "food that fails the stated allergy check never becomes an adjustment");
        System.out.println("PASS: room advice distinguishes budget, windows, joint feasibility and allergy constraints.");
    }

    private static void verifyCanteenChoices(Recommender recommender, List<MenuItem> mixedWindows) {
        List<MenuItem> menu = new ArrayList<>(mixedWindows);
        menu.addAll(DemoMenus.create());
        menu.addAll(GroupDining.demoMenu());
        int cases = 0;
        for (Mode mode : Mode.values()) {
            var requests = List.of(request(1400, mode, "", "", 0), request(1600, mode, "大米", "鸡蛋", 2),
                request(1000, mode, "面条", "香菜", 1),
                new Request(3000, mode, DATE, "午餐", Set.of(), Set.of(), Set.of("鸡蛋"), 0),
                new Request(1200, mode, DATE, "早餐", Set.of(), Set.of(), Set.of(), 0));
            for (Rules rules : List.of(Rules.defaults(), new Rules(1, false, false),
                    new Rules(2, true, true))) {
                for (Request request : requests) {
                    var expected = new HashMap<String,Recommender.CanteenChoice>();
                    List<Integer> previous = List.of();
                    int rank = 0;
                    for (Plan plan : recommender.recommend(menu, request, rules).plans()) {
                        var values = List.of(plan.price(), plan.windowCount(), recommender.score(plan, request.mode()));
                        if (!previous.equals(values)) rank++;
                        previous = values;
                        expected.putIfAbsent(plan.items().getFirst().item().canteen(), new Recommender.CanteenChoice(plan, rank));
                    }
                    check(recommender.bestByCanteen(menu, request, rules).equals(expected),
                        "group canteen choices match the complete personal ranking");
                    cases++;
                }
            }
        }
        System.out.println("PASS: exact canteen plans and ranks match full recommendation in " + cases + " cases.");
    }

    private static void verifyVariety(Recommender recommender, Rules rules) {
        List<MenuItem> menu = DemoMenus.create();
        MenuItem rice = menu.get(0), bun = menu.get(2), side = menu.get(3), vegetables = menu.get(9);
        check(recommender.score(plan(rice, side), Mode.LIGHT) == recommender.score(plan(bun, side), Mode.LIGHT),
            "a plain steamed staple does not make otherwise identical meals rank differently");
        check(recommender.score(plan(rice, side), Mode.EVERYDAY) > recommender.score(plan(rice, vegetables), Mode.EVERYDAY),
            "everyday mode values both recorded complementary tags");
        for (Mode mode : Mode.values()) {
            var dinner = new Request(2000, mode, DATE, "晚餐", Set.of(), Set.of(), Set.of());
            var ranked = recommender.recommend(menu, dinner, rules).plans();
            var featured = Recommender.shortlist(ranked, 12, mode);
            var full = Recommender.shortlist(ranked, ranked.size(), mode);
            check(full.size() == ranked.size() && full.containsAll(ranked), "all results can be reached by paging");
            for (int limit = 12; limit < ranked.size(); limit += 12)
                check(full.subList(0, limit).equals(Recommender.shortlist(ranked, limit, mode)), "paging has a stable prefix");
            check(featured.size() == 12 && featured.getFirst().equals(ranked.getFirst())
                && featured.stream().map(Plan::key).distinct().count() == 12, "featured plans preserve the winner and are unique");
            if (mode == Mode.ECONOMY) {
                check(featured.stream().map(Plan::price).toList().equals(
                        ranked.stream().limit(12).map(Plan::price).toList()),
                    "economy never promotes a more expensive staple over a cheaper plan");
            } else {
                var scores = featured.stream().map(plan -> recommender.score(plan, mode)).toList();
                check(scores.equals(scores.stream().sorted(java.util.Comparator.reverseOrder()).toList()),
                    "main-staple variety cannot promote a lower recommendation score");
                var firstThree = featured.subList(0, 3).stream().map(plan -> plan.items().getFirst()).toList();
                check(firstThree.stream().anyMatch(item -> item.remainingIngredients().contains("大米"))
                    && firstThree.stream().anyMatch(item -> item.remainingIngredients().contains("面条"))
                    && firstThree.stream().anyMatch(item -> item.item().name().equals("馒头")),
                    "rice, noodles and buns all appear near the top for the sample dinner");
            }
            check(featured.stream().allMatch(plan -> recommender.validate(plan, dinner, rules).isEmpty()),
                "featured plans keep all constraints");
        }
        var noodles = request(1500, Mode.EVERYDAY, "牛肉面", "香菜", 1);
        var onlyNoodles = Recommender.shortlist(recommender.recommend(menu, noodles, rules).plans(), 12, noodles.mode());
        check(onlyNoodles.size() == 1 && recommender.validate(onlyNoodles.getFirst(), noodles, rules).isEmpty()
            && onlyNoodles.getFirst().items().getFirst().omitted().contains("香菜"),
            "variety does not add a different staple when the user asks for a specific dish");
        var drawRequest = new Request(1500, Mode.ECONOMY, DATE, "晚餐", Set.of(), Set.of(), Set.of());
        var drawPool = recommender.recommend(menu, drawRequest, rules).plans();
        var draw = Recommender.sampleDraws(drawPool, 12, new Random(9));
        var top = Recommender.shortlist(drawPool, 12, drawRequest.mode());
        check(draw.size() == 12 && draw.stream().map(Plan::key).distinct().count() == 12 &&
                draw.stream().anyMatch(plan -> !top.contains(plan)), "draws sample beyond the shortlist without repetition");
        check(draw.stream().allMatch(plan -> recommender.validate(plan, drawRequest, rules).isEmpty()),
            "every draw respects the same constraints");
        check(Recommender.sampleDraws(onlyNoodles, 12, new Random(9)).equals(onlyNoodles),
            "one eligible plan is returned once");
        var riceBowl = item("rice-bowl", "土豆盖饭", Kind.COMPLETE, 800, "A", "窗口甲", "");
        var noodleBowl = item("noodle-bowl", "番茄鸡蛋面", Kind.COMPLETE, 800, "A", "窗口甲", "");
        var mostlyBuns = new ArrayList<Plan>();
        for (int i = 0; i < 20; i++) {
            var bunMeal = item("bun-" + i, i + "号包子", Kind.COMPLETE, 800, "A", "窗口甲", "");
            mostlyBuns.add(plan(bunMeal));
        }
        mostlyBuns.add(plan(riceBowl));
        mostlyBuns.add(plan(noodleBowl));
        var variedDraw = Recommender.sampleDraws(mostlyBuns, 3, new Random(9));
        check(variedDraw.containsAll(List.of(plan(riceBowl), plan(noodleBowl))),
            "a draw cycles between rice, noodles and buns even when buns dominate the candidate pool");
        MenuItem samePriceRice = item("rice-tie", Kind.STAPLE, bun.price(), bun.canteen(), bun.window(), "");
        MenuItem samePriceSide = item("side-tie", Kind.DISH, side.price(), bun.canteen(), bun.window(), "");
        MenuItem otherSide = item("different-side", Kind.DISH, side.price(), bun.canteen(), bun.window(), "");
        MenuItem extraTrip = item("extra-trip", Kind.DISH, side.price(), bun.canteen(), "另一窗口", "");
        var firstRice = plan(samePriceRice, samePriceSide);
        var secondRice = plan(samePriceRice, otherSide);
        var equalPriceBun = plan(bun, otherSide);
        var moreWindows = plan(bun, extraTrip);
        var equalPrice = Recommender.shortlist(List.of(firstRice, secondRice, moreWindows), 2, Mode.ECONOMY);
        check(equalPrice.equals(List.of(firstRice, secondRice)), "economy keeps the fewer-window plans first when prices tie");
        check(Recommender.shortlist(List.of(firstRice, secondRice, equalPriceBun), 2, Mode.ECONOMY)
            .equals(List.of(firstRice, equalPriceBun)), "economy can vary staples at equal price and pickup effort");
        MenuItem alternateRice = item("rice-alternate", Kind.STAPLE, samePriceRice.price(), bun.canteen(), bun.window(), "");
        var repeatedMain = plan(alternateRice, samePriceSide);
        var sameTier = List.of(firstRice, repeatedMain, secondRice);
        for (Mode mode : Mode.values()) {
            check(Recommender.shortlist(sameTier, 2, mode).equals(List.of(firstRice, secondRice)),
                "vary the main dishes before repeating the same dish with another rice in one tier");
            check(Recommender.shortlist(sameTier, 3, mode).equals(List.of(firstRice, secondRice, repeatedMain)),
                "retain a similar meal when there are too few different dishes");
        }
        Plan weaker = plan(bun, menu.get(13));
        var fitness = request(1400, Mode.FITNESS, "", "", 0);
        var higher = List.of(plan(rice, side), plan(rice, menu.get(5)));
        check(Recommender.shortlist(List.of(higher.get(0), higher.get(1), weaker), 2, Mode.FITNESS).equals(higher)
            && recommender.summary(weaker, fitness).contains("含油炸菜"),
            "a deep-fried alternative cannot outrank better fitness meals to vary the staple");
    }

    private static void verifyFreshDishesAndLightRanking(Recommender recommender, Rules rules) {
        var staple = item("bun", "花卷", Kind.STAPLE, 100, "A", "早餐窗口", "");
        var egg = item("egg", "圆白菜鸡蛋", Kind.DISH, 100, "A", "早餐窗口", "蔬菜");
        var another = item("tomato", "番茄", Kind.DISH, 300, "A", "早餐窗口", "蔬菜");
        var plain = item("tofu", "小碗豆腐脑", Kind.DISH, 100, "A", "早餐窗口", "");
        var first = plan(staple, egg);
        var repeatedWithExtra = plan(staple, egg, plain);
        var different = plan(staple, another);
        check(Recommender.shortlist(List.of(first, repeatedWithExtra, different), 3, Mode.LIGHT)
            .equals(List.of(first, different, repeatedWithExtra)), "adding a small side does not make the same main dish varied");
        var secondStaple = item("porridge", "小米粥", Kind.STAPLE, 200, "A", "早餐窗口", "");
        var thirdStaple = item("corn", "玉米", Kind.STAPLE, 250, "A", "早餐窗口", "");
        var second = plan(secondStaple, egg);
        var third = plan(thirdStaple, egg);
        var otherMeal = plan(staple, plain);
        check(Recommender.shortlist(List.of(first, second, third, otherMeal), 3, Mode.EVERYDAY)
            .equals(List.of(first, second, otherMeal)), "a close-scoring alternative replaces the third repeat of a dish");
        check(Recommender.shortlist(List.of(first, second, third, otherMeal), 3, Mode.LIGHT)
            .equals(List.of(first, second, third)), "a clearly worse option does not replace a repeat");

        var chiliRice = item("chili-rice", "辣白菜炒饭", Kind.COMPLETE, 800, "A", "窗口甲", "蔬菜");
        var mildRice = item("mild-rice", "青菜盖饭", Kind.COMPLETE, 900, "A", "窗口甲", "蔬菜");
        var light = request(1000, Mode.LIGHT, "", "", 0);
        var ranked = recommender.recommend(List.of(chiliRice, mildRice), light, rules);
        check(ranked.plans().getFirst().items().getFirst().item().equals(mildRice)
            && recommender.summary(plan(chiliRice), light).contains("辣味线索"),
            "light mode ranks milder candidates first and explains known spicy clues");
        check(recommender.score(plan(chiliRice), Mode.EVERYDAY) == recommender.score(plan(mildRice), Mode.EVERYDAY),
            "the light preference does not affect the everyday score");
    }

    private static void verifyPersonalMenu(Recommender recommender, Rules rules) {
        var rice = item("riceA", "米饭", Kind.STAPLE, 150, "A", "主食", "");
        var side = item("sideA", "番茄炒蛋", Kind.DISH, 550, "A", "炒菜", "蔬菜");
        var riceMeal = item("comboA", "口水鸡饭套餐", Kind.COMPLETE, 1200, "A", "饭", "");
        var other = item("comboB", "盖饭", Kind.COMPLETE, 700, "B", "饭", "");
        var noodle = item("noodleA", "小面清汤(小份)", Kind.COMPLETE, 600, "A", "面", "");
        var menu = List.of(rice, side, riceMeal, other, noodle);
        var r = request(1200, Mode.EVERYDAY, "", "", 0);
        var scoped = recommender.personalMenu(menu, r, "A", "RICE");
        var plans = recommender.recommend(scoped, r, rules).plans();
        check(plans.size() == 2 && plans.contains(plan(rice, side)) && plans.contains(plan(riceMeal)),
            "canteen and staple scope keeps both rice and sides, excludes another canteen");
        var noodles = recommender.personalMenu(menu, r, "", "NOODLES");
        check(recommender.recommend(noodles, r, rules).plans().equals(List.of(plan(noodle))), "noodle-only selection");
        check(recommender.personalMenu(menu, r, "missing", "").isEmpty(), "unknown canteen never widens the query");
    }

    private static Plan fitnessMeal(String name, String ingredient, int price) {
        return plan(new MenuItem("meal-" + price, name, Kind.COMPLETE, price, Set.of(ingredient), Map.of(), Set.of(), false,
            Set.of("蛋白来源"), DATE.toString(), Set.of("午餐"), "A", "一楼", "一窗", true, "", "测试", false, ""));
    }

    private static void verifyProteinRotation(Recommender recommender) {
        Plan egg = fitnessMeal("鸡蛋面", "鸡蛋", 800), moreEgg = fitnessMeal("滑蛋面", "滑蛋", 900);
        Plan chicken = fitnessMeal("鸡块面", "鸡块", 1000), beef = fitnessMeal("牛肉面", "牛肉", 1200);
        var pool = List.of(egg, moreEgg, chicken, beef);
        check(Recommender.shortlist(pool, 4, Mode.FITNESS).equals(List.of(egg, chicken, beef, moreEgg)),
            "two egg recipes yield to distinct sources and remain available");
        check(Recommender.shortlist(pool, 2, Mode.ECONOMY).equals(List.of(egg, moreEgg)), "economy keeps cheaper eggs");
        var thirdEgg = fitnessMeal("炒蛋面", "鸡蛋", 950);
        check(Recommender.shortlist(List.of(egg, moreEgg, thirdEgg, chicken), 3, Mode.EVERYDAY)
            .equals(List.of(egg, moreEgg, chicken)), "everyday changes the third similar topping while preserving the winner");
        check(recommender.summary(chicken, request(1200, Mode.FITNESS, "", "", 0)).contains("蛋白来源：鸡块"),
            "protein evidence uses the actual ingredient");
        check(recommender.reasons(chicken, request(1200, Mode.FITNESS, "", "", 0)).stream()
            .anyMatch(note -> note.contains("偏好得分 5") && note.contains("蛋白来源 +5")), "display the actual score terms");
        var addOn = new MenuItem("addon", "清汤面", Kind.COMPLETE, 850, Set.of("面条"), Map.of("鸡蛋", 150), Set.of(), false,
            Set.of("蛋白来源"), DATE.toString(), Set.of("午餐"), "A", "一楼", "一窗", true, "", "测试", false, "");
        var noEgg = new Plan(List.of(new Selection(addOn, Set.of("鸡蛋"))));
        check(recommender.score(noEgg, Mode.FITNESS) == 0 && noEgg.price() == 700
            && !recommender.summary(noEgg, request(1200, Mode.FITNESS, "", "", 0)).contains("蛋白来源"),
            "removing the only known protein removes its bonus and evidence");
    }

    private static void verifyMenuAliases(Recommender recommender, Rules rules) {
        var localName = item("tomato-a", "西红柿鸡蛋面", Kind.COMPLETE, 800, "A", "窗口甲", "蔬菜");
        var standardName = item("tomato-b", "番茄鸡蛋面", Kind.COMPLETE, 900, "A", "窗口乙", "蔬菜");
        var vegetable = item("greens", "青菜汤面", Kind.COMPLETE, 1000, "A", "窗口甲", "蔬菜");
        var menu = List.of(localName, standardName, vegetable);
        var wanted = request(1200, Mode.EVERYDAY, "番茄鸡蛋面", "", 0);
        check(recommender.recommend(menu, wanted, rules).plans().equals(List.of(plan(localName), plan(standardName))),
            "a multi-character dish query finds the two names and their original prices");
        var avoided = request(1200, Mode.EVERYDAY, "", "番茄鸡蛋面", 0);
        check(recommender.recommend(menu, avoided, rules).plans().equals(List.of(plan(vegetable))),
            "an exact excluded dish also excludes its other spelling");
        var ordinary = request(1200, Mode.EVERYDAY, "", "", 0);
        var ranked = recommender.recommend(menu, ordinary, rules).plans();
        check(Recommender.shortlist(ranked, 2, Mode.EVERYDAY).equals(List.of(plan(localName), plan(vegetable))),
            "the shortlist treats equivalent dish names as one idea before filling from other windows");
        check(matches("肉沫酸豆角粉", "肉末酸豆角粉") && matches("马铃薯炒鸡片", "土豆炒鸡片"),
            "aliases also work inside longer food names");
    }

    private static MenuItem item(String id, Kind kind, int cents, String canteen, String window, String labels) {
        return item(id, id, kind, cents, canteen, window, labels);
    }

    private static MenuItem item(String id, String name, Kind kind, int cents, String canteen, String window, String labels) {
        return new MenuItem(id, name, kind, cents, Set.of(kind == Kind.STAPLE ? "大米" : "白菜"), Map.of(), Set.of(), false,
            terms(labels), DATE.toString(), Set.of("午餐"), canteen, "一楼", window, true, "", "虚拟验证资料", false, "");
    }

    private static Request request(int cents, Mode mode, String wanted, String avoided, int windows) {
        return new Request(cents, mode, DATE, "午餐", terms(wanted), terms(avoided), Set.of(), windows);
    }

    private static Plan plan(MenuItem... items) {
        return new Plan(java.util.Arrays.stream(items).map(item -> new Selection(item, Set.of())).toList());
    }

    private static void check(boolean ok, String description) {
        if (!ok) throw new AssertionError(description);
    }
}

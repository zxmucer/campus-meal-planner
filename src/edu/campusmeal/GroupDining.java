package edu.campusmeal;

import java.time.LocalDate;
import java.util.*;
import java.util.stream.IntStream;
import static edu.campusmeal.Domain.*;

final class GroupDining {
    record Member(String name, Request request) {}
    record Choice(String name, Plan plan, int rank) {}
    record Meeting(String canteen, List<Choice> choices) {
        int worstRank() { return choices.stream().mapToInt(Choice::rank).max().orElseThrow(); }
        int rankSum() { return choices.stream().mapToInt(Choice::rank).sum(); }
        int total() { return choices.stream().mapToInt(choice -> choice.plan().price()).sum(); }
    }
    record Availability(String name, List<String> canteens) {}
    record Assistance(List<String> canteens, Recommender.Adjustment adjustment) {}
    record Result(List<Meeting> meetings, List<Availability> availability) {}

    static Assistance assist(List<MenuItem> menu, List<Availability> availability, Member member, Rules rules) {
        List<String> mine = availability.stream().filter(entry -> entry.name().equals(member.name()))
            .findFirst().orElseThrow().canteens();
        var others = availability.stream().filter(entry -> !entry.name().equals(member.name())).toList();
        Set<String> shared = new HashSet<>(others.getFirst().canteens());
        for (Availability entry : others) shared.retainAll(entry.canteens());
        return new Assistance(mine, shared.isEmpty() ? null :
            new Recommender().singleAdjustment(menu, member.request(), rules, shared));
    }

    static List<MenuItem> demoMenu() {
        return List.of(
            example("G01", "菇菇鸡肉饭", 800, "鸡肉|大米|香菇", "蛋白来源|蒸煮", "示例一食堂", "家常饭窗口"),
            example("G02", "番茄鸡蛋面", 900, "鸡蛋|番茄|小麦", "蛋白来源|蔬菜|蒸煮", "示例一食堂", "面食窗口"),
            example("G03", "蔬菜豆腐盖饭", 900, "豆腐|大米|白菜", "蛋白来源|蔬菜", "示例二食堂", "家常饭窗口"),
            example("G04", "蒸鸡肉西兰花饭", 1300, "鸡肉|西兰花|大米", "蛋白来源|蔬菜|蒸煮", "示例二食堂", "蒸菜窗口"));
    }

    private static MenuItem example(String id, String name, int price, String ingredients, String tags, String canteen, String window) {
        return new MenuItem(id, name, Kind.COMPLETE, price, terms(ingredients), Map.of(), Set.of(), false, terms(tags),
            "*", Set.of("午餐", "晚餐"), canteen, "一楼", window, true, "", "约饭演示数据", true, "仅用于演示");
    }

    static Result recommend(List<MenuItem> menu, List<Member> members, LocalDate date, String meal, Rules rules) {
        Recommender engine = new Recommender();
        if (members.isEmpty()) return new Result(List.of(), List.of());
        Map<Request,Map<String,Recommender.CanteenChoice>> byPreferences = new HashMap<>();
        List<Map<String,Recommender.CanteenChoice>> byMember = new ArrayList<>(members.size());
        for (Member member : members) {
            Request preferences = member.request();
            Request request = new Request(preferences.budget(), preferences.mode(), date, meal,
                preferences.wanted(), preferences.avoided(), preferences.allergies(), preferences.maxWindows());
            byMember.add(byPreferences.computeIfAbsent(request, matched -> engine.bestByCanteen(menu, matched, rules)));
        }
        Set<String> canteens = new TreeSet<>(byMember.getFirst().keySet());
        byPreferences.values().forEach(choices -> canteens.retainAll(choices.keySet()));
        List<Meeting> meetings = canteens.stream()
            .map(canteen -> new Meeting(canteen, IntStream.range(0, members.size()).mapToObj(index -> {
                var choice = byMember.get(index).get(canteen);
                return new Choice(members.get(index).name(), choice.plan(), choice.rank());
            }).toList()))
            .sorted(Comparator.comparingInt(Meeting::worstRank).thenComparingInt(Meeting::rankSum)
                .thenComparingInt(Meeting::total).thenComparing(Meeting::canteen)).toList();
        List<Availability> availability = new ArrayList<>();
        for (int i = 0; i < members.size(); i++)
            availability.add(new Availability(members.get(i).name(), byMember.get(i).keySet().stream().sorted().toList()));
        return new Result(meetings, List.copyOf(availability));
    }
}

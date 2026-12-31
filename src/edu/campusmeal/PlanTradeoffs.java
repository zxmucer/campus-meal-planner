package edu.campusmeal;

import java.util.*;
import static edu.campusmeal.Domain.*;

/** Compares already eligible meals by increasing price and pickup count and decreasing preference score. */
final class PlanTradeoffs {
    record Metrics(int price, int windows, int score) {}
    record Option(Plan plan, Metrics metrics, int equivalentCount) {}
    record Scenario(int candidates, List<Option> options) {
        Optional<Option> bestScoreAtLowestPrice() {
            return options.stream().min(Comparator.comparingInt((Option option) -> option.metrics().score()).reversed()
                .thenComparingInt(option -> option.metrics().price()).thenComparingInt(option -> option.metrics().windows()));
        }
    }

    private PlanTradeoffs() {}

    static Scenario limitWindows(List<Plan> eligible, Mode preference, Recommender recommender, int limit) {
        List<Plan> candidates = limit == 0 ? eligible : eligible.stream().filter(plan -> plan.windowCount() <= limit).toList();
        return new Scenario(candidates.size(), frontier(candidates, preference, recommender));
    }

    static List<Option> frontier(List<Plan> eligible, Mode preference, Recommender recommender) {
        Map<Metrics,Option> grouped = new LinkedHashMap<>();
        for (Plan plan : eligible) {
            Metrics metrics = new Metrics(plan.price(), plan.windowCount(), recommender.score(plan, preference));
            grouped.compute(metrics, (key, previous) -> previous == null ? new Option(plan, metrics, 1) :
                new Option(previous.plan(), metrics, previous.equivalentCount() + 1));
        }
        Comparator<Metrics> order = Comparator.comparingInt(Metrics::price).thenComparingInt(Metrics::windows)
            .thenComparing(Comparator.comparingInt(Metrics::score).reversed());
        List<Metrics> sorted = grouped.keySet().stream().sorted(order).toList();
        int maxWindows = sorted.stream().mapToInt(Metrics::windows).max().orElse(0);
        int[] bestScoreAtWindowCount = new int[maxWindows + 1];
        Arrays.fill(bestScoreAtWindowCount, Integer.MIN_VALUE);
        List<Option> result = new ArrayList<>();
        for (Metrics current : sorted) {
            // Earlier rows cannot cost more. Equal metric triples have already been grouped.
            boolean dominated = false;
            for (int count = 0; count <= current.windows(); count++) {
                if (bestScoreAtWindowCount[count] >= current.score()) { dominated = true; break; }
            }
            if (!dominated) {
                result.add(grouped.get(current));
                bestScoreAtWindowCount[current.windows()] = current.score();
            }
        }
        return List.copyOf(result);
    }
}

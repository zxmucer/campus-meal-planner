package edu.campusmeal;

import java.time.LocalDate;
import java.util.Set;
import static edu.campusmeal.Domain.*;

/** 离线演示。所有金额在计算前转换成整数分。 */
public final class MealDemo {
    public static void main(String[] args) {
        int budget = cents(args.length > 0 ? args[0] : "12.00");
        Mode mode = args.length > 1 ? Mode.valueOf(args[1]) : Mode.FITNESS;
        var request = new Request(budget, mode, LocalDate.of(2026, 12, 16),
                "晚餐", Set.of(), Set.of(), Set.of());
        var result = new Recommender().recommend(DemoMenus.create(), request, Rules.defaults());
        System.out.printf("演示菜单 | %s | 预算 %s | %s%n", mode, money(budget), result.message());
        for (var plan : Recommender.shortlist(result.plans(), 6, mode)) {
            System.out.printf("%s  %s（%d 个窗口）%n", money(plan.price()), plan.label(), plan.windowCount());
        }
    }
}

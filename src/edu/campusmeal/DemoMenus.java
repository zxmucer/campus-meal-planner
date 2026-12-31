package edu.campusmeal;

import java.util.*;
import static edu.campusmeal.Domain.*;

/** 仅供演示的 24 条数据，均不是实地调查结果，不用于过敏适配判断。 */
public final class DemoMenus {
    private DemoMenus() {}
    public static List<MenuItem> create() {
        List<MenuItem> menu=new ArrayList<>();
        add(menu,"M01","米饭",Kind.STAPLE,"1.00","大米","","","", "主食窗口");
        add(menu,"M02","杂粮饭",Kind.STAPLE,"2.00","大米|小米|玉米","","","", "主食窗口");
        add(menu,"M03","馒头",Kind.STAPLE,"1.50","小麦粉|酵母","","小麦","蒸煮", "主食窗口");
        add(menu,"M04","青椒炒鸡蛋",Kind.DISH,"5.00","青椒|鸡蛋","","鸡蛋","蛋白来源|蔬菜", "家常菜窗口");
        add(menu,"M05","番茄炒鸡蛋",Kind.DISH,"5.00","番茄|鸡蛋","","鸡蛋","蛋白来源|蔬菜", "家常菜窗口");
        add(menu,"M06","香菇鸡肉",Kind.DISH,"7.00","鸡肉|香菇","","大豆","蛋白来源", "家常菜窗口");
        add(menu,"M07","清蒸鱼",Kind.DISH,"8.00","鱼|姜","葱花:0.00","鱼|大豆","蛋白来源|蒸煮", "蒸菜窗口");
        add(menu,"M08","芹菜牛肉",Kind.DISH,"8.00","芹菜|牛肉","","大豆","蛋白来源|蔬菜", "家常菜窗口");
        add(menu,"M09","家常豆腐",Kind.DISH,"5.00","豆腐|青椒","","大豆","蛋白来源|蔬菜", "家常菜窗口");
        add(menu,"M10","蒜蓉西兰花",Kind.DISH,"4.00","西兰花|蒜","","","蔬菜", "素菜窗口");
        add(menu,"M11","清炒白菜",Kind.DISH,"3.00","白菜|蒜","","","蔬菜", "素菜窗口");
        add(menu,"M12","醋溜土豆丝",Kind.DISH,"3.50","土豆|青椒","","","蔬菜", "素菜窗口");
        add(menu,"M13","清炒生菜",Kind.DISH,"3.50","生菜|蒜","","","蔬菜", "素菜窗口");
        add(menu,"M14","炸鸡块",Kind.DISH,"7.00","鸡肉|小麦粉","","小麦|鸡蛋","蛋白来源|油炸", "小吃窗口");
        add(menu,"M15","蒸南瓜",Kind.DISH,"3.00","南瓜","","","蔬菜|蒸煮", "蒸菜窗口");
        add(menu,"M16","木耳肉片",Kind.DISH,"6.50","木耳|猪肉|胡萝卜","","大豆","蛋白来源|蔬菜", "家常菜窗口");
        add(menu,"M17","鸡肉盖饭",Kind.COMPLETE,"12.00","大米|鸡肉|白菜","葱花:0.00","大豆","蛋白来源|蔬菜", "盖饭窗口");
        add(menu,"M18","番茄鸡蛋面",Kind.COMPLETE,"9.00","面条|番茄|鸡蛋","葱花:0.00|香菜:0.00","小麦|鸡蛋","蛋白来源|蔬菜|蒸煮", "面食窗口");
        add(menu,"M19","酸辣面",Kind.COMPLETE,"10.00","面条|醋|辣椒","葱花:0.00|香菜:0.00","小麦|大豆","蒸煮", "面食窗口");
        add(menu,"M20","牛肉面",Kind.COMPLETE,"15.00","面条|牛肉|青菜","葱花:0.00|香菜:0.00","小麦|大豆","蛋白来源|蔬菜|蒸煮", "面食窗口");
        add(menu,"M21","豆腐蔬菜盖饭",Kind.COMPLETE,"10.00","大米|豆腐|白菜|胡萝卜","","大豆","蛋白来源|蔬菜", "盖饭窗口");
        add(menu,"M22","鸡蛋炒饭",Kind.COMPLETE,"8.00","大米|鸡蛋|胡萝卜","葱花:0.00","鸡蛋|大豆","蛋白来源|蔬菜", "盖饭窗口");
        add(menu,"M23","蒸鸡肉套餐",Kind.COMPLETE,"14.00","大米|鸡肉|西兰花","葱花:0.00","大豆","蛋白来源|蔬菜|蒸煮", "蒸菜窗口");
        add(menu,"M24","炸鸡盖饭",Kind.COMPLETE,"13.00","大米|鸡肉|小麦粉|白菜","","小麦|鸡蛋","蛋白来源|蔬菜|油炸", "小吃窗口");
        return List.copyOf(menu);
    }
    private static void add(List<MenuItem> out,String id,String name,Kind kind,String price,String ingredients,
                            String optional,String allergens,String tags,String window) {
        out.add(new MenuItem(id,name,kind,cents(price),terms(ingredients),Storage.parseOptional(optional),
            terms(allergens),false,terms(tags),"*",terms("午餐|晚餐"),"示例食堂","一楼",window,true,"",
            "内置演示数据，尚未实地采集",true,"价格、食材、调料、做法、供应情况和窗口均须实地核实"));
    }
}

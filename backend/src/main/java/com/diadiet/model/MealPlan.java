package com.diadiet.model;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 一日三餐食谱。
 * <p>
 * 这个对象在生成后会被优化器反复改写（换食物、调份量），所以是可变类，
 * 而不是 record —— 每次尝试都要 clone 一份再评估，clone 的成本必须低。
 */
public class MealPlan {

    private final Map<String, Meal> meals = new LinkedHashMap<>();
    private List<String> generalAdvice = new ArrayList<>();
    private String disclaimer = "";

    public Map<String, Meal> getMeals() {
        return meals;
    }

    public List<String> getGeneralAdvice() {
        return generalAdvice;
    }

    public void setGeneralAdvice(List<String> generalAdvice) {
        this.generalAdvice = generalAdvice;
    }

    public String getDisclaimer() {
        return disclaimer;
    }

    public void setDisclaimer(String disclaimer) {
        this.disclaimer = disclaimer;
    }

    /** 深拷贝：优化器每个候选动作都基于当前最优解构造试验解，不能共享引用。 */
    public MealPlan copy() {
        MealPlan c = new MealPlan();
        for (Map.Entry<String, Meal> e : meals.entrySet()) {
            Meal src = e.getValue();
            Meal dst = new Meal();
            for (MealItem it : src.getItems()) {
                dst.getItems().add(it.copy());
            }
            dst.setNotes(src.getNotes());
            c.meals.put(e.getKey(), dst);
        }
        c.generalAdvice = new ArrayList<>(generalAdvice);
        c.disclaimer = disclaimer;
        return c;
    }

    /** 一餐。 */
    public static class Meal {
        private final List<MealItem> items = new ArrayList<>();
        private String notes = "";

        public List<MealItem> getItems() {
            return items;
        }

        public String getNotes() {
            return notes;
        }

        public void setNotes(String notes) {
            this.notes = notes;
        }
    }

    /** 一个食物条目（名称 + 份量 + 推荐理由）。 */
    public static class MealItem {
        private String name;
        private double portionG;
        private String reason;

        public MealItem() {
        }

        public MealItem(String name, double portionG, String reason) {
            this.name = name;
            this.portionG = portionG;
            this.reason = reason;
        }

        public MealItem copy() {
            return new MealItem(name, portionG, reason);
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public double getPortionG() {
            return portionG;
        }

        public void setPortionG(double portionG) {
            this.portionG = portionG;
        }

        public String getReason() {
            return reason;
        }

        public void setReason(String reason) {
            this.reason = reason;
        }
    }
}

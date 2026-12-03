package com.diadiet.model;

/**
 * 一种食物的营养成分（每 100 g 可食部）。
 * <p>
 * 用 record 是因为它在语义上是不可变的值对象：食物库里的一条数据不应该在运行期被改。
 * 配餐时改的是"份量"（{@link MealItem}），不是食物本身。
 *
 * @param id        内部编号
 * @param name      名称（配餐、核验都以名称对齐，故名称必须唯一）
 * @param category  staple / vegetable / fruit / protein / dairy / nut / oil / condiment
 * @param kcal      能量（kcal）
 * @param carbs     碳水化合物（g）
 * @param protein   蛋白质（g）
 * @param fat       脂肪（g）
 * @param fiber     膳食纤维（g）
 * @param gi        升糖指数（0 表示不含碳水，不参与加权）
 * @param gl        血糖负荷（每 100 g）
 * @param purineMg  嘌呤（mg）
 * @param sodium    钠（mg）
 * @param sfa       饱和脂肪（g）
 * @param chol      胆固醇（mg）
 * @param note      备注（会出现在用户的"为什么推荐这个"里）
 * @param maxG      单品单次份量上限（g），null 表示只受类别上限约束
 * @param avoid     加工/高油盐食品：不纳入自动配餐，但要出现在"为什么不能吃"里
 * @param seasoning 固定组成（烹调油、食盐）：按用量控制，不参与整项剔除
 */
public record Food(
        String id,
        String name,
        String category,
        double kcal,
        double carbs,
        double protein,
        double fat,
        double fiber,
        int gi,
        double gl,
        double purineMg,
        double sodium,
        double sfa,
        double chol,
        String note,
        Double maxG,
        boolean avoid,
        boolean seasoning
) {
}

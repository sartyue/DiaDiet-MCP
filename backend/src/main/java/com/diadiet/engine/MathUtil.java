package com.diadiet.engine;

/**
 * 数值工具的移植层。
 * <p>
 * 这里刻意复刻 Python / JavaScript 版的取整规则，而不是直接用 Java 的 Math.round：
 * 前后端必须对同一份食谱算出同一个数字，否则"网页显示达标、接口显示偏差"会被当成 bug。
 */
public final class MathUtil {

    private MathUtil() {
    }

    /**
     * 复刻 Python 的 round()：正好 .5 时向偶数取整（银行家舍入）。
     * <p>
     * 注意必须用精确比较判定平局。若用容差（如 1e-9）把 9.499999999999998 也当成平局，
     * 取整方向会与 Python 相反。0.5 在二进制中是精确值，所以这里的 {@code == 0.5} 是安全的。
     */
    public static int pyround(double x) {
        double floor = Math.floor(x);
        if (x - floor == 0.5) {
            return ((long) floor % 2 == 0) ? (int) floor : (int) floor + 1;
        }
        return (int) Math.round(x);
    }

    /** 保留 1 位小数，同样采用平局向偶数取整。 */
    public static double round1(double x) {
        double scaled = x * 10;
        double floor = Math.floor(scaled);
        double rounded = (scaled - floor == 0.5)
                ? (((long) floor % 2 == 0) ? floor : floor + 1)
                : Math.round(scaled);
        return rounded / 10.0;
    }

    /** 复刻 Python 的浮点显示：整数值显示为 "7.0" 而不是 "7"，保证提示文案逐字一致。 */
    public static String pynum(Double x) {
        if (x == null) {
            return "null";
        }
        if (!x.isInfinite() && !x.isNaN() && x == Math.rint(x)) {
            return String.format("%.1f", x);
        }
        return String.valueOf(x);
    }

    /**
     * JavaScript 的 {@code Number.prototype.toFixed(0)} 语义：四舍五入到整数后去掉小数。
     * Java 的 String.format("%.0f") 用的是 HALF_UP，对 .5 的处理与 JS 一致（都远离零），
     * 但负数方向不同；本项目所有用量都是非负数，所以直接用它。
     */
    public static String toFixed0(double x) {
        return String.format("%.0f", x);
    }
}

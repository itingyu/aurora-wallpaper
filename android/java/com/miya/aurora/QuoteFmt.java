package com.miya.aurora;

import java.util.Locale;

/** 自选列表用的数字格式化小工具。 */
final class QuoteFmt {
    private QuoteFmt() {
    }

    static String price(double price) {
        if (price <= 0) return "--";
        return String.format(Locale.US, "%.2f", price);
    }

    static String pct(double pct) {
        return String.format(Locale.US, "%+.2f%%", pct);
    }
}

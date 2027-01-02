package com.miya.aurora;

import android.graphics.Canvas;

/**
 * 主图四种形态（策略模式）：分时 / 五日 / 日K / 周K。
 * 每个常量自带「有没有数据可画」的判断和绘制入口；新增形态只要加一个常量，
 * 按钮文案、切换顺序、数据就绪判断、绘制全部跟着走，不用改 if/else 链。
 */
enum ChartKind {

    MINUTE(0, "分时", "分") {
        boolean ready(ChartPainter p) {
            return p.hasMinute();
        }

        void draw(ChartPainter p, Canvas canvas, Box box) {
            p.drawMinute(canvas, box);
        }
    },
    FIVE(3, "五日", "五") {
        boolean ready(ChartPainter p) {
            return p.hasFive();
        }

        void draw(ChartPainter p, Canvas canvas, Box box) {
            p.drawFive(canvas, box);
        }
    },
    DAY(1, "日K", "日") {
        boolean ready(ChartPainter p) {
            return p.hasCandles(false);
        }

        void draw(ChartPainter p, Canvas canvas, Box box) {
            p.drawCandles(canvas, box, false);
        }
    },
    WEEK(2, "周K", "周") {
        boolean ready(ChartPainter p) {
            return p.hasCandles(true);
        }

        void draw(ChartPainter p, Canvas canvas, Box box) {
            p.drawCandles(canvas, box, true);
        }
    };

    /** 与 StockApi 的 chart_mode 数值一致（0 分时 / 1 日K / 2 周K / 3 五日）。 */
    final int code;
    /** 完整文案（日志 / 提示用）。 */
    final String label;
    /** 圆按钮上一个字。 */
    final String btn;

    ChartKind(int code, String label, String btn) {
        this.code = code;
        this.label = label;
        this.btn = btn;
    }

    abstract boolean ready(ChartPainter p);

    abstract void draw(ChartPainter p, Canvas canvas, Box box);

    static ChartKind of(int code) {
        for (ChartKind k : values()) {
            if (k.code == code) return k;
        }
        return MINUTE;
    }
}

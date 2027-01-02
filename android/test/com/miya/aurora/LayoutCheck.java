package com.miya.aurora;

/**
 * 布局纯函数断言（桌面 JVM 直跑，不需要设备）：版心、七块权重、自选卡等高、隐藏面板、翻页条。
 * 对应 0.0.8 设计稿《设计-0.0.8-两页行情模式.md》。
 */
public final class LayoutCheck {

    private static int ok = 0;

    private static void yes(boolean c, String msg) {
        if (!c) throw new AssertionError("FAIL: " + msg);
        ok++;
    }

    private static boolean near(float a, float b) {
        return Math.abs(a - b) < 1e-4f * Math.max(1f, Math.abs(b));
    }

    public static void main(String[] args) {
        final float w = 1260f, h = 2800f;
        final Box area = Layouts.area(w, h);

        // 版心：上沿 0.260h，下沿 0.678h（= 0.0.7 简单模式两只自选的底边），左右边距 0.045w
        yes(near(area.top, h * 0.260f), "area top");
        yes(near(area.bottom, h * 0.678f), "area bottom");
        yes(near(area.left, w * Layouts.MARGIN), "area left");
        yes(near(area.right, w * (1f - Layouts.MARGIN)), "area right");

        // 七块权重和 = 1
        final float sum = Layouts.W_HEADLINE + Layouts.W_STATS + Layouts.W_CHART + Layouts.W_INDICES
                + Layouts.W_SECTOR + Layouts.W_CONCEPT + Layouts.W_BREADTH;
        yes(Math.abs(sum - 1f) < 1e-4f, "weights sum to 1");

        // 大盘区 + 间距 + 自选条刚好铺满版心（无重叠、无溢出）
        final Box mb = Layouts.marketBlock(w, h);
        final Box st = Layouts.watchStrip(w, h);
        yes(near(mb.top, area.top), "market block starts at area top");
        yes(near(st.bottom, area.bottom), "strip ends at area bottom");
        yes(near(st.top - mb.bottom, w * Layouts.STRIP_GAP_W), "gap between block and strip (tighter)");
        yes(near(st.height(), w * Layouts.STRIP_H), "strip height = 0.126w (two rows)");
        yes(near(Layouts.STRIP_ROW_H, 0.063f), "strip row = 0.063w");
        yes(Layouts.STRIP_ROWS == 2, "strip has two rows");
        yes(Layouts.STRIP_COLS == 2, "two columns per row");
        yes(Layouts.STRIP_ROWS * Layouts.STRIP_COLS == 4, "four stocks per page");
        yes(Layouts.STRIP_MINI_H == 0f, "no mini chart in the strip");
        // 无当天个股新闻时条高收成紧凑一行（去掉新闻带空白）
        yes(near(Layouts.STRIP_H_COMPACT, Layouts.STRIP_ROWS * Layouts.STRIP_ROW_H_COMPACT),
                "compact strip height = rows x compact row");
        yes(near(Layouts.STRIP_H_COMPACT, Layouts.STRIP_H), "strip always compact (no news band)");
        yes(Layouts.W_CHART < 0.38f, "chart weight trimmed to 0.370");

        // 七块按权重分完大盘区，首尾相接
        final Box[] home = Layouts.homeBlocks(w, h);
        yes(home.length == 7, "7 home blocks");
        float y = mb.top;
        final float[] wts = {Layouts.W_HEADLINE, Layouts.W_STATS, Layouts.W_CHART, Layouts.W_INDICES,
                Layouts.W_SECTOR, Layouts.W_CONCEPT, Layouts.W_BREADTH};
        for (int i = 0; i < 7; i++) {
            yes(near(home[i].top, y), "block " + i + " top contiguous");
            yes(near(home[i].height(), mb.height() * wts[i]), "block " + i + " height by weight");
            yes(home[i].left == area.left && home[i].right == area.right, "block " + i + " spans content width");
            y = home[i].bottom;
        }
        yes(near(y, mb.bottom), "blocks end at market block bottom");

        // 个股页：大盘条固定 0.066w，卡区等高（4 只时每张卡 ~0.20w，全部在版心内）
        final Box bar = Layouts.marketBar(w, h);
        yes(near(bar.top, area.top), "bar at area top");
        yes(near(bar.height(), w * Layouts.BAR_H), "bar height");
        final Box[] cards = Layouts.watchCards(w, h, 4);
        yes(cards.length == 4, "4 cards");
        for (int i = 0; i < 4; i++) {
            yes(near(cards[i].height(), cards[0].height()), "card " + i + " equal height");
            yes(cards[i].top >= bar.bottom, "card " + i + " below bar");
            yes(cards[i].bottom <= area.bottom + 0.01f, "card " + i + " inside area");
            if (i > 0) yes(cards[i].top > cards[i - 1].bottom, "card " + i + " below previous");
        }
        yes(cards[0].height() > w * 0.17f && cards[0].height() < w * 0.21f, "4-card height ~0.19-0.20w");
        // 卡区填满：4 只时最后一张贴到卡区底边，不留白
        final Box cardArea = Layouts.cardArea(w, h);
        yes(near(cards[3].bottom, cardArea.bottom), "4 cards fill card area bottom");
        // 只数少时按只数均分、同样填满
        final Box[] cards2 = Layouts.watchCards(w, h, 2);
        yes(near(cards2[1].bottom, cardArea.bottom), "2 cards fill card area bottom");
        yes(near(cards2[0].height(), cards2[1].height()), "2 cards equal height");
        yes(cards2[0].height() > cards[0].height(), "fewer cards -> taller cards");

        // 资讯模式：热搜面板取消，整块版心都是要闻
        final Box news = Layouts.hiddenNews(w, h);
        yes(near(news.top, area.top) && near(news.bottom, area.bottom), "news panel = full area (hot removed)");
        final float avail = news.height() - w * 0.0560f - w * 0.0340f - w * 0.004f;
        yes((int) (avail / (w * 0.0585f)) >= 12, "news panel fits >= 12 lines with taller header");

        // 0.0.8：资讯页拆重要区（上，score>=2，一页 2 条）+ 一般区（下，score<2）
        final Box impB = Layouts.hiddenImp(w, h);
        final Box nrmB = Layouts.hiddenNormal(w, h);
        yes(near(impB.top, area.top) && near(impB.height(), w * Layouts.HIDDEN_IMP_H), "imp panel top/height");
        yes(near(nrmB.top - impB.bottom, w * Layouts.HIDDEN_IMP_GAP), "imp/normal gap");
        yes(near(nrmB.bottom, area.bottom), "normal panel bottom = area bottom");
        yes(w * 0.056f + 4 * w * 0.0585f + w * 0.034f <= impB.height(), "imp panel fits 2 items x 2 lines");
        final float availN = nrmB.height() - w * 0.056f - w * 0.034f - w * 0.004f;
        yes((int) (availN / (w * 0.0585f)) >= 8, "normal panel fits >= 8 lines");

        // 翻页条在版心外（不占内部空间）
        final Box nav = Layouts.navRow(w, h);
        yes(nav.top > area.bottom, "nav row below panel");
        yes(nav.height() <= w * 0.03f, "nav row slim");
        yes(nav.top < h * 0.75f, "nav row still above desktop icons");

        System.out.println("LayoutCheck OK: " + ok + " assertions");
    }
}

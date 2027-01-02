package com.miya.aurora;

import java.util.ArrayList;
import java.util.List;

/**
 * 最近一次抓到的板块榜（新浪全量：行业 49 / 概念 172）。
 * 壁纸（{@link MarketSync}）抓完就放进来，弹框（{@link BoardRankActivity}）直接读同一份 ——
 * 弹框打开只读内存/缓存，不再发网络请求，也不再和壁纸上的 6 条对不上。
 */
final class BoardStore {

    private static volatile List<StockApi.Sector> sectors = new ArrayList<StockApi.Sector>();
    private static volatile List<StockApi.Sector> concepts = new ArrayList<StockApi.Sector>();
    private static volatile long sectorsAt = 0L;
    private static volatile long conceptsAt = 0L;

    private BoardStore() {
    }

    /** 抓完放进来（list 必须已按涨幅降序；空列表忽略，别把好数据盖没了）。 */
    static void put(boolean concept, List<StockApi.Sector> list) {
        if (list == null || list.isEmpty()) return;
        final List<StockApi.Sector> copy = new ArrayList<StockApi.Sector>(list);
        if (concept) {
            concepts = copy;
            conceptsAt = System.currentTimeMillis();
        } else {
            sectors = copy;
            sectorsAt = System.currentTimeMillis();
        }
    }

    static List<StockApi.Sector> get(boolean concept) {
        return concept ? concepts : sectors;
    }

    static long at(boolean concept) {
        return concept ? conceptsAt : sectorsAt;
    }

    /** 壁纸只画前 6 条（BlockBoards 两行三列：上 3 下 3）。 */
    static List<StockApi.Sector> top(List<StockApi.Sector> list, int n) {
        if (list == null || list.size() <= n) return list;
        return new ArrayList<StockApi.Sector>(list.subList(0, n));
    }
}

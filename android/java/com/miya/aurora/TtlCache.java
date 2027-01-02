package com.miya.aurora;

import java.util.HashMap;

/**
 * 一把锁的 TTL 缓存（值 + 写入时间）。
 * StockApi 里原来三处「HashMap + synchronized(map)」的手写锁都收拢到这里；
 * 过期语义仍由调用方判断（有的接口闭市期间过期也继续用旧值，不再发请求）。
 */
final class TtlCache<K, V> {

    static final class Entry<V> {
        final V value;
        final long at;

        Entry(V value, long at) {
            this.value = value;
            this.at = at;
        }
    }

    /**
     * 一份数据（更新时间 {@code at}）现在还算不算新鲜 —— 所有缓存都走这一个口径：
     * 内存里的 TtlCache、落盘的 <key>_at（StockApi.cacheAt）、快照里带的时间戳。
     * - 交易时段：at + TTL 还没到（at + ttl > now）→ 用；过了就重抓。
     * - 闭市：at 必须是最近一次收盘（15:00）之后写的 → 用；收盘前抓的是盘中数据，得重抓一次收盘后的。
     */
    static boolean freshAt(long at, long ttlMs) {
        if (at <= 0L) return false;
        final long now = System.currentTimeMillis();
        if (StockCalendar.isTradingSession()) return now - at < ttlMs;
        return at >= StockCalendar.lastCloseMs();
    }

    /** 同 freshAt，直接吃一条 Entry。 */
    static boolean fresh(Entry<?> e, long ttlMs) {
        return e != null && freshAt(e.at, ttlMs);
    }

    private final HashMap<K, Entry<V>> map = new HashMap<K, Entry<V>>();

    synchronized Entry<V> get(K key) {
        return map.get(key);
    }

    synchronized void put(K key, V value, long at) {
        map.put(key, new Entry<V>(value, at));
    }

    synchronized void clear() {
        map.clear();
    }

    /** 清掉写入时间早于 cutoffAt 的条目（定时清缓存用），返回清掉的条数。 */
    synchronized int pruneOlderThan(long cutoffAt) {
        int n = 0;
        final java.util.Iterator<java.util.Map.Entry<K, Entry<V>>> it = map.entrySet().iterator();
        while (it.hasNext()) {
            if (it.next().getValue().at < cutoffAt) {
                it.remove();
                n++;
            }
        }
        return n;
    }
}

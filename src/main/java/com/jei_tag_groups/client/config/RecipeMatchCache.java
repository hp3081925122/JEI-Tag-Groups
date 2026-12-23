package com.jei_tag_groups.client.config;

import java.lang.ref.WeakReference;

// 只在配方管理器的同步方法内使用。每个槽位只保存弱引用、分类标识和匹配位图。
final class RecipeMatchCache {
    static final long MISS = -1L;
    static final int MAX_RULES = Long.SIZE - 1;
    private static final int CAPACITY = 16_384;
    private static final int WAYS = 4;
    private Entry[] entries;
    private int nextVictim;

    long get(Object categoryId, Object recipe) {
        if (entries == null) {
            return MISS;
        }
        int start = bucket(recipe);
        for (int i = start; i < start + WAYS; i++) {
            Entry entry = entries[i];
            if (entry != null && entry.refersTo(recipe) && entry.categoryId.equals(categoryId)) {
                return entry.matches;
            }
        }
        return MISS;
    }

    void put(Object categoryId, Object recipe, long matches) {
        if (entries == null) {
            entries = new Entry[CAPACITY];
        }
        int start = bucket(recipe);
        int slot = -1;
        for (int i = start; i < start + WAYS; i++) {
            Entry entry = entries[i];
            if (entry == null || entry.refersTo(null)) {
                slot = i;
                break;
            }
        }
        // 同一桶内发生冲突时轮换淘汰，不会把哈希相同的两个配方当成同一条。
        if (slot < 0) {
            slot = start + (nextVictim++ & (WAYS - 1));
        }
        entries[slot] = new Entry(categoryId, recipe, matches);
    }

    void clear() {
        entries = null;
        nextVictim = 0;
    }

    private static int bucket(Object recipe) {
        return (System.identityHashCode(recipe) & (CAPACITY / WAYS - 1)) * WAYS;
    }

    private static final class Entry extends WeakReference<Object> {
        private final Object categoryId;
        private final long matches;

        private Entry(Object categoryId, Object recipe, long matches) {
            super(recipe);
            this.categoryId = categoryId;
            this.matches = matches;
        }
    }
}

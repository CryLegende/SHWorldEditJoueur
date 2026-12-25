package org.Cry_Legende.sHWorldEditJoueur.utils;

import java.util.Arrays;

/** Des positions, sans un objet par position : ce qui est demandé pour chaque bloc d'une zone ne coûte que quelques nanosecondes. */
public final class LongSet {

    /** Une position de l'autre bout du monde, qu'aucune île n'a. */
    private static final long EMPTY = Long.MIN_VALUE;

    private final long[] table;
    private final int mask;

    /** @param most positions qu'il recevra au plus */
    public LongSet(int most) {
        int size = Integer.highestOneBit(Math.max(8, most) * 2 - 1) * 2;
        table = new long[size];
        mask = size - 1;
        Arrays.fill(table, EMPTY);
    }

    /** Rend faux si elle y était déjà. */
    public boolean add(long position) {
        int i = slot(position);
        if (table[i] == position) return false;
        table[i] = position;
        return true;
    }

    public boolean contains(long position) {
        return table[slot(position)] == position;
    }

    private int slot(long position) {
        long h = position * 0x9E3779B97F4A7C15L;
        int i = (int) (h ^ h >>> 32) & mask;
        while (table[i] != EMPTY && table[i] != position) i = i + 1 & mask;
        return i;
    }
}

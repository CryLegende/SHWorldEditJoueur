package org.Cry_Legende.sHWorldEditJoueur.managers;

import org.Cry_Legende.sHWorldEditJoueur.api.PlayerPlaceBlocksEvent.PlacedBlock;
import org.Cry_Legende.sHWorldEditJoueur.api.ZoneEditor;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntFunction;
import java.util.function.UnaryOperator;

/** Positions retenues par un parcours et l'état lu à chacune. */
final class Positions {

    int[] x;
    int[] y;
    int[] z;
    char[] state;
    int size;

    Positions(int capacity) {
        int c = Math.max(16, capacity);
        x = new int[c];
        y = new int[c];
        z = new int[c];
        state = new char[c];
    }

    void add(int px, int py, int pz, char s) {
        if (size == x.length) {
            int c = size * 2;
            x = Arrays.copyOf(x, c);
            y = Arrays.copyOf(y, c);
            z = Arrays.copyOf(z, c);
            state = Arrays.copyOf(state, c);
        }
        x[size] = px;
        y[size] = py;
        z[size] = pz;
        state[size] = s;
        size++;
    }

    /** Position n° {@code i} en un seul nombre (voir {@link #pack}). */
    long key(int i) {
        return pack(x[i], y[i], z[i]);
    }

    /** Chaque position en un seul nombre, dans l'ordre. */
    long[] keys() {
        long[] keys = new long[size];
        for (int i = 0; i < size; i++) {
            keys[i] = key(i);
        }
        return keys;
    }

    /** Ces positions, où le même bloc vient d'être posé. */
    List<PlacedBlock> placed(Material type) {
        return placed(i -> type);
    }

    /** Ces positions, où un bloc vient d'être posé. {@code type} donne celui de chaque numéro. */
    List<PlacedBlock> placed(IntFunction<Material> type) {
        List<PlacedBlock> blocks = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            blocks.add(new PlacedBlock(x[i], y[i], z[i], type.apply(i)));
        }
        return blocks;
    }

    /** Seulement ces numéros, avec leur état. */
    Positions only(int[] indexes) {
        Positions kept = new Positions(indexes.length);
        for (int i : indexes) {
            kept.add(x[i], y[i], z[i], state[i]);
        }
        return kept;
    }

    /** Les mêmes positions, chacune avec l'état que {@code other} donne pour le sien. */
    Positions withStates(UnaryOperator<Character> other) {
        Positions same = new Positions(size);
        for (int i = 0; i < size; i++) {
            same.add(x[i], y[i], z[i], other.apply(state[i]));
        }
        return same;
    }

    /** Une position d'un monde en un seul nombre : différent pour deux blocs différents du monde. */
    static long pack(int x, int y, int z) {
        return ZoneEditor.pack(x, y, z);
    }
}

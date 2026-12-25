package org.Cry_Legende.sHWorldEditJoueur.managers;

import org.Cry_Legende.sHWorldEditJoueur.api.PlayerPlaceBlocksEvent.PlacedBlock;
import org.Cry_Legende.sHWorldEditJoueur.utils.Kind;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntFunction;
import java.util.function.UnaryOperator;

/** Des positions, et un bloc à chacune. */
final class Positions {

    int[] x;
    int[] y;
    int[] z;
    Kind[] kind;
    int size;

    Positions(int capacity) {
        int c = Math.max(16, capacity);
        x = new int[c];
        y = new int[c];
        z = new int[c];
        kind = new Kind[c];
    }

    void add(int px, int py, int pz, Kind k) {
        if (size == x.length) {
            grow(size * 2);
        }
        x[size] = px;
        y[size] = py;
        z[size] = pz;
        kind[size] = k;
        size++;
    }

    void addAll(Positions more) {
        if (size + more.size > x.length) {
            grow(Math.max(size * 2, size + more.size));
        }
        System.arraycopy(more.x, 0, x, size, more.size);
        System.arraycopy(more.y, 0, y, size, more.size);
        System.arraycopy(more.z, 0, z, size, more.size);
        System.arraycopy(more.kind, 0, kind, size, more.size);
        size += more.size;
    }

    private void grow(int c) {
        x = Arrays.copyOf(x, c);
        y = Arrays.copyOf(y, c);
        z = Arrays.copyOf(z, c);
        kind = Arrays.copyOf(kind, c);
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

    /** Ces positions, où un bloc vient d'être posé. {@code type} donne celui de chaque numéro. */
    List<PlacedBlock> placed(IntFunction<Material> type) {
        List<PlacedBlock> blocks = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            blocks.add(new PlacedBlock(x[i], y[i], z[i], type.apply(i)));
        }
        return blocks;
    }

    /** Seulement ces numéros, avec leur bloc. */
    Positions only(int[] indexes) {
        Positions kept = new Positions(indexes.length);
        for (int i : indexes) {
            kept.add(x[i], y[i], z[i], kind[i]);
        }
        return kept;
    }

    /** Les mêmes positions, chacune avec le bloc que {@code other} donne pour le sien. */
    Positions with(UnaryOperator<Kind> other) {
        Positions same = new Positions(size);
        for (int i = 0; i < size; i++) {
            same.add(x[i], y[i], z[i], other.apply(kind[i]));
        }
        return same;
    }

    /** Une position d'un monde en un seul nombre : différent pour deux blocs différents du monde. */
    static long pack(int x, int y, int z) {
        return ZoneEditor.pack(x, y, z);
    }
}

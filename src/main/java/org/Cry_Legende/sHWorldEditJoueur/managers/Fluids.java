package org.Cry_Legende.sHWorldEditJoueur.managers;

import org.Cry_Legende.sHWorldEditJoueur.utils.Kind;
import org.bukkit.World;

import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.Queue;
import java.util.Set;

/**
 * L'eau et la lave autour de ce que l'outil change. Le jeu ne le leur dit pas, tous les blocs changent d'un coup : elles resteraient en l'air derrière un bord
 * enlevé, ou couleraient encore sans leur source. On les réveille, et le jeu fait la suite, comme après un coup de pioche.
 *
 * <p>Ce qui retenait l'eau est parti : elle coule. Elle a perdu ce qui la nourrissait : elle se retire. Mais celle qu'il a enlevée exprès ne revient pas des sources
 * d'à côté, et un tapis ou une torche qu'il pose au bord ne sont pas emportés.
 *
 * <p>Un bord ou un canal coule tout de suite. Le fond d'un grand bassin, enlevé d'un clic, se vide peu à peu : mille colonnes d'eau qui tombent ensemble coûtent deux
 * millisecondes par tick.
 */
final class Fluids {

    /** Cases réveillées par tick, tous joueurs compris. */
    private static final int EACH = 8;
    /** Celles d'une action qui partent à cette allure ; ensuite, une seule tous les {@link #DRIP} ticks, et jamais plus de {@link #MOST} en tout. */
    private static final int FIRST = 64, DRIP = 4, MOST = 2048;

    /** Les cases à réveiller après une action, et où l'on en est. */
    private static final class Wave {
        final World world;
        final long[] cells;
        int next;

        Wave(World world, long[] cells) {
            this.world = world;
            this.cells = cells;
        }
    }

    private final Queue<Wave> waves = new ArrayDeque<>(), drips = new ArrayDeque<>();
    private int tick;

    /** Ces cases-là, dès le prochain {@link #flow}. Fil principal. */
    void wake(World world, long[] cells) {
        if (cells.length > 0) {
            waves.add(new Wave(world, cells));
        }
    }

    /** À chaque tick, sur le fil principal. */
    void flow() {
        for (int i = 0; i < EACH && !waves.isEmpty(); i++) {
            Wave w = waves.poll();
            if (pour(w)) {
                (w.next < FIRST ? waves : drips).add(w);
            }
        }
        if (++tick % DRIP == 0 && !drips.isEmpty()) {
            Wave w = drips.poll();
            if (pour(w)) {
                drips.add(w);
            }
        }
    }

    /** Réveille la case suivante de celle-ci. Vrai s'il en reste. */
    private static boolean pour(Wave w) {
        long cell = w.cells[w.next++];
        int x = ZoneEditor.x(cell), z = ZoneEditor.z(cell);
        if (w.world.isChunkLoaded(x >> 4, z >> 4)) {
            w.world.getBlockAt(x, ZoneEditor.y(cell), z).fluidTick();
        }
        return w.next < w.cells.length;
    }

    /**
     * Les cases que ce changement réveille : celles d'à côté, et celles où il remet de l'eau. Tout fil.
     *
     * @param after le monde une fois changé
     */
    static long[] around(Copier.Look after, Positions before, Positions now) {
        Set<Long> woken = new LinkedHashSet<>();
        for (int i = 0; i < now.size && woken.size() < MOST; i++) {
            Kind old = before.kind[i], put = now.kind[i];
            boolean air = put.material.isAir(), same = put.solid && old.solid && !put.wet && !old.wet;
            if (same || !air && !put.wet && !put.solid) {
                continue;
            }
            int x = now.x[i], y = now.y[i], z = now.z[i];
            boolean open = false;
            for (int[] d : Falls.AROUND) {
                Kind near = after.at(x + d[0], y + d[1], z + d[2]);
                if (near == null) {
                    continue;
                }
                // une source ne coule que là où un bloc la retenait, jamais vers le haut ; le reste se nourrit d'à côté, et s'en ressent toujours
                if (near.wet && (!near.source || air && !old.wet && d[1] >= 0)) {
                    woken.add(ZoneEditor.pack(x + d[0], y + d[1], z + d[2]));
                }
                open |= d[1] <= 0 && !near.wet && !near.solid;
            }
            if (put.wet && (open || !put.source)) {
                woken.add(ZoneEditor.pack(x, y, z));
            }
        }
        return woken.isEmpty() ? ZoneManager.NO_CELLS : woken.stream().mapToLong(Long::longValue).toArray();
    }
}

package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.Cry_Legende.sHWorldEditJoueur.buildstick.WorkZone.Hit;
import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneEditor;
import org.Cry_Legende.sHWorldEditJoueur.utils.LongSet;

import java.util.List;

/**
 * Ce qu'un regard touche d'un chantier : ses cases, ou sa boîte entière quand elles sont trop nombreuses pour se retenir. Rien n'y change. Tout fil.
 *
 * @param cells null : toute la boîte
 */
record Target(int id, int[] min, int[] max, LongSet cells) {

    static Target of(int id, int[] min, int[] max, long[] cells) {
        LongSet set = cells == null ? null : new LongSet(cells.length);
        for (int i = 0; cells != null && i < cells.length; i++) {
            set.add(cells[i]);
        }
        return new Target(id, min, max, set);
    }

    boolean has(int x, int y, int z) {
        return x >= min[0] && y >= min[1] && z >= min[2] && x <= max[0] && y <= max[1] && z <= max[2] && (cells == null || cells.contains(ZoneEditor.pack(x, y, z)));
    }

    /**
     * Le premier que ce regard touche, null s'il n'en touche aucun.
     *
     * @param before jusqu'où il porte : le bloc plein qui l'arrête, sa case comprise
     */
    static Target aimed(List<Target> all, double[] eye, double[] look, double before) {
        if (all.isEmpty()) {
            return null;
        }
        Target[] found = new Target[1];
        Surroundings.walk(eye, look, before, (x, y, z, far, axis, sign) -> {
            for (Target t : all) {
                if (t.has(x, y, z)) {
                    found[0] = t;
                    return new Hit(far, axis, sign);
                }
            }
            return null;
        });
        return found[0];
    }
}

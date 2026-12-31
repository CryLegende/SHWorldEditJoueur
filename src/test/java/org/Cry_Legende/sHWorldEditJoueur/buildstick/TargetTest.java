package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneEditor;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Quel chantier un regard touche. */
class TargetTest {

    private static final double[] EYE = {0.5, 1.6, 0.5}, EAST = {1, 0, 0};

    private static long at(int x, int y, int z) {
        return ZoneEditor.pack(x, y, z);
    }

    private static Target cells(int id, long... cells) {
        int[] min = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE}, max = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
        for (long c : cells) {
            int[] p = {ZoneEditor.x(c), ZoneEditor.y(c), ZoneEditor.z(c)};
            for (int i = 0; i < 3; i++) {
                min[i] = Math.min(min[i], p[i]);
                max[i] = Math.max(max[i], p[i]);
            }
        }
        return Target.of(id, min, max, cells);
    }

    private static Integer seen(double before, Target... all) {
        Target t = Target.aimed(List.of(all), EYE, EAST, before);
        return t == null ? null : t.id();
    }

    @Test
    void lePlusProcheGagne() {
        Target near = cells(1, at(5, 1, 0)), far = cells(2, at(9, 1, 0));
        assertEquals(1, seen(30, far, near));
        assertEquals(2, seen(30, far));
    }

    @Test
    void unBlocPleinLeCache() {
        assertNull(seen(3, cells(1, at(5, 1, 0))));
        // collé contre ce bloc : la case devant lui compte encore
        assertEquals(1, seen(5.6, cells(1, at(5, 1, 0))));
    }

    @Test
    void onVoitATraversCeQuiEstDejaFait() {
        // de ce mur, seul le bas manque encore : au-dessus, le regard passe
        Target wall = cells(1, at(5, 0, 0), at(5, 0, 1), at(5, 2, 1)), behind = cells(2, at(8, 1, 0));
        assertEquals(2, seen(30, wall, behind));
    }

    @Test
    void uneZoneImmenseSeViseParSaBoite() {
        Target box = new Target(3, new int[] {4, -10, -10}, new int[] {20, 10, 10}, null);
        assertEquals(3, seen(30, box));
        assertNull(Target.aimed(List.of(box), EYE, new double[] {-1, 0, 0}, 30));
        assertNull(Target.aimed(List.of(), EYE, EAST, 30));
    }
}

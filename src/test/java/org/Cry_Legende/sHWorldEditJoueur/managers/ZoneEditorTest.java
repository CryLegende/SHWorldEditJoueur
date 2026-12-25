package org.Cry_Legende.sHWorldEditJoueur.managers;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Une position en un seul nombre : elle se relit exactement, négatifs compris, et deux positions n'ont jamais le même. */
class ZoneEditorTest {

    private static final int[] SIDES = {-30_000_000, -1200, -17, -16, -1, 0, 1, 15, 16, 1200, 30_000_000};
    private static final int[] HEIGHTS = {-2048, -64, -1, 0, 1, 63, 319, 2047};

    @Test
    void aPackedCellReadsBackExactly() {
        Set<Long> seen = new HashSet<>();
        for (int x : SIDES) {
            for (int y : HEIGHTS) {
                for (int z : SIDES) {
                    long cell = ZoneEditor.pack(x, y, z);
                    assertEquals(x, ZoneEditor.x(cell));
                    assertEquals(y, ZoneEditor.y(cell));
                    assertEquals(z, ZoneEditor.z(cell));
                    assertTrue(seen.add(cell), x + " " + y + " " + z);
                }
            }
        }
    }
}

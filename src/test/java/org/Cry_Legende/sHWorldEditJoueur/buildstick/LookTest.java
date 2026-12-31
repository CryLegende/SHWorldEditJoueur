package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Un voile écrit dans buildsticks.yml : sa couleur, puis à quel point il cache ce qui est derrière. */
class LookTest {

    @Test
    void aVeilIsAColourAndAPercentage() {
        assertEquals(0x4760E07C, Look.veil("#60E07C 28"));
        assertEquals(0xFF000000, Look.veil("000000 100 %"));
        assertEquals(0xFFFF9A3C, Look.veil(" #ff9a3c 250 "));
    }

    @Test
    void zeroPercentIsNoVeilAtAll() {
        assertEquals(0, Look.veil("#60E07C 0"));
    }

    @Test
    void anythingElseIsRefused() {
        for (String text : new String[]{null, "", "vert", "#60E07C", "#60E07 28", "#60E07C beaucoup", "28 #60E07C"}) {
            assertNull(Look.veil(text), String.valueOf(text));
        }
    }
}

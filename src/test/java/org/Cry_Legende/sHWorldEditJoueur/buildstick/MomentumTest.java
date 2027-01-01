package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Les clics qui suivent la fin d'une zone. */
class MomentumTest {

    private final Momentum momentum = new Momentum();

    private static double[] look(double yaw, double pitch) {
        double y = Math.toRadians(yaw), p = Math.toRadians(pitch);
        return new double[] {-Math.sin(y) * Math.cos(p), -Math.sin(p), Math.cos(y) * Math.cos(p)};
    }

    @Test
    void unDoubleClic() {
        assertFalse(momentum.takes(0, false, look(0, 40)), "rien ne vient de finir");
        momentum.done(100, false, look(0, 40));
        assertTrue(momentum.takes(100, false, look(0, 40)));
        assertTrue(momentum.takes(104, false, look(1, 40.5)), "sa main a tremblé");
        assertTrue(momentum.takes(109, false, look(0, 40)));
        assertFalse(momentum.takes(110, false, look(0, 40)), "une demi-seconde plus tard, il le veut");
    }

    @Test
    void ilClaqueSansArret() {
        momentum.done(100, true, look(0, 40));
        int kept = 0;
        for (int t = 103; t < 140; t += 3) {
            kept += momentum.takes(t, true, look(0, 40)) ? 0 : 1;
        }
        assertTrue(kept >= 9, "ses clics ne se perdent qu'une demi-seconde, pas tant qu'il clique");
    }

    @Test
    void ilContinueAilleurs() {
        momentum.done(100, false, look(0, 40));
        // une rafale de cinq clics par seconde, une case plus loin à chaque fois : à dix blocs, chacune est à plus de 5°
        for (int i = 1; i <= 8; i++) {
            assertFalse(momentum.takes(100 + 4 * i, false, look(5.5 * i, 40)));
        }
    }

    @Test
    void laCopieSuivanteEstAttendue() {
        momentum.done(100, false, look(0, 40));
        momentum.until(105);
        assertTrue(momentum.takes(104, false, look(0, 40)), "un double clic ne pose pas deux étages");
        assertFalse(momentum.takes(105, false, look(0, 40)));
    }

    @Test
    void lAutreBouton() {
        momentum.done(100, false, look(0, 40));
        assertFalse(momentum.takes(103, true, look(0, 40)));
    }
}

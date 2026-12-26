package org.Cry_Legende.sHWorldEditJoueur.managers;

import org.bukkit.util.BoundingBox;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Celui qui pose là où il se tient : ses pieds sont à la hauteur 1, il mesure 1,8. */
class LiftTest {

    private static final Lift.Cells NOTHING = (x, y, z) -> false, GROUND = (x, y, z) -> y <= 0;

    private static BoundingBox at(double x, double y, double z) {
        return new BoundingBox(x - 0.3, y, z - 0.3, x + 0.3, y + 1.8, z + 0.3);
    }

    @Test
    void uneCoucheLeMonteDUnBloc() {
        assertEquals(2, Lift.feet(at(.5, 1, .5), 1, (x, y, z) -> y == 1, GROUND));
        assertEquals(1.5, Lift.feet(at(.5, 1, .5), 0.5, (x, y, z) -> y == 1, GROUND), "des dalles");
        assertEquals(2.5, Lift.feet(at(.5, 1, .5), 1.5, (x, y, z) -> y == 1, GROUND), "des clôtures");
        // à cheval sur deux cases, une seule suffit
        assertEquals(2, Lift.feet(at(1.1, 1, .5), 1, (x, y, z) -> y == 1 && x == 0, GROUND));
    }

    @Test
    void rienSurLuiIlNeBougePas() {
        assertEquals(1, Lift.feet(at(.5, 1, .5), 1, (x, y, z) -> y == 0, GROUND));
        assertEquals(1, Lift.feet(at(.5, 1, .5), 1, (x, y, z) -> y == 3, GROUND), "un plafond au-dessus de sa tête");
        assertEquals(1, Lift.feet(at(.5, 1, .5), 1, (x, y, z) -> y == 1 && x == 1, GROUND));
        assertEquals(1, Lift.feet(at(.5, 1, .5), 1, NOTHING, NOTHING));
    }

    @Test
    void troisBlocsAuPlus() {
        assertEquals(4, Lift.feet(at(.5, 1, .5), 1, (x, y, z) -> y >= 1 && y <= 3, GROUND));
        assertTrue(Double.isNaN(Lift.feet(at(.5, 1, .5), 1, (x, y, z) -> y >= 1 && y <= 4, GROUND)));
    }

    @Test
    void sansPlaceAuDessusIlResteLa() {
        assertTrue(Double.isNaN(Lift.feet(at(.5, 1, .5), 1, (x, y, z) -> y == 1, (x, y, z) -> y == 3)));
        // le plafond est assez haut
        assertEquals(2, Lift.feet(at(.5, 1, .5), 1, (x, y, z) -> y == 1, (x, y, z) -> y == 4 || y == 0));
        // debout sur une dalle basse, dans sa case : elle ne le gêne pas
        assertEquals(2, Lift.feet(at(.5, 1.5, .5), 1, (x, y, z) -> y == 1, (x, y, z) -> y == 1));
    }
}

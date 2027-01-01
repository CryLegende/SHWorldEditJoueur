package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.Cry_Legende.sHWorldEditJoueur.managers.Boxes;
import org.bukkit.Location;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Le modèle qu'il tient : quand il suit son regard, et quand il reste là. */
class CargoTest {

    private final Cargo cargo = new Cargo(Boxes.box(8, 4, 6), null, null, 100);

    private static Location eyes(double yaw) {
        return new Location(null, 0, 101.6, 0, (float) yaw, 10);
    }

    private static int[] p(int x, int y, int z) {
        return new int[] {x, y, z};
    }

    /** Il maintient le bouton, presse ses touches, et relâche. */
    private void set(int... by) {
        cargo.grip(cargo.at());
        cargo.push(by);
        cargo.ungrip(true, eyes(0));
    }

    @Test
    void ilResteLaJusquACeQuIlRegardeAilleurs() {
        cargo.rest(eyes(0), p(10, 100, 10));
        assertFalse(cargo.wakes(eyes(3)));
        assertArrayEquals(p(10, 100, 10), cargo.at());
        assertTrue(cargo.wakes(eyes(5)));
        assertNull(cargo.at(), "il suit son regard");
        assertFalse(cargo.wakes(eyes(50)), "une seule fois");
    }

    @Test
    void unSimpleClicNeLeCalePas() {
        cargo.free();
        cargo.grip(p(3, 100, 3));
        assertArrayEquals(p(3, 100, 3), cargo.at(), "il ne bouge plus tant que le bouton est enfoncé");
        cargo.ungrip(false, eyes(0));
        assertFalse(cargo.pinned());
        assertArrayEquals(p(3, 100, 3), cargo.at(), "le temps que ses blocs arrivent");
        assertTrue(cargo.wakes(eyes(9)));
    }

    @Test
    void regleIlResteCaleOuQuIlRegarde() {
        cargo.free();
        cargo.grip(p(3, 100, 3));
        cargo.push(p(0, 2, -1));
        cargo.ungrip(true, eyes(0));
        assertTrue(cargo.pinned());
        assertFalse(cargo.wakes(eyes(170)));
        assertArrayEquals(p(3, 102, 2), cargo.at());
        // un clic le pose, et n'y change rien s'il ne se pose pas
        cargo.grip(cargo.at());
        cargo.ungrip(false, eyes(170));
        assertTrue(cargo.pinned());
        cargo.free();
        assertFalse(cargo.pinned());
        assertNull(cargo.at());
    }

    @Test
    void dixEtagesDixClics() {
        cargo.rest(eyes(0), p(10, 100, 10));
        set(0, 4, 0);
        assertArrayEquals(p(0, 4, 0), cargo.shift(cargo.at()));
        for (int floor = 1; floor <= 10; floor++) {
            assertArrayEquals(p(10, 100 + 4 * floor, 10), cargo.at());
            assertTrue(cargo.placed(eyes(0), cargo.at().clone()), "l'étage suivant se propose");
            assertTrue(cargo.pinned());
            assertFalse(cargo.quiet);
        }
        // un autre écart en route : c'est lui qui se répète
        set(3, 0, 0);
        assertTrue(cargo.placed(eyes(0), cargo.at().clone()));
        assertArrayEquals(p(16, 148, 10), cargo.at());
        assertArrayEquals(p(3, 4, 0), cargo.shift(cargo.at()));
    }

    @Test
    void poseeDuRegardLaSuivanteNeSeProposePas() {
        cargo.rest(eyes(0), p(10, 100, 10));
        cargo.wakes(eyes(40));
        cargo.grip(p(20, 100, 12));
        cargo.push(p(1, 0, 0));
        cargo.ungrip(true, eyes(40));
        assertFalse(cargo.placed(eyes(40), cargo.at().clone()));
        assertTrue(cargo.quiet, "elle ne cache pas ce qu'il vient de bâtir");
        assertFalse(cargo.pinned());
        assertArrayEquals(p(0, 0, 0), cargo.shift(cargo.at()));
        // de là, ses touches seules : l'écart se répète
        set(8, 0, 0);
        cargo.quiet = false;
        assertTrue(cargo.placed(eyes(40), cargo.at().clone()));
        assertArrayEquals(p(37, 100, 12), cargo.at());
    }

    @Test
    void viseePuisAligneeAuxTouchesElleSeRepete() {
        cargo.rest(eyes(0), p(10, 100, 10));
        cargo.wakes(eyes(40));
        // il l'amène du regard près de la première, puis l'aligne
        cargo.grip(p(19, 101, 10));
        cargo.push(p(-1, 0, 0));
        cargo.push(p(0, -1, 0));
        cargo.ungrip(true, eyes(40));
        assertTrue(cargo.placed(eyes(40), cargo.at().clone()));
        assertArrayEquals(p(26, 100, 10), cargo.at());
        // du regard seul, même tombée juste, elle ne se répète pas : il n'a rien réglé
        cargo.free();
        cargo.grip(p(18, 104, 10));
        cargo.ungrip(false, eyes(20));
        assertFalse(cargo.placed(eyes(20), p(18, 104, 10)));
    }

    @Test
    void reposeeAuMemeEndroit() {
        cargo.rest(eyes(0), p(10, 100, 10));
        cargo.grip(cargo.at());
        cargo.ungrip(false, eyes(0));
        assertFalse(cargo.placed(eyes(0), cargo.at().clone()), "un écart nul ne se répète pas");
        assertTrue(cargo.quiet);
    }

    @Test
    void tourneIlGardeSonMilieu() {
        cargo.rest(eyes(0), p(10, 100, 10));
        cargo.grip(cargo.at());
        cargo.turn(cargo.turn.right());
        // 8 sur 6 devient 6 sur 8
        assertArrayEquals(p(11, 100, 9), cargo.at());
        assertNull(cargo.shift(cargo.at()), "dans un autre sens, un décalage ne dit plus rien");
        cargo.ungrip(true, eyes(0));
        assertFalse(cargo.placed(eyes(0), cargo.at().clone()));
    }
}

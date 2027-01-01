package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** À quelle distance se tient le modèle qu'il porte. */
class FollowTest {

    private static final double NOTHING = Double.POSITIVE_INFINITY;
    private static final long MS = 1_000_000;

    @Test
    void dansLeVideIlGardeSaDistance() {
        Follow f = Follow.at(7).next(12, 1);
        assertEquals(12, f.far());
        for (int i = 1; i < 90; i++) {
            f = f.next(NOTHING, i * 50 * MS);
            assertEquals(12, f.far());
            assertFalse(f.waits());
        }
        // un bloc plus près le ramène tout de suite
        assertEquals(6, f.next(6, 5000 * MS).far());
    }

    @Test
    void unTrouNeLEnvoiePasAuFond() {
        Follow f = Follow.at(10);
        // à dix blocs, un trou d'un bloc : on y voit le sol, vingt-cinq blocs plus loin
        for (int i = 1; i <= 3; i++) {
            f = f.next(25, (1 + 40 * i) * MS);
            assertTrue(f.waits());
            assertEquals(10, f.far());
        }
        f = f.next(10, 200 * MS);
        assertFalse(f.waits());
        assertEquals(10, f.far());
    }

    @Test
    void niUnBlocCroiseEnTournantLaTete() {
        Follow f = Follow.at(9);
        // il tourne vers le vide, et passe devant un mur à vingt blocs
        for (int ms = 0; ms < 200; ms += 50) {
            f = f.next(ms > 50 && ms < 150 ? 20 : NOTHING, (1000 + ms) * MS);
            assertEquals(9, f.far());
        }
        assertFalse(f.waits());
    }

    @Test
    void maisIlYVaSIlInsiste() {
        Follow f = Follow.at(10).next(25, 100 * MS);
        assertTrue(f.next(25, 300 * MS).waits());
        Follow there = f.next(25, (100 + Follow.WAIT) * MS);
        assertFalse(there.waits());
        assertEquals(25, there.far());
        // un peu plus loin, c'est tout de suite
        assertEquals(18, Follow.at(10).next(18, 2).far());
    }

    @Test
    void prisDansLaFenetreIlVaOuIlRegarde() {
        Follow f = Follow.ahead(9).next(28, 1);
        assertFalse(f.waits());
        assertEquals(28, f.far());
        // ensuite, comme les autres
        assertTrue(Follow.ahead(9).next(NOTHING, 1).next(28, 2).waits());
    }
}

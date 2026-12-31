package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Le bouton gauche, tel que le jeu 26.4 en parle : l'ordre de ses messages, tick par tick. */
class LeftButtonTest {

    private final LeftButton button = new LeftButton();
    private long now;

    /** Un tick de son jeu où il tient le même bloc. */
    private boolean held() {
        assertTrue(button.swing(now), "ce coup de bras est celui du bouton tenu");
        return end();
    }

    private boolean end() {
        now += 50_000_000L;
        return button.tick(null);
    }

    @Test
    void unClic() {
        assertTrue(button.start(now));
        assertFalse(held());
        assertFalse(held());
        button.stop();
        assertTrue(end(), "relâché");
        assertFalse(end(), "une seule fois");
        assertFalse(button.down(now));
        assertTrue(button.start(now), "le clic d'après en est un autre");
    }

    @Test
    void unClicPlusCourtQuUnTick() {
        assertTrue(button.start(now));
        assertTrue(button.swing(now));
        button.stop();
        assertTrue(end());
    }

    @Test
    void ilPasseDUnBlocALAutre() {
        assertTrue(button.start(now));
        assertFalse(held());
        for (int i = 0; i < 20; i++) {
            button.stop();
            assertFalse(button.start(now), "le même appui");
            assertFalse(held());
        }
        button.stop();
        assertTrue(end());
    }

    @Test
    void plusieursTicksQuiArriventEnsemble() {
        // une ligne lente les livre d'un coup : la fin de chacun les sépare toujours
        for (int i = 0; i < 3; i++) {
            assertTrue(button.start(now));
            assertTrue(button.swing(now));
            assertFalse(button.tick(null));
            button.stop();
            assertTrue(button.tick(null));
        }
    }

    @Test
    void enCreatif() {
        // il redit « je creuse » tous les six ticks, et jamais « j'arrête »
        assertTrue(button.start(now));
        assertFalse(held());
        for (int i = 0; i < 12; i++) {
            if (i % 6 == 5) {
                assertFalse(button.start(now));
            }
            assertFalse(held());
        }
        assertTrue(end(), "son bras n'a pas bougé : relâché");
    }

    @Test
    void revenuDuVideSurLeMemeBloc() {
        assertTrue(button.start(now));
        assertFalse(held());
        button.stop();
        assertTrue(end(), "dans le vide");
        assertFalse(end());
        // son jeu ne dit rien : son bras bouge, c'est tout
        assertFalse(button.swing(now));
        button.again(now);
        assertFalse(end());
        assertFalse(held());
        assertFalse(held());
        assertTrue(end(), "relâché sans « j'arrête »");
    }

    @Test
    void revenuPuisUnAutreBloc() {
        assertTrue(button.start(now));
        button.stop();
        assertTrue(end());
        button.again(now);
        assertFalse(held());
        assertFalse(button.start(now), "un autre bloc, le même appui");
        assertFalse(held());
        button.stop();
        assertTrue(end());
    }

    @Test
    void uneFenetreSOuvre() {
        // le jeu lâche ses touches sans dire « j'arrête » : son bras s'arrête
        assertTrue(button.start(now));
        assertFalse(held());
        assertTrue(end());
    }

    @Test
    void unJeuQuiNAnnoncePasSesTicks() {
        assertTrue(button.start(now));
        assertTrue(button.down(now + 100_000_000L));
        assertTrue(button.swing(now + 200_000_000L));
        assertTrue(button.down(now + 300_000_000L));
        assertFalse(button.down(now + 500_000_000L), "plus rien depuis longtemps");
        button.stop();
        assertFalse(button.down(now + 210_000_000L), "« j'arrête »");
    }

    @Test
    void ilChangeDObjet() {
        assertTrue(button.start(now));
        button.clear();
        assertFalse(end());
        assertFalse(button.down(now));
    }
}

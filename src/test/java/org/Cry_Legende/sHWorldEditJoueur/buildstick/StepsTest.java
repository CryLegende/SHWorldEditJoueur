package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Ses touches de déplacement, pendant qu'elles bougent ce qu'il tient. */
class StepsTest {

    private static final int FORWARD = 1, BACK = 2, LEFT = 4, RIGHT = 8, UP = 16, DOWN = 32, SOUTH = 0, WEST = 1, NORTH = 2, EAST = 3;

    private final Steps steps = new Steps();

    private static int[] by(int x, int y, int z) {
        return new int[] {x, y, z};
    }

    @Test
    void unAppuiUneCase() {
        steps.start();
        steps.keys(FORWARD, 10);
        steps.keys(0, 12);
        assertArrayEquals(by(0, 0, 1), steps.take(12, SOUTH));
        assertArrayEquals(by(0, 0, 0), steps.take(40, SOUTH), "relâchée, elle ne fait plus rien");
        // deux appuis entre deux ticks du serveur
        steps.keys(UP, 50);
        steps.keys(0, 51);
        steps.keys(UP, 52);
        steps.keys(0, 53);
        assertArrayEquals(by(0, 2, 0), steps.take(53, SOUTH));
    }

    @Test
    void chacunePousseOuElleLAuraitMene() {
        int[][] ahead = {by(0, 0, 1), by(-1, 0, 0), by(0, 0, -1), by(1, 0, 0)};
        for (int q = 0; q < 4; q++) {
            steps.start();
            assertArrayEquals(ahead[q], Steps.way(Steps.FORWARD, q));
            assertArrayEquals(ahead[q + 1 & 3], Steps.way(Steps.RIGHT, q), "sa droite, tourné vers " + q);
            assertArrayEquals(ahead[q + 2 & 3], Steps.way(Steps.BACK, q));
            assertArrayEquals(ahead[q + 3 & 3], Steps.way(Steps.LEFT, q));
        }
        steps.keys(RIGHT | DOWN, 5);
        assertArrayEquals(by(1, -1, 0), steps.take(5, NORTH));
        steps.keys(LEFT, 6);
        assertArrayEquals(by(-1, 0, 0), steps.take(6, NORTH));
        steps.keys(BACK, 7);
        assertArrayEquals(by(-1, 0, 0), steps.take(7, EAST));
    }

    @Test
    void gardeeEnfonceeElleRecommence() {
        steps.start();
        steps.keys(RIGHT, 100);
        int all = 0;
        for (int t = 100; t <= 106; t++) all += -steps.take(t, SOUTH)[0];
        assertEquals(1, all, "un appui un peu long ne fait qu'une case");
        for (int t = 107; t <= 128; t++) all += -steps.take(t, SOUTH)[0];
        assertEquals(1 + 8, all, "puis une case tous les trois ticks");
        // le serveur a pris du retard : rien ne se perd, même si elle vient d'être relâchée
        steps.keys(0, 134);
        assertArrayEquals(by(-2, 0, 0), steps.take(160, SOUTH));
    }

    @Test
    void ilAvancaitDejaEnCliquant() {
        steps.keys(FORWARD, 10);
        steps.start();
        for (int t = 10; t < 60; t++) assertArrayEquals(by(0, 0, 0), steps.take(t, SOUTH), "cette touche le faisait avancer, lui");
        // une autre se presse pendant ce temps
        steps.keys(FORWARD | UP, 60);
        assertArrayEquals(by(0, 1, 0), steps.take(60, SOUTH));
        // relâchée puis reprise, elle compte
        steps.keys(0, 61);
        steps.keys(FORWARD, 62);
        assertArrayEquals(by(0, 0, 1), steps.take(62, SOUTH));
    }

    @Test
    void sonAxeNeChangePasEnTravers() {
        assertEquals(SOUTH, Steps.quarter(0, -1));
        assertEquals(WEST, Steps.quarter(90, -1));
        assertEquals(NORTH, Steps.quarter(180, -1));
        assertEquals(NORTH, Steps.quarter(-180, -1));
        assertEquals(EAST, Steps.quarter(-90, -1));
        assertEquals(EAST, Steps.quarter(270, -1));
        assertEquals(WEST, Steps.quarter(46, -1));
        // il regardait le sud, et passe un peu la diagonale
        assertEquals(SOUTH, Steps.quarter(54, SOUTH));
        assertEquals(WEST, Steps.quarter(56, SOUTH));
        assertEquals(WEST, Steps.quarter(36, WEST));
        assertEquals(SOUTH, Steps.quarter(34, WEST));
        assertEquals(NORTH, Steps.quarter(-130, NORTH));
        assertEquals(EAST, Steps.quarter(-120, NORTH));
    }
}

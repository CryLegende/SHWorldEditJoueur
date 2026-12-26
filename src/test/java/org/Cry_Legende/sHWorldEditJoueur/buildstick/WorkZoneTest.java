package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Une zone dessinée du regard : le joueur est debout sur un sol dont le dessus est à 65, l'œil à 66,62. */
class WorkZoneTest {

    private static final double[] EYE = {0.5, 66.62, 0.5};
    private static final WorkZone.Limits OPEN = new WorkZone.Limits(128, 30, -64, 319, null);

    private static double[] to(double[] eye, double x, double y, double z) {
        double[] d = {x - eye[0], y - eye[1], z - eye[2]};
        double n = Math.sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2]);
        return new double[] {d[0] / n, d[1] / n, d[2] / n};
    }

    private static WorkZone floor(int x, int z, WorkZone.Limits limits) {
        return new WorkZone(new UUID(0, 1), new int[] {x, 64, z}, 1, 1, false, limits);
    }

    private static void is(WorkZone z, int x0, int y0, int z0, int x1, int y1, int z1) {
        assertArrayEquals(new int[] {x0, y0, z0, x1, y1, z1}, new int[] {z.min[0], z.min[1], z.min[2], z.max[0], z.max[1], z.max[2]}, Arrays.toString(z.min) + Arrays.toString(z.max));
    }

    @Test
    void unSolSuitLeRegard() {
        WorkZone z = floor(0, 5, OPEN);
        is(z, 0, 64, 5, 0, 64, 5);
        assertTrue(z.draw(EYE, to(EYE, 6.5, 65, 12.5), false, false));
        is(z, 0, 64, 5, 6, 64, 12);
        assertEquals("7 × 8", z.sizes());
        // il revient de l'autre côté du bloc cliqué
        assertTrue(z.draw(EYE, to(EYE, -3.5, 65, 3.5), false, false));
        is(z, -4, 64, 3, 0, 64, 5);
    }

    @Test
    void accroupiElleEstContreLaFace() {
        WorkZone z = floor(0, 5, OPEN);
        z.draw(EYE, to(EYE, 3.5, 65, 8.5), true, false);
        is(z, 0, 65, 5, 3, 65, 8);
        z.draw(EYE, to(EYE, 3.5, 65, 8.5), false, false);
        is(z, 0, 64, 5, 3, 64, 8);
    }

    @Test
    void unMurSeDessineSurLeMur() {
        // un mur devant lui, face vers lui (-z)
        WorkZone z = new WorkZone(new UUID(0, 1), new int[] {0, 66, 10}, 2, -1, false, OPEN);
        z.draw(EYE, to(EYE, 4.5, 70.5, 10), false, false);
        is(z, 0, 66, 10, 4, 70, 10);
        z.draw(EYE, to(EYE, 4.5, 70.5, 10), true, false);
        is(z, 0, 66, 9, 4, 70, 9);
    }

    @Test
    void leverLesYeuxDresseUnMurSurLeSol() {
        WorkZone z = floor(0, 6, OPEN);
        double[] up = to(EYE, 3.5, 69.5, 6);
        for (int i = 0; i < 2; i++) z.draw(EYE, up, false, false);
        assertEquals(64, z.max[1], "pas avant trois ticks");
        z.draw(EYE, up, false, false);
        is(z, 0, 65, 6, 3, 69, 6);
        // il baisse les yeux sans passer sous la première rangée : le mur rapetisse
        for (int i = 0; i < 5; i++) z.draw(EYE, to(EYE, 3.5, 66.5, 6), false, false);
        is(z, 0, 65, 6, 3, 66, 6);
        // plus bas, c'est de nouveau un sol
        for (int i = 0; i < 3; i++) z.draw(EYE, to(EYE, 2.5, 65, 3.5), false, false);
        is(z, 0, 64, 3, 2, 64, 6);
    }

    @Test
    void enLevantLesYeuxLeSolNeFilePasJusquALHorizon() {
        WorkZone z = floor(0, 6, OPEN);
        z.draw(EYE, to(EYE, 3.5, 65, 6.5), false, false);
        is(z, 0, 64, 6, 3, 64, 6);
        // un quart de seconde pour passer du sol au haut du mur
        for (double y = 65; y <= 69.5; y += 0.9) {
            z.draw(EYE, to(EYE, 3.5, y, 6), false, false);
            assertTrue(z.max[2] <= 7, "au plus un bloc de profondeur en chemin : " + Arrays.toString(z.max));
        }
        for (int i = 0; i < 3; i++) z.draw(EYE, to(EYE, 3.5, 69.5, 6), false, false);
        is(z, 0, 65, 6, 3, 69, 6);
        // qui regarde lentement au loin agrandit bien son sol jusque là
        WorkZone far = floor(0, 6, OPEN);
        for (double d = 6.5; d <= 24.5; d += 1) far.draw(EYE, to(EYE, 0.5, 65, d), false, false);
        is(far, 0, 64, 6, 0, 64, 24);
    }

    @Test
    void auPlafondLeMurDescend() {
        WorkZone z = new WorkZone(new UUID(0, 1), new int[] {0, 75, 6}, 1, -1, false, OPEN);
        double[] down = to(EYE, 2.5, 64.5, 6);
        for (int i = 0; i < 3; i++) z.draw(EYE, down, false, false);
        is(z, 0, 64, 6, 2, 74, 6);
    }

    @Test
    void elleNeSortNiDeLIleNiDuMonde() {
        WorkZone z = floor(0, 5, new WorkZone.Limits(128, 30, -64, 319, new int[] {-2, -2, 4, 9}));
        z.draw(EYE, to(EYE, 12.5, 65, 14.5), false, false);
        is(z, 0, 64, 5, 4, 64, 9);
        WorkZone small = floor(0, 5, new WorkZone.Limits(5, 30, -64, 319, null));
        small.draw(EYE, to(EYE, 12.5, 65, 14.5), false, false);
        is(small, 0, 64, 5, 4, 64, 9);
        // au-dessus de l'horizon : au plus loin que porte le regard, jamais plus
        WorkZone far = floor(0, 5, OPEN);
        far.draw(EYE, to(EYE, 0.5, 66.7, 40), false, false);
        assertEquals(30, far.max[2]);
    }

    @Test
    void uneFaceSeTireVersLeHautEtVersLeBas() {
        WorkZone z = floor(0, 5, OPEN);
        z.draw(EYE, to(EYE, 4.5, 65, 9.5), false, false);
        z.drop();
        double[] top = to(EYE, 2.5, 65, 7.5);
        int face = z.face(EYE, top, 100);
        assertEquals(2, face, "le dessus");
        z.grab(face, EYE, top);
        assertFalse(z.pull(EYE, top), "sans bouger, rien ne change");
        assertTrue(z.pull(EYE, to(EYE, 2.5, 69.0, 7.5)));
        is(z, 0, 64, 5, 4, 68, 9);
        assertEquals("5 × 5 × 5", z.sizes());
        // passée sous la rangée du sol, elle creuse, et cette rangée reste
        assertTrue(z.pull(EYE, to(EYE, 2.5, 61.0, 7.5)));
        is(z, 0, 61, 5, 4, 64, 9);
        assertTrue(z.pull(EYE, to(EYE, 2.5, 64.6, 7.5)));
        is(z, 0, 64, 5, 4, 64, 9);
        z.drop();
    }

    @Test
    void unMurDeFaceVientOuLeJoueurMontreLeSol() {
        WorkZone z = new WorkZone(new UUID(0, 1), new int[] {-2, 65, 10}, 2, -1, false, OPEN);
        z.draw(EYE, to(EYE, 3.5, 69.5, 10), false, false);
        is(z, -2, 65, 10, 3, 69, 10);
        double[] front = to(EYE, 0.5, 67.0, 10);
        int face = z.face(EYE, front, 100);
        assertEquals(5, face, "la face tournée vers lui");
        z.grab(face, EYE, front);
        assertFalse(z.pull(EYE, to(EYE, 1.5, 68.0, 10)), "il regarde encore le mur");
        assertTrue(z.pull(EYE, to(EYE, 0.5, 65.0, 6)));
        is(z, -2, 65, 6, 3, 69, 10);
        assertTrue(z.pull(EYE, front), "il regarde de nouveau le mur : comme avant");
        is(z, -2, 65, 10, 3, 69, 10);
    }

    @Test
    void uneFaceDeCoteSuitLeRegard() {
        WorkZone z = new WorkZone(new UUID(0, 1), new int[] {5, 65, 10}, 2, -1, false, OPEN);
        z.draw(EYE, to(EYE, 9.5, 69.5, 10), false, false);
        is(z, 5, 65, 10, 9, 69, 10);
        z.drop();
        // son côté gauche, vu de biais
        double[] eye = {0.5, 66.62, 9.5};
        double[] side = to(eye, 5, 66.5, 10.5);
        assertEquals(1, z.face(eye, side, 100));
        // presque de face : il montre le sol où le côté doit venir
        z.grab(1, eye, side);
        assertTrue(z.pull(eye, to(eye, 3, 65, 10.5)));
        assertEquals(3, z.min[0]);
        assertEquals(9, z.max[0]);
    }

    @Test
    void ceQuIlRegardeCompteSeulementDevantLesBlocs() {
        WorkZone z = floor(0, 5, OPEN);
        z.draw(EYE, to(EYE, 4.5, 65, 9.5), false, false);
        double[] top = to(EYE, 2.5, 65, 7.5);
        assertEquals(-1, z.face(EYE, top, 3), "un bloc la cache");
        assertEquals(-1, z.face(EYE, to(EYE, 2.5, 80, 7.5), 100));
        assertEquals(-1, z.face(EYE, to(EYE, 2.5, 65, -7.5), 100));
        // au bord : à un cheveu près, c'est encore elle
        assertEquals(1, z.face(EYE, to(EYE, -0.2, 64.5, 7.5), 100) < 0 ? -1 : 1);
        assertEquals(2, z.front(EYE), "le dessus d'un sol");
        // dedans : la face qu'il a devant lui
        double[] in = {2.5, 64.5, 7.5};
        assertEquals(4, z.face(in, new double[] {0, 0, 1}, 100));
        assertEquals(1, z.face(in, new double[] {-1, 0, 0}, 100));
    }

    @Test
    void lesDeuxCoinsSontEnFace() {
        WorkZone z = floor(0, 5, OPEN);
        z.draw(EYE, to(EYE, -3.5, 65, 9.5), false, false);
        assertArrayEquals(new int[] {0, 64, 5}, z.first());
        assertArrayEquals(new int[] {-4, 64, 9}, new int[] {z.last()[0], z.last()[1], z.last()[2]});
    }

    /** Un bloc posé au sol devant lui, face vers lui (-z) : il regarde le sol, la rangée vient vers lui. */
    @Test
    void dUnCoteLaRangeeSortDeLaFace() {
        WorkZone z = new WorkZone(new UUID(0, 1), new int[] {0, 65, 8}, 2, -1, false, OPEN);
        z.lies(true);
        z.draw(EYE, to(EYE, 0.5, 65, 3.5), true, false);
        is(z, 0, 65, 3, 0, 65, 7);
        // chaque longueur s'atteint, sans saut
        for (int d = 7; d >= 2; d--) {
            z.draw(EYE, to(EYE, 0.5, 65, d + 0.5), true, false);
            assertEquals(8 - d, z.side(2));
        }
        // il relève les yeux vers la face : un mur contre elle
        z.draw(EYE, to(EYE, 3.5, 68.5, 8), true, false);
        is(z, 0, 65, 7, 3, 68, 7);
        // le mur visé continue dessous : le regard le suit, sauf accroupi
        WorkZone wall = new WorkZone(new UUID(0, 1), new int[] {0, 66, 8}, 2, -1, false, OPEN);
        wall.draw(EYE, to(EYE, 0.5, 64.5, 8), true, false);
        is(wall, 0, 64, 7, 0, 66, 7);
        wall.draw(EYE, to(EYE, 0.5, 66, 4.5), true, true);
        is(wall, 0, 66, 4, 0, 66, 7);
    }

    /** Debout sur le bord d'un sol, il a cliqué son côté en se penchant, puis regarde le vide devant lui. */
    @Test
    void auDessusDuVideLaRangeePartDevant() {
        for (double at : new double[] {5.9, 6.25}) {
        double[] eye = {0.5, 66.62, at};
        WorkZone z = new WorkZone(new UUID(0, 1), new int[] {0, 64, 5}, 2, 1, false, OPEN);
        z.lies(true);
        z.draw(eye, to(eye, 0.5, 64, 12.5), true, false);
        is(z, 0, 64, 6, 0, 64, 12);
        assertFalse(z.draw(eye, to(eye, 0.5, 70, 12.5), true, false), "au-dessus de l'horizon, elle l'attend");
        }
    }

    @Test
    void accroupiUnSolSeDresse() {
        WorkZone z = floor(0, 6, OPEN);
        z.draw(EYE, to(EYE, 2.5, 66.5, 6), true, true);
        is(z, 0, 65, 6, 2, 66, 6);
    }

    /** Quoi qu'il regarde, la zone reste dans ses bornes, et la première case dedans tant qu'il dessine. */
    @Test
    void auHasard() {
        Random h = new Random(20261225);
        for (int n = 0; n < 4000; n++) {
            int axis = h.nextInt(3), sign = h.nextBoolean() ? 1 : -1;
            int[] area = {-20 - h.nextInt(20), -20 - h.nextInt(20), 20 + h.nextInt(20), 20 + h.nextInt(20)};
            WorkZone.Limits l = new WorkZone.Limits(1 + h.nextInt(64), 5 + h.nextInt(40), 40, 100, h.nextInt(4) == 0 ? null : area);
            int[] at = {h.nextInt(31) - 15, 50 + h.nextInt(40), h.nextInt(31) - 15};
            WorkZone z = new WorkZone(new UUID(0, 1), at.clone(), axis, sign, h.nextBoolean(), l);
            z.lies(h.nextBoolean());
            double[] eye = {at[0] + h.nextGaussian() * 8, at[1] + h.nextGaussian() * 5, at[2] + h.nextGaussian() * 8};
            for (int k = 0; k < 40; k++) {
                double[] look = to(new double[3], h.nextGaussian(), h.nextGaussian(), h.nextGaussian());
                if (h.nextInt(12) == 0) look = new double[] {0, h.nextBoolean() ? 1 : -1, 0};
                for (int r = 0; r < 1 + h.nextInt(4); r++) z.draw(eye, look, h.nextInt(3) == 0, h.nextInt(5) == 0);
                bounds(z, l, at, 1);
            }
            for (int k = 0; k < 6; k++) {
                double[] look = to(new double[3], h.nextGaussian(), h.nextGaussian(), h.nextGaussian());
                int face = z.face(eye, look, 1000);
                if (face < 0) face = h.nextInt(6);
                z.grab(face, eye, look);
                for (int r = 0; r < 10; r++) {
                    z.pull(eye, to(new double[3], look[0] + h.nextGaussian() * 0.4, look[1] + h.nextGaussian() * 0.4, look[2] + h.nextGaussian() * 0.4));
                    bounds(z, l, at, 1);
                }
                z.drop();
            }
        }
    }

    private static void bounds(WorkZone z, WorkZone.Limits l, int[] at, int slack) {
        for (int i = 0; i < 3; i++) {
            assertTrue(z.min[i] <= z.max[i]);
            assertTrue(z.side(i) <= l.side() + slack, () -> "côté " + Arrays.toString(z.min) + Arrays.toString(z.max));
        }
        assertTrue(z.cells() <= Math.max(WorkZone.CELLS, 64 * 64));
        assertTrue(z.min[1] >= 40 - slack && z.max[1] <= 100 + slack);
        if (l.area() != null) {
            assertTrue(z.min[0] >= l.area()[0] - slack && z.max[0] <= l.area()[2] + slack && z.min[2] >= l.area()[1] - slack && z.max[2] <= l.area()[3] + slack);
        }
    }

    // ------------------------------------------------------------------ prolonger un bloc du bord

    private static final boolean X = true, O = false;

    private static WorkZone from(int[] clicked, int axis, int sign, boolean... edges) {
        WorkZone z = new WorkZone(new UUID(0, 1), clicked, axis, sign, true, OPEN);
        z.edges(edges);
        return z;
    }

    @Test
    void unePlateformeSAgranditAuDessusDuVide() {
        // le dernier bloc d'une plateforme : le vide commence vers +z
        WorkZone z = from(new int[] {0, 64, 5}, 1, 1, O, O, X, X, X, O);
        z.draw(EYE, to(EYE, 4.5, 65, 12.5), true, false);
        assertTrue(z.continues());
        is(z, 0, 64, 6, 4, 64, 12);
        assertEquals("5 × 7", z.sizes());
        // le long du bord, ou vers l'intérieur : une couche par-dessus
        z.draw(EYE, to(EYE, 4.5, 65, 5.5), true, false);
        assertFalse(z.continues());
        is(z, 0, 65, 5, 4, 65, 5);
        z.draw(EYE, to(EYE, 2.5, 65, 3.5), true, false);
        is(z, 0, 65, 3, 2, 65, 5);
    }

    @Test
    void unBlocSeulDevientUneRangeeDansChaqueSens() {
        // posé sur le sol, tout est libre autour de lui ; vu par le dessus
        for (int[] to : new int[][] {{6, 5, 1, 0}, {-6, 5, -1, 0}, {0, 11, 0, 1}, {0, 2, 0, -1}}) {
            WorkZone z = from(new int[] {0, 64, 5}, 1, 1, X, X, X, O, X, X);
            z.draw(EYE, to(EYE, to[0] + 0.5, 65, to[1] + 0.5), true, false);
            assertTrue(z.continues());
            is(z, to[2] == 0 ? 0 : Math.min(to[0], to[2]), 64, to[3] == 0 ? 5 : Math.min(to[1], 5 + to[3]), to[2] == 0 ? 0 : Math.max(to[0], to[2]), 64, to[3] == 0 ? 5 : Math.max(to[1], 5 + to[3]));
        }
        // en biais, il est le coin du rectangle
        WorkZone z = from(new int[] {0, 64, 5}, 1, 1, X, X, X, O, X, X);
        z.draw(EYE, to(EYE, 4.5, 65, 9.5), true, false);
        is(z, 0, 64, 5, 4, 64, 9);
        // vu par le côté qui fait face au joueur, il s'allonge à droite, à gauche, ou monte
        z = from(new int[] {0, 66, 5}, 2, -1, X, X, X, O, X, X);
        z.draw(EYE, to(EYE, 4.5, 66.5, 5), true, false);
        is(z, 1, 66, 5, 4, 66, 5);
        z.draw(EYE, to(EYE, 0.5, 69.5, 5), true, false);
        is(z, 0, 67, 5, 0, 69, 5);
    }

    @Test
    void unMurMonteDansSonPlan() {
        // le haut d'un mur, vu de face : rien au-dessus, le mur continue des deux côtés
        WorkZone z = from(new int[] {0, 66, 10}, 2, -1, O, O, X, O, X, X);
        z.draw(EYE, to(EYE, 3.5, 70.5, 10), true, false);
        assertTrue(z.continues());
        is(z, 0, 67, 10, 3, 70, 10);
        // au milieu du mur : une épaisseur de plus
        z = from(new int[] {0, 66, 10}, 2, -1, O, O, O, O, X, X);
        z.draw(EYE, to(EYE, 3.5, 70.5, 10), true, false);
        is(z, 0, 66, 9, 3, 70, 9);
    }

    @Test
    void unMurDresseACoteDUnBlocPartDuMemeSol() {
        WorkZone z = from(new int[] {0, 65, 8}, 1, 1, X, X, X, O, X, X);
        for (int i = 0; i < 6; i++) z.draw(EYE, to(EYE, 4.5, 70.5, 8), true, false);
        is(z, 0, 65, 8, 4, 70, 8);
        // au milieu d'un sol, il se dresse dessus
        z = from(new int[] {0, 64, 8}, 1, 1, O, O, X, O, O, O);
        for (int i = 0; i < 6; i++) z.draw(EYE, to(EYE, 4.5, 70.5, 8), true, false);
        is(z, 0, 65, 8, 4, 70, 8);
    }

    @Test
    void unPlafondSeProlongeAussi() {
        double[] eye = {0.5, 66.62, 0.5};
        WorkZone z = from(new int[] {0, 70, 3}, 1, -1, O, O, X, X, X, O);
        z.draw(eye, to(eye, 0.5, 70, 7.5), true, false);
        assertTrue(z.continues());
        is(z, 0, 70, 4, 0, 70, 7);
    }

    @Test
    void leDessusDUneDalleEstUnDemiBlocPlusBas() {
        WorkZone z = from(new int[] {0, 64, 4}, 1, 1, O, O, X, O, O, O);
        z.surface(new org.bukkit.util.Vector(0.5, 64.5, 4.5));
        z.draw(EYE, to(EYE, 3.5, 64.5, 9.5), false, false);
        is(z, 0, 64, 4, 3, 64, 9);
    }
}

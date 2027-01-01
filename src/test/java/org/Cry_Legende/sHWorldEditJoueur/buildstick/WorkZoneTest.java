package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.Cry_Legende.sHWorldEditJoueur.buildstick.WorkZone.Cut;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.WorkZone.Grip;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.WorkZone.Hit;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.WorkZone.Limits;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.WorkZone.Place;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Une zone dessinée du regard, dans un petit monde de blocs pleins. Les scènes sont celles d'un joueur : où il se tient, ce qu'il vise en appuyant, où il regarde
 * ensuite, et le rectangle qu'il attend. Le dessus d'un sol est à la hauteur 1, les yeux 1,62 au-dessus des pieds.
 */
class WorkZoneTest {

    private static final Limits OPEN = new Limits(400, 300_000, 30, -64, 319, null);

    /** Des pavés pleins, et des trous. */
    private static final class World implements WorkZone.View {
        private final Set<List<Integer>> blocks = new HashSet<>();

        World with(int x0, int y0, int z0, int x1, int y1, int z1) {
            for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) blocks.add(List.of(x, y, z));
            return this;
        }

        World without(int x0, int y0, int z0, int x1, int y1, int z1) {
            for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) for (int z = z0; z <= z1; z++) blocks.remove(List.of(x, y, z));
            return this;
        }

        @Override
        public boolean free(int x, int y, int z) {
            return !blocks.contains(List.of(x, y, z));
        }

        @Override
        public Hit hit(double[] eye, double[] look, double reach) {
            return Surroundings.walk(eye, look, reach, (x, y, z, far, axis, sign) -> free(x, y, z) || axis < 0 ? null : new Hit(far, axis, sign));
        }
    }

    /** Un sol, large et profond. */
    private static World floor() {
        return new World().with(-14, 0, -10, 14, 0, 34);
    }

    /** Un terrain bien plus grand que la portée. */
    private static World field() {
        return new World().with(-60, 0, -10, 60, 0, 90);
    }

    /** Une plateforme de 9 sur 9. */
    private static World platform() {
        return new World().with(-4, 0, -4, 4, 0, 4);
    }

    private static double[] to(double[] eye, double... p) {
        double[] d = {p[0] - eye[0], p[1] - eye[1], p[2] - eye[2]};
        double n = Math.sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2]);
        return new double[] {d[0] / n, d[1] / n, d[2] / n};
    }

    /** Un joueur qui dessine : il se tient là, et son regard va d'un point à l'autre comme une vraie souris. */
    private static final class Player {
        final World world;
        final double[] eye;
        Place place = Place.FILL;
        Limits limits = OPEN;
        WorkZone zone;
        double[] at;
        /** La face allumée quand il l'a lâchée. */
        int lit;

        Player(World world, double x, double y, double z) {
            this.world = world;
            eye = new double[] {x, y + 1.62, z};
        }

        Player mode(Place place) {
            this.place = place;
            return this;
        }

        Player limits(Limits limits) {
            this.limits = limits;
            return this;
        }

        /** Il appuie en visant ce point : la zone part du bloc plein qu'il y trouve. */
        Player press(double... p) {
            double[] look = to(eye, p);
            at = look;
            int[] cell = new int[3];
            Hit h = Surroundings.walk(eye, look, limits.reach(), (x, y, z, far, axis, sign) -> {
                if (world.free(x, y, z) || axis < 0) return null;
                cell[0] = x;
                cell[1] = y;
                cell[2] = z;
                return new Hit(far, axis, sign);
            });
            assertNotNull(h, "il ne vise aucun bloc");
            int[] front = cell.clone(), under = cell.clone();
            front[h.axis()] += h.sign();
            front[1]--;
            under[1]--;
            boolean lies = h.axis() != 1 && (!world.free(front[0], front[1], front[2]) || world.free(under[0], under[1], under[2]));
            zone = new WorkZone(new UUID(0, 1), cell, h.axis(), h.sign(), eye[h.axis()] + look[h.axis()] * h.far(), false, lies, place, limits);
            for (int i = 0; i < 5; i++) zone.draw(eye, look, world);
            return this;
        }

        /** Son regard va jusque là en tant de ticks, d'un angle régulier, puis il y reste un quart de seconde. */
        Player look(int ticks, double... p) {
            double yaw = Math.atan2(-at[0], at[2]), pitch = Math.asin(-at[1]);
            double[] end = to(eye, p);
            double yaw2 = Math.atan2(-end[0], end[2]), pitch2 = Math.asin(-end[1]);
            for (int i = 1; i <= ticks + 5; i++) {
                double k = Math.min(1, (double) i / ticks), a = yaw + (yaw2 - yaw) * k, b = pitch + (pitch2 - pitch) * k;
                zone.draw(eye, new double[] {-Math.sin(a) * Math.cos(b), -Math.sin(b), Math.cos(a) * Math.cos(b)}, world);
            }
            at = end;
            return this;
        }

        Player look(double... p) {
            return look(7, p);
        }

        void is(int x0, int y0, int z0, int x1, int y1, int z1) {
            WorkZoneTest.is(zone, x0, y0, z0, x1, y1, z1);
        }

        /** Sa touche dresse la zone, ou la couche. */
        Player flip() {
            zone.flip();
            return this;
        }

        /** Relâché, il maintient de nouveau en visant ce point, puis regarde celui-là. */
        Grip pull(double[] a, double[] b) {
            zone.drop();
            double[] look = to(eye, a);
            Hit h = world.hit(eye, look, limits.reach());
            Grip g = zone.grip(eye, look, h == null ? Double.POSITIVE_INFINITY : h.far() + 0.2);
            assertNotNull(g, "il ne la prend pas");
            zone.take(g, eye, look);
            for (int i = 1; i <= 7; i++) {
                double[] p = new double[3];
                for (int k = 0; k < 3; k++) p[k] = a[k] + (b[k] - a[k]) * i / 7;
                zone.pull(eye, to(eye, p), world);
            }
            zone.drop();
            return g;
        }

        /** Il la prend de là où il est en visant {@code a}, puis va là-bas sans la lâcher, et y regarde {@code b}. */
        Player walk(double[] a, double[] there, double[] b) {
            zone.drop();
            double[] look = to(eye, a), from = eye.clone();
            Grip g = zone.grip(eye, look, world.hit(eye, look, limits.reach()).far() + 0.2);
            assertTrue(g.middle(), "il en tient un bord");
            zone.take(g, eye, look);
            for (int i = 1; i <= 25; i++) {
                for (int k = 0; k < 3; k++) eye[k] = from[k] + (there[k] - from[k]) * Math.min(1, i / 20.0);
                zone.pull(eye, to(eye, b), world);
            }
            lit = zone.holds().face();
            zone.drop();
            return this;
        }
    }

    private static void is(WorkZone z, int x0, int y0, int z0, int x1, int y1, int z1) {
        assertArrayEquals(new int[] {x0, y0, z0, x1, y1, z1}, new int[] {z.min[0], z.min[1], z.min[2], z.max[0], z.max[1], z.max[2]}, Arrays.toString(z.min) + Arrays.toString(z.max));
    }

    // ------------------------------------------------------------------ en vol, au-dessus : une touche dresse le mur, ou le couche

    /** Huit blocs au-dessus du sol, dix devant ce qu'il bâtit. */
    private static Player flying(World world) {
        return new Player(world, .5, 9, -2);
    }

    @Test
    void uneLigneTraceeDeHautSeDresse() {
        flying(floor()).press(3.5, 1, 6.5).look(-3.5, 1, 6.5).flip().look(-3.5, 4.5, 6.5).is(-4, 1, 6, 3, 4, 6);
        // elle s'éloigne de lui, et se voit presque par la tranche
        flying(floor()).press(-5.5, 1, 6.5).look(-5.5, 1, 16.5).flip().look(-5.5, 4.5, 16.5).is(-6, 1, 6, -6, 4, 16);
        // exactement par la tranche : sa longueur ne bouge plus
        flying(floor()).press(.5, 1, 4.5).look(.5, 1, 14.5).flip().look(.5, 5.5, 14.5).is(0, 1, 4, 0, 5, 14);
    }

    @Test
    void leMurSuitLePlusLongCoteDUnRectangle() {
        flying(floor()).press(3.5, 1, 6.5).look(-5.5, 1, 9.5).flip().look(-5.5, 4.5, 6.5).is(-6, 1, 6, 3, 4, 6);
        flying(floor()).press(-5.5, 1, 6.5).look(-3.5, 1, 16.5).flip().look(-5.5, 3.5, 14.5).is(-6, 1, 6, -6, 3, 14);
    }

    @Test
    void laToucheVautAussiAvantDAvoirRienTrace() {
        flying(floor()).press(3.5, 1, 6.5).flip().look(-3.5, 4.5, 6.5).is(-4, 1, 6, 3, 4, 6);
    }

    @Test
    void aussitotPresseeElleTientSousSonViseur() {
        Player p = flying(floor()).press(3.5, 1, 6.5).look(-3.5, 1, 6.5).flip();
        p.zone.draw(p.eye, p.at, p.world);
        assertTrue(p.zone.upright());
        p.is(-4, 1, 6, 3, 1, 6);
    }

    @Test
    void presseeDeNouveauElleSeRecouche() {
        Player p = flying(floor()).press(3.5, 1, 6.5).look(-3.5, 1, 6.5).flip().look(-3.5, 4.5, 6.5).flip().look(-3.5, 1, 8.5);
        p.is(-4, 1, 6, 3, 1, 8);
        assertFalse(p.zone.upright());
        // au sol aussi, le mur que son regard vient de dresser se couche, et le reste même s'il regarde au loin
        p = new Player(field(), .5, 1, .5).press(-3.5, 1, 5.5).look(4.5, 4.5, 5.5);
        assertTrue(p.zone.upright());
        p.flip().look(4.5, 1, 9.5).is(-4, 1, 5, 4, 1, 9);
        p.look(4.5, 6, 20);
        assertFalse(p.zone.upright());
    }

    @Test
    void duHautDUnMurAEnleverElleDescend() {
        World world = floor().with(-6, 1, 8, 6, 4, 8);
        Player p = flying(world).mode(Place.IN).press(3.5, 5, 8.5).look(-3.5, 5, 8.5);
        p.is(-4, 4, 8, 3, 4, 8);
        p.flip().look(-3.5, 1.5, 8).is(-4, 1, 8, 3, 4, 8);
        // il regarde de nouveau le dessus : la rangée du haut seulement
        p.look(-3.5, 5, 8.5).is(-4, 4, 8, 3, 4, 8);
    }

    /** Un mur de sept blocs, haut de trois, cliqué par son bout : il s'allonge dans son plan, du rang cliqué à celui qu'il vise, d'où qu'il le voie. */
    @Test
    void duBoutDUnMurElleLeProlongeDebout() {
        for (World w : List.of(floor().with(0, 1, 8, 6, 3, 8), new World().with(0, 1, 8, 6, 3, 8))) {
            for (double[] from : new double[][] {{-3, 7, 0}, {-3, 12, 5}, {-8, 4, 3}, {-1, 5, 2}, {-3, 7, 17}}) {
                for (int[] rows : new int[][] {{1, 3}, {3, 1}, {3, 5}, {2, 2}, {1, 1}, {3, 3}}) {
                    for (int end : new int[] {-6, -2, -1}) {
                        Player p = new Player(w, from[0], from[1], from[2]).press(0, rows[0] + .5, 8.5).look(end + .5, rows[1] + .5, 8.5);
                        p.is(end, Math.min(rows[0], rows[1]), 8, -1, Math.max(rows[0], rows[1]), 8);
                    }
                }
            }
        }
    }

    @Test
    void auBoutDUnMurLeSolDevantLuiEstSonPied() {
        World w = floor().with(0, 1, 8, 6, 3, 8);
        new Player(w, -3, 7, 0).press(0, 3.5, 8.5).look(-5.5, 1, 8.4).is(-6, 1, 8, -1, 3, 8);
        new Player(w, -3, 7, 0).press(0, 3.5, 8.5).look(-5.5, 1, 7.4).is(-6, 1, 8, -1, 3, 8);
        // bien plus près de lui, ce n'est plus ce mur qu'il montre : un plancher à la hauteur du bloc cliqué
        Player p = new Player(w, -3, 7, 0).press(0, 3.5, 8.5).look(-5.5, 4, 3.5);
        p.is(-6, 3, 3, -1, 3, 8);
        assertFalse(p.zone.upright());
    }

    @Test
    void auBoutDUnMurSaToucheLeCouchePuisLeRedresse() {
        World w = floor().with(0, 1, 8, 6, 3, 8);
        // le long du sol d'abord : une rangée n'est pas encore un mur, sa touche la dresse
        Player p = new Player(w, -3, 7, 0).press(0, 1.5, 8.5).look(-5.5, 1, 8.5);
        assertFalse(p.zone.upright());
        p.flip().look(-5.5, 3.5, 8.5).is(-6, 1, 8, -1, 3, 8);
        p = new Player(w, -3, 7, 0).press(0, 1.5, 8.5).look(-5.5, 3.5, 8.5);
        assertTrue(p.zone.upright());
        p.flip().look(-5.5, 1, 5.5).is(-6, 1, 5, -1, 1, 8);
        p.flip().look(-5.5, 3.5, 8.5).is(-6, 1, 8, -1, 3, 8);
        // plus large que longue, elle se redresse quand même dans le plan de ce mur
        p = new Player(w, -3, 7, 0).press(0, 3.5, 8.5).look(-4.5, 4, 2.5);
        p.is(-5, 3, 2, -1, 3, 8);
        p.flip().look(-5.5, 1.5, 8.5).is(-6, 1, 8, -1, 3, 8);
    }

    @Test
    void auBoutDUnMurIlTourneLeCoin() {
        World w = floor().with(0, 1, 8, 6, 3, 8);
        new Player(w, -3, 7, 0).press(0, 3.5, 8.5).look(-.5, 1, 4.5).is(0, 1, 4, 0, 3, 7);
    }

    @Test
    void uneFenetreSeBoucheDepuisSonMontantVuDEnHaut() {
        World w = floor().with(-5, 1, 7, 5, 5, 7).without(-1, 2, 7, 1, 4, 7);
        new Player(w, .5, 6, 0).press(-1, 2.5, 7.4).look(2.0, 4.5, 7.4).is(-1, 2, 7, 1, 4, 7);
        new Player(w, .5, 6, 0).press(-1, 4.5, 7.4).look(2.0, 2.5, 7.4).is(-1, 2, 7, 1, 4, 7);
        // le rebord d'en bas
        new Player(w, .5, 6, 0).press(-1, 4.5, 7.4).look(1.5, 2, 7.2).is(-1, 2, 7, 1, 4, 7);
    }

    /** Debout sur le mur, il se penche à son bout et regarde devant lui : une rangée de plus sous ses pieds, pas un mur. */
    @Test
    void duHautDUnMurIlSAvanceAuDessusDuVide() {
        World w = floor().with(0, 1, 8, 6, 3, 8);
        for (double z : new double[] {8.3, 8.5, 8.7}) {
            new Player(w, -.25, 4, z).press(0, 3.5, 8.5).look(-6.5, 4, 8.5).is(-7, 3, 8, -1, 3, 8);
        }
    }

    /** Ni un pilier, ni une rangée posée au sol, ni l'angle d'une maison ne sont le bout d'un mur. */
    @Test
    void ceQuiNEstPasLeBoutDUnMurSeDessineCommeAvant() {
        World row = floor().with(0, 1, 8, 6, 1, 8);
        new Player(row, -3, 7, 0).press(0, 1.5, 8.5).look(-5.5, 1, 10.5).is(-6, 1, 8, -1, 1, 10);
        World house = floor().with(0, 1, 8, 6, 3, 8).with(0, 1, 8, 0, 3, 14);
        new Player(house, -3, 7, 0).press(0, 1.5, 8.5).look(-5.5, 1, 10.5).is(-6, 1, 8, -1, 1, 10);
        World pillar = floor().with(0, 1, 8, 0, 4, 8);
        new Player(pillar, -3, 7, 0).press(0, 1.5, 8.5).look(-5.5, 1, 10.5).is(-6, 1, 8, -1, 1, 10);
    }

    // ------------------------------------------------------------------ des sols

    @Test
    void uneCoucheSurUnSolPlein() {
        new Player(floor(), .5, 1, .5).press(-4.5, 1, 3.5).look(5.5, 1, 9.5).is(-5, 1, 3, 5, 1, 9);
        // il revient de l'autre côté du bloc cliqué
        new Player(floor(), .5, 1, .5).press(.5, 1, 5.5).look(6.5, 1, 12.5).look(-3.5, 1, 3.5).is(-4, 1, 3, 0, 1, 5);
    }

    @Test
    void uneRangeeEnTraversEtUneVersLAvant() {
        new Player(floor(), .5, 1, .5).press(-3.5, 1, 5.5).look(4.5, 1, 5.5).is(-4, 1, 5, 4, 1, 5);
        new Player(floor(), .5, 1, .5).press(.5, 1, 4.5).look(.5, 1, 14.5).is(0, 1, 4, 0, 1, 14);
    }

    @Test
    void enlevesOuRemplacesLesBlocsVisesSontDansLaZone() {
        new Player(floor(), .5, 1, .5).mode(Place.IN).press(-4.5, 1, 3.5).look(5.5, 1, 9.5).is(-5, 0, 3, 5, 0, 9);
        // au bord, la zone peut passer sur le vide : il n'y a rien à y enlever
        new Player(platform(), .5, 1, 2.5).mode(Place.IN).press(4.5, 1, 4.4).look(-3.5, 1, 6.5).is(-4, 0, 4, 4, 0, 6);
    }

    @Test
    void unePlateformeSAgranditDepuisSonBord() {
        Player p = new Player(platform(), .5, 1, 2.5).press(4.5, 1, 4.5).look(-3.5, 1, 9.5);
        p.is(-4, 0, 5, 4, 0, 9);
        assertTrue(p.zone.continues());
        assertEquals("9 × 5", p.zone.sizes(), "ses mesures sont celles de ce qui s'ajoute");
        new Player(platform(), .5, 1, 2.5).press(4.5, 1, 4.5).look(-3.5, 1, 29.5).is(-4, 0, 5, 4, 0, 29);
    }

    @Test
    void elleSAgranditDOuQuOnParte() {
        // du milieu, et du coin d'en face
        new Player(platform(), .5, 1, -2.5).press(.5, 1, 1.5).look(.5, 1, 10.5).is(0, 0, 5, 0, 0, 10);
        new Player(platform(), -3.5, 1, -3).press(-3.5, 1, -3.5).look(10.5, 1, 10.5).is(-4, 0, -4, 10, 0, 10);
        // une seule rangée de plus sur neuf : le coin visé est au-dessus du vide
        new Player(platform(), .5, 1, -3.4).press(-3.5, 1, -2.5).look(4.5, 1, 5.5).is(-4, 0, 5, 4, 0, 5);
        // le long du bord, ou vers l'intérieur : une couche par-dessus
        new Player(platform(), .5, 1, -2.5).press(-3.5, 1, 4.5).look(3.5, 1, 4.5).is(-4, 1, 4, 3, 1, 4);
    }

    @Test
    void unTrouSeBouche() {
        World w = floor().without(-1, 0, 5, 1, 0, 7);
        new Player(w, .5, 1, .5).press(1.5, 1, 4.5).look(-.5, 1, 8.5).is(-1, 0, 5, 1, 0, 8);
        // un cadre, d'un coin au coin opposé
        World frame = new World().with(0, 0, -4, 4, 0, 0).with(0, 0, 0, 0, 0, 18).with(-19, 0, 18, 0, 0, 18).with(-19, 0, 0, -19, 0, 18).with(-19, 0, 0, -1, 0, 0);
        new Player(frame, 1.5, 1, -.5).press(.5, 1, .5).look(-18.5, 1, 18.5).is(-19, 0, 1, -1, 0, 18);
        // un seul bloc manque sur trente, et il ne le regarde pas : une couche par-dessus
        World hole = floor().without(0, 0, 6, 0, 0, 6);
        new Player(hole, .5, 1, .5).press(-2.5, 1, 4.5).look(2.5, 1, 8.5).is(-3, 1, 4, 2, 1, 8);
    }

    @Test
    void unTapisNeDescendJamaisDansLeVide() {
        new Player(platform(), .5, 1, 2.5).mode(Place.ON).press(3.5, 1, 4.5).look(-3.5, 1, 9.5).is(-4, 1, 4, 3, 1, 9);
    }

    @Test
    void unBlocSeulDevientUneRangeeDansChaqueSens() {
        World w = floor().with(0, 1, 5, 0, 1, 5);
        for (int[] to : new int[][] {{6, 5, 1, 6, 5, 5}, {-6, 5, -6, -1, 5, 5}, {0, 11, 0, 0, 6, 11}}) {
            Player p = new Player(w, .5, 1, .5).press(.5, 2, 5.5).look(to[0] + .5, 2, to[1] + .5);
            assertTrue(p.zone.continues());
            p.is(to[2], 1, to[4], to[3], 1, to[5]);
        }
        // en biais, il est le coin du rectangle
        new Player(w, .5, 1, .5).press(.5, 2, 5.5).look(4.5, 2, 9.5).is(0, 1, 5, 4, 1, 9);
        // vu par le côté qui lui fait face, il s'allonge ou monte
        new Player(w, .5, 1, .5).press(.5, 1.5, 5).look(4.5, 1.5, 5).is(1, 1, 5, 4, 1, 5);
        new Player(w, .5, 1, .5).press(.5, 1.5, 5).look(.5, 4.5, 5).is(0, 2, 5, 0, 4, 5);
    }

    @Test
    void leRegardPasseAuBordSansRienTrembler() {
        // debout à 10 et 15 blocs du bord, un degré trop près : la rangée du bord est à trois blocs de là
        for (double[] s : new double[][] {{-5, 3.5}, {-10, 1.5}}) {
            new Player(new World().with(-12, 0, -12, 12, 0, 4), .5, 1, s[0]).press(.5, 1, s[1]).look(.5, 1, 12.5).is(0, 0, 5, 0, 0, 12);
        }
        // le vide n'a pas d'horizon : un peu au-dessus, il va encore au plus loin
        Player p = new Player(platform(), .5, 1, 2.5).press(.5, 1, 4.5).look(.5, 3.2, 14);
        assertEquals(32, p.zone.max[2]);
        assertEquals(WorkZone.Cut.FAR, p.zone.cut());
    }

    @Test
    void lePiedDUnMurArreteLeSol() {
        World room = floor().with(-5, 1, -5, 5, 5, -5).with(-5, 1, 5, 5, 5, 5).with(-5, 1, -5, -5, 5, 5).with(5, 1, -5, 5, 5, 5);
        new Player(room, -3, 1, -3).press(-1.5, 1, -1.5).look(4.9, 1.8, 5).is(-2, 1, -2, 4, 1, 4);
        new Player(room, -3, 1, -3).mode(Place.IN).press(-1.5, 1, -1.5).look(4.9, 1.8, 5).is(-2, 0, -2, 4, 0, 4);
        // plus haut sur ce mur : une cloison, au plus près de là où il regarde, jamais dehors
        Player p = new Player(room, -3, 1, -3).press(-1.5, 1, 1.5).look(4.9, 4.5, 3);
        assertTrue(p.zone.stands());
        assertTrue(p.zone.max[0] <= 4 && p.zone.max[2] <= 4 && p.zone.max[1] <= 4, Arrays.toString(p.zone.max));
    }

    @Test
    void unSolQuiMonteResteUnSol() {
        // une marche d'un bloc, puis une butte de deux : il en regarde le dessus
        World hill = floor().with(-14, 1, 8, 14, 1, 34).with(-14, 2, 12, 14, 2, 34);
        Player p = new Player(hill, .5, 3, .5).press(.5, 1, 4.5).look(3.5, 2, 9.5);
        assertFalse(p.zone.stands());
        assertEquals(1, p.zone.max[1]);
        p.look(3.5, 3, 14.5);
        assertFalse(p.zone.stands());
    }

    /** En volant quinze blocs plus haut, le sol regardé reste un sol, même plus loin qu'il ne porte. */
    @Test
    void vuDeHautUnSolResteUnSol() {
        Player p = new Player(floor(), .5, 14, .5).press(-4.5, 1, 6.5).look(5.5, 1, 20.5);
        p.is(-5, 1, 6, 5, 1, 20);
        p.look(5.5, 1, 34.5);
        assertFalse(p.zone.stands());
        assertEquals(1, p.zone.max[1]);
        assertEquals(WorkZone.Cut.FAR, p.zone.cut());
        assertTrue(p.zone.max[2] >= 24 && p.zone.max[2] <= 30, Arrays.toString(p.zone.max));
    }

    // ------------------------------------------------------------------ des murs dressés depuis un sol

    @Test
    void unMurVuDeFace() {
        new Player(floor(), .5, 1, .5).press(-3.5, 1, 5.5).look(4.5, 4.5, 5.5).is(-4, 1, 5, 4, 4, 5);
        // long, le joueur au milieu, très près
        new Player(floor(), .5, 1, 8.5).press(9.5, 1, 14.5).look(-7.5, 4.5, 14.5).is(-8, 1, 14, 9, 4, 14);
        new Player(floor(), .5, 1, .5).press(5.5, 1, 3.5).look(-4.5, 4.5, 3.5).is(-5, 1, 3, 5, 4, 3);
    }

    @Test
    void unMurBasOuLointain() {
        for (int far : new int[] {4, 6, 10, 15, 20}) {
            for (int high = 2; high <= 6; high++) {
                Player p = new Player(floor(), .5, 1, .5).press(4.5, 1, far + .5).look(-3.5, high + .5, far + .5);
                p.is(-4, 1, far, 4, high, far);
            }
        }
    }

    @Test
    void lesYeuxVontDAbordEnHautPuisSurLeCote() {
        for (int slow : new int[] {4, 12, 30}) {
            Player p = new Player(floor(), .5, 1, .5).press(-3.5, 1, 6.5).look(slow, -3.5, 4.5, 6.5);
            assertTrue(p.zone.stands());
            p.look(slow, 4.5, 4.5, 6.5).is(-4, 1, 6, 4, 4, 6);
        }
    }

    @Test
    void ilBaisseLesYeuxLeMurRapetissePuisSeRecouche() {
        Player p = new Player(floor(), .5, 1, .5).press(.5, 1, 6.5).look(3.5, 4.5, 6.5);
        p.is(0, 1, 6, 3, 4, 6);
        p.look(3.5, 2.6, 6.5).is(0, 1, 6, 3, 2, 6);
        p.look(2.5, 1, 3.5).is(0, 1, 3, 2, 1, 6);
    }

    @Test
    void enLevantLesYeuxLeSolNeFilePasJusquALHorizon() {
        Player p = new Player(floor(), .5, 1, .5).press(.5, 1, 6.5).look(3.5, 1, 6.5);
        p.is(0, 1, 6, 3, 1, 6);
        double[] eye = p.eye;
        for (double y = 1; y <= 5.5; y += 0.9) {
            p.zone.draw(eye, to(eye, 3.5, y, 6.5), p.world);
            assertTrue(p.zone.max[2] <= 7, "au plus un bloc de profondeur en chemin : " + Arrays.toString(p.zone.max));
        }
        for (int i = 0; i < 3; i++) p.zone.draw(eye, to(eye, 3.5, 5.5, 6.5), p.world);
        p.is(0, 1, 6, 3, 5, 6);
    }

    /** La base d'abord, en s'éloignant de lui ; puis il lève les yeux au bout : le mur est sur cette ligne, même vu presque par la tranche. */
    @Test
    void unSolPlusLoinQueSaPorteeResteUnSol() {
        World big = field();
        // le coin d'en face est à 45 blocs : elle va aussi loin qu'elle peut de ce côté, d'un coup d'œil comme d'un regard lent
        for (int ticks : new int[] {2, 4, 9, 25}) {
            Player p = new Player(big, .5, 1, .5).press(.5, 1, 3.5).look(ticks, 20.5, 1, 40.5);
            p.is(0, 1, 3, 13, 1, 27);
            assertEquals(Cut.FAR, p.zone.cut());
        }
        // pareil pour enlever ou remplacer ce sol, et pour un chemin tout droit
        new Player(big, .5, 1, .5).mode(Place.IN).press(.5, 1, 3.5).look(20.5, 1, 40.5).is(0, 0, 3, 13, 0, 27);
        new Player(big, .5, 1, .5).press(.5, 1, 3.5).look(.5, 1, 45.5).is(0, 1, 3, 0, 1, 30);
        // jusqu'au pied d'une maison, à 40 blocs
        new Player(field().with(-20, 1, 40, 20, 5, 40), .5, 1, .5).press(.5, 1, 3.5).look(10.5, 1.4, 40).is(0, 1, 3, 7, 1, 29);
    }

    @Test
    void auBoutDeLIleLeRegardQuiPasseAuDessusNeLaCouchePas() {
        // l'île finit à 40 blocs : il s'est arrêté sur un vrai rectangle, puis son regard passe juste au-dessus du bord
        Player p = new Player(new World().with(-60, 0, -10, 60, 0, 40), .5, 1, .5).press(.5, 1, 3.5).look(10.5, 1, 30.5);
        int[] before = p.zone.max.clone();
        p.look(10.5, 1.9, 60.5);
        assertEquals(1, p.zone.side(1), "elle reste couchée");
        assertTrue(p.zone.max[2] >= before[2] - 2, Arrays.toString(p.zone.max));
        // il lève vraiment les yeux : un mur
        p.look(10.5, 12, 30.5);
        assertTrue(p.zone.stands() && p.zone.side(1) > 2, p.zone.sizes());
    }

    @Test
    void surUnGrandTerrainLesMursBasSeDressentToujours() {
        World big = field();
        for (int d : new int[] {4, 6, 10, 15, 20}) {
            for (int h = 2; h <= 6; h++) {
                new Player(big, .5, 1, .5).press(4.5, 1, d + .5).look(3, -3.5, h + .5, d + .5).is(-4, 1, d, 4, h, d);
            }
        }
        // une ligne en travers, puis les yeux se lèvent un peu : le mur, même si le sol se voit derrière
        for (int d = 3; d <= 8; d++) {
            new Player(big, .5, 1, .5).press(-2.5, 1, d + .5).look(2.5, 1, d + .5).look(3, 2.5, 2.5, d + .5).is(-3, 1, d, 2, 2, d);
        }
    }

    @Test
    void leMurSeDresseSurLaLigneTracee() {
        new Player(floor(), .5, 1, .5).press(-3.5, 1, 2.5).look(-3.5, 1, 12.5).look(12, -3.5, 4.5, 12.5).is(-4, 1, 2, -4, 4, 12);
        new Player(floor(), .5, 1, .5).press(.5, 1, 4.5).look(.5, 1, 12.5).look(12, .5, 3.5, 12.5).is(0, 1, 4, 0, 3, 12);
        // d'un seul mouvement, il fait face au joueur
        new Player(floor(), .5, 1, .5).press(.5, 1, 4.5).look(30, 2.5, 3.5, 4.5).is(0, 1, 4, 2, 3, 4);
    }

    @Test
    void uneCloisonDevantUnMurPlusLoin() {
        // il regarde le mur du fond, mais bâtit à quatre blocs : son coin est toujours sous le viseur
        World w = floor().with(-14, 1, 12, 14, 8, 12);
        new Player(w, .5, 1, .5).press(-2.5, 1, 4.5).look(3.5, 3.5, 4.5).is(-3, 1, 4, 3, 3, 4);
        // au pied du mur : un parement contre lui
        new Player(w, .5, 1, .5).press(-2.5, 1, 11.5).look(3.5, 5.5, 12).is(-3, 1, 11, 3, 5, 11);
    }

    @Test
    void unMurACoteDUnBlocPartDuMemeSol() {
        World w = floor().with(0, 1, 8, 0, 1, 8);
        new Player(w, .5, 1, .5).press(.5, 2, 8.5).look(4.5, 5.5, 8.5).is(0, 1, 8, 4, 5, 8);
        // au milieu d'un sol, il se dresse dessus
        new Player(floor(), .5, 1, .5).press(.5, 1, 8.5).look(4.5, 5.5, 8.5).is(0, 1, 8, 4, 5, 8);
        // pour enlever, il va du sol cliqué vers le haut
        new Player(floor(), .5, 1, .5).mode(Place.IN).press(.5, 1, 8.5).look(4.5, 5.5, 8.5).is(0, 1, 8, 4, 5, 8);
    }

    @Test
    void auPlafondLeMurDescend() {
        World w = new World().with(-10, 5, -10, 10, 5, 20);
        Player p = new Player(w, .5, 1, .5).press(.5, 5, 6.5);
        assertEquals(4, p.zone.max[1], "contre le plafond");
        p.look(2.5, -1.5, 6.5).is(0, -2, 6, 2, 4, 6);
        // au bord du plafond, il se prolonge
        new Player(new World().with(-2, 5, -2, 2, 5, 3), .5, 1, .5).press(.5, 5, 3.5).look(.5, 5, 7.5).is(0, 5, 4, 0, 5, 7);
    }

    // ------------------------------------------------------------------ depuis un mur

    @Test
    void uneEpaisseurContreUnMur() {
        World w = floor().with(-6, 1, 7, 6, 8, 7);
        new Player(w, .5, 1, .5).press(-2.5, 2.5, 7).look(3.5, 5.5, 7).is(-3, 2, 6, 3, 5, 6);
        new Player(w, .5, 1, .5).mode(Place.IN).press(-2.5, 1.5, 7).look(3.5, 3.5, 7).is(-3, 1, 7, 3, 3, 7);
        // le mur continue dessous : le regard le suit jusqu'au sol, et s'y arrête
        new Player(w, .5, 1, .5).press(.5, 3.5, 7).look(.5, 1, 5.5).is(0, 1, 6, 0, 3, 6);
    }

    @Test
    void unMurMonteDeNImporteLequelDeSesRangs() {
        World w = floor().with(-4, 1, 7, 4, 4, 7);
        new Player(w, .5, 1, .5).press(4.5, 4.5, 7).look(-3.5, 7.5, 7).is(-4, 5, 7, 4, 7, 7);
        new Player(w, .5, 1, .5).press(4.5, 1.5, 7).look(-3.5, 7.5, 7).is(-4, 5, 7, 4, 7, 7);
        // ou s'allonge
        new Player(w, .5, 1, .5).press(-3.5, 2.5, 7).look(7.5, 2.5, 7).is(5, 2, 7, 7, 2, 7);
        // une torche, elle, reste devant
        new Player(w, .5, 1, .5).mode(Place.ON).press(4.5, 4.5, 7).look(-3.5, 7.5, 7).is(-4, 4, 6, 4, 7, 6);
    }

    @Test
    void dUnCoteLaRangeeSortDeLaFace() {
        World w = floor().with(0, 1, 8, 0, 1, 8);
        Player p = new Player(w, .5, 1, .5).press(.5, 1.5, 8);
        // chaque longueur s'atteint, sans saut
        for (int d = 7; d >= 2; d--) {
            p.look(2, .5, 1, d + .5);
            p.is(0, 1, d, 0, 1, 7);
        }
        // il relève les yeux au-dessus du bloc : il monte
        p.look(.5, 4.5, 8).is(0, 2, 8, 0, 4, 8);
    }

    @Test
    void penchePardessusLeBordLaRangeePartDevant() {
        for (double at : new double[] {4.9, 5.25}) {
            double[] eye = {.5, 2.62, at};
            WorkZone z = new WorkZone(new UUID(0, 1), new int[] {0, 0, 4}, 2, 1, 5, false, true, Place.FILL, OPEN);
            for (int i = 0; i < 2; i++) z.draw(eye, to(eye, .5, 1, 11.5), platform());
            is(z, 0, 0, 5, 0, 0, 11);
            assertFalse(z.draw(eye, to(eye, .5, 6, 11.5), platform()), "au-dessus de l'horizon, elle l'attend");
        }
    }

    // ------------------------------------------------------------------ sortir d'un côté

    /** Deux poteaux de quatre blocs, à sept cases l'un de l'autre. */
    private static World posts() {
        return floor().with(-4, 1, 7, -4, 4, 7).with(4, 1, 7, 4, 4, 7);
    }

    @Test
    void unePoutreVaDUnPoteauALAutre() {
        new Player(posts(), .5, 1, .5).press(-3.0, 4.5, 7.5).look(4.0, 4.5, 7.5).is(-3, 4, 7, 3, 4, 7);
        // du bas de l'un au haut de l'autre : tout l'espace entre eux ; et l'inverse
        new Player(posts(), .5, 1, .5).press(-3.0, 1.5, 7.5).look(4.0, 4.5, 7.5).is(-3, 1, 7, 3, 4, 7);
        new Player(posts(), .5, 1, .5).press(-3.0, 4.5, 7.5).look(4.0, 1.5, 7.5).is(-3, 1, 7, 3, 4, 7);
        // depuis le sol, entre les poteaux
        new Player(posts(), .5, 1, .5).press(-2.5, 1, 7.5).look(4.0, 4.5, 7.5).is(-3, 1, 7, 3, 4, 7);
        // vers le milieu, au-dessus du vide : elle s'arrête sous le viseur
        new Player(posts(), .5, 1, .5).press(-3.0, 3.5, 7.5).look(1.5, 3.5, 7.5).is(-3, 3, 7, 1, 3, 7);
    }

    @Test
    void unePorteSeBoucheDUneTrancheALAutre() {
        World w = floor().with(-5, 1, 7, 5, 4, 7).without(-1, 1, 7, 1, 3, 7);
        for (int ticks : new int[] {2, 5, 9, 20}) new Player(w, .5, 1, .5).press(-1.0, 1.5, 7.4).look(ticks, 2, 3.5, 7.4).is(-1, 1, 7, 1, 3, 7);
        new Player(w, .5, 1, .5).press(-.5, 1, 7.5).look(1.5, 3.5, 7.5).is(-1, 1, 7, 1, 3, 7);
    }

    @Test
    void unMurSAllongeParSonBout() {
        World w = floor().with(-5, 1, 7, 0, 4, 7);
        new Player(w, 4.5, 1, 1.5).press(1.0, 1.5, 7.5).look(5.5, 4.5, 7.5).is(1, 1, 7, 5, 4, 7);
        new Player(w, 4.5, 1, 1.5).press(1.0, 4.5, 7.5).look(5.5, 1, 7.5).is(1, 1, 7, 5, 4, 7);
        // le même geste avec une montagne derrière
        new Player(w.with(-14, 1, 20, 14, 12, 20), 4.5, 1, 1.5).press(1.0, 1.5, 7.5).look(5.5, 4.5, 7.5).is(1, 1, 7, 5, 4, 7);
    }

    /** Une pièce de 8 sur 5, des murs de quatre, ouverte au ciel. */
    private static World room() {
        return floor().with(-4, 1, 4, 5, 4, 10).without(-3, 1, 5, 4, 4, 9);
    }

    @Test
    void unPlafondDepuisLInterieur() {
        new Player(room(), .5, 1, 7.5).press(-3.0, 4.5, 5.5).look(5.0, 4.5, 9.5).is(-3, 4, 5, 4, 4, 9);
        new Player(room(), .5, 1, 7.5).press(4.5, 4.5, 10).look(-3.0, 4.5, 5.5).is(-3, 4, 5, 4, 4, 9);
        // une rangée trop bas au bout : c'est encore un plafond
        new Player(room(), .5, 1, 7.5).press(-3.0, 4.5, 5.5).look(5.0, 3.6, 9.5).is(-3, 4, 5, 4, 4, 9);
        // et le sol, du pied d'un mur au pied de l'autre
        new Player(room(), .5, 1, 7.5).press(-3.0, 1.5, 5.5).look(5.0, 1.5, 9.5).is(-3, 1, 5, 4, 1, 9);
    }

    @Test
    void contreUnMurElleYResteMemeAuCoin() {
        World w = floor().with(-5, 1, 7, 5, 5, 7).with(5, 1, -2, 5, 5, 7);
        new Player(w, .5, 1, .5).press(-3.5, 1.5, 7).look(3.5, 4.5, 7).is(-4, 1, 6, 3, 4, 6);
        // le regard dépasse un peu le coin, sur le mur d'à côté
        new Player(w, .5, 1, .5).press(-3.5, 1.5, 7).look(5.0, 4.5, 5.5).is(-4, 1, 6, 4, 4, 6);
        new Player(w, .5, 1, .5).press(-3.5, 2.5, 7).look(5.0, 2.5, 5.6).is(-4, 2, 6, 4, 2, 6);
    }

    @Test
    void enleverUnMurVuParSonBoutOuUnSolParSaTranche() {
        World w = floor().with(-5, 1, 7, 0, 4, 7);
        new Player(w, 3.5, 1, 2.5).mode(Place.IN).press(1.0, 1.5, 7.5).look(-4.5, 3.5, 7).is(-5, 1, 7, 0, 3, 7);
        new Player(w, 3.5, 1, 2.5).mode(Place.IN).press(-.5, 1.5, 7).look(-4.5, 3.5, 7).is(-5, 1, 7, -1, 3, 7);
    }

    /** Le mur du fond est fait : ceux des côtés le rejoignent, du pied près du joueur au haut de ce mur. */
    @Test
    void unMurQuiSEloigneRejointCeluiQuIlVise() {
        World back = floor().with(-4, 1, 10, 5, 4, 10);
        for (double[] at : new double[][] {{.5, .5}, {.5, -2.5}, {3.5, .5}}) {
            new Player(back, at[0], 1, at[1]).press(-3.5, 1, 4.5).look(-3.5, 4.5, 10).is(-4, 1, 4, -4, 4, 9);
        }
        new Player(floor().with(-8, 1, 16, 8, 4, 16), 3.5, 1, -1.5).press(-.5, 1, .5).look(-.5, 4.5, 16).is(-1, 1, 0, -1, 4, 15);
        // en longeant d'abord son pied
        new Player(back, .5, 1, .5).press(-3.5, 1, 4.5).look(-3.5, 1, 9.5).look(-3.5, 4.5, 9.8).is(-4, 1, 4, -4, 4, 9);
        // un pilier juste devant lui, dans l'axe d'un mur plus haut au loin
        new Player(floor().with(-8, 1, 16, 8, 9, 16), .5, 1, .5).press(.5, 1, 6.5).look(.5, 4.5, 6.5).is(0, 1, 6, 0, 4, 6);
        // une tour sans rien derrière
        new Player(floor(), .5, 1, .5).press(.5, 1, 6.5).look(.5, 7.5, 6.5).is(0, 1, 6, 0, 7, 6);
    }

    /** Penché au bord d'une plateforme, il a cliqué son côté : un pont, que le terrain soit loin dessous ou absent. */
    @Test
    void unPontPasseAuDessusDuTerrain() {
        for (int below : new int[] {-3, -8, -12, -60}) {
            World w = platform().with(-14, below, 5, 14, below, 34);
            double[] eye = {.5, 2.62, 5.25};
            for (double[] to : new double[][] {{.5, 1, 9.5}, {3.5, 1, 11.5}, {-2.5, 1, 7.5}}) {
                WorkZone z = new WorkZone(new UUID(0, 1), new int[] {0, 0, 4}, 2, 1, 5, false, true, Place.FILL, OPEN);
                for (int i = 0; i < 3; i++) z.draw(eye, to(eye, to), w);
                is(z, (int) Math.min(0, Math.floor(to[0])), 0, 5, (int) Math.max(0, Math.floor(to[0])), 0, (int) to[2]);
            }
        }
        // d'une île à l'autre, à la même hauteur : du côté de l'une au dessus de l'autre, et l'inverse
        World two = platform().with(-4, 0, 13, 4, 0, 18);
        new Player(two, .5, 1, .5).press(.5, .5, 13).look(.5, 1, 4.5).is(0, 0, 4, 0, 0, 12);
        new Player(two, .5, 1, 2.5).press(.5, 1, 4.5).look(.5, .5, 13).is(0, 0, 5, 0, 0, 12);
    }

    // ------------------------------------------------------------------ ce qui la borne

    @Test
    void elleNeSortNiDeLIleNiDuMonde() {
        Player p = new Player(floor(), .5, 1, .5).limits(new Limits(128, 16384, 30, -64, 319, new int[] {-2, -2, 4, 9})).press(.5, 1, 5.5).look(12.5, 1, 14.5);
        p.is(0, 1, 5, 4, 1, 9);
        assertEquals(WorkZone.Cut.ISLAND, p.zone.cut());
        p.look(3.5, 1, 7.5);
        assertNull(p.zone.cut());
        new Player(floor(), .5, 1, .5).limits(new Limits(5, 16384, 30, -64, 319, null)).press(.5, 1, 5.5).look(12.5, 1, 14.5).is(0, 1, 5, 4, 1, 9);
        new Player(floor(), .5, 1, .5).limits(new Limits(128, 16384, 30, -64, 3, null)).press(.5, 1, 5.5).look(2.5, 9.5, 5.5).is(0, 1, 5, 2, 3, 5);
    }

    @Test
    void lesDeuxCoinsSontEnFace() {
        WorkZone z = new Player(floor(), .5, 1, .5).press(.5, 1, 5.5).look(-3.5, 1, 9.5).zone;
        assertArrayEquals(new int[] {0, 1, 5}, z.first());
        assertArrayEquals(new int[] {-4, 1, 9}, z.last());
    }

    @Test
    void leDessusDUneDalleEstUnDemiBlocPlusBas() {
        double[] eye = {.5, 2.62, .5};
        WorkZone z = new WorkZone(new UUID(0, 1), new int[] {0, 0, 4}, 1, 1, 0.5, false, false, Place.IN, OPEN);
        World ground = new World();
        for (int i = 0; i < 3; i++) z.draw(eye, to(eye, 3.5, .5, 9.5), ground);
        is(z, 0, 0, 4, 3, 0, 9);
    }

    /** La même dalle sur une dalle : elle la complète, ou prolonge le sol de dalles au-dessus du vide ; un mur part de la dalle elle-même. */
    @Test
    void uneDalleCompleteOuProlonge() {
        Player p = new Player(platform(), .5, 1, 2.5).mode(Place.ADD).press(-2.5, 1, 3.5).look(2.5, 1, 4.5);
        p.is(-3, 0, 3, 2, 0, 4);
        assertFalse(p.zone.continues());
        p = new Player(platform(), .5, 1, 2.5).mode(Place.ADD).press(4.5, 1, 4.5).look(-3.5, 1, 9.5);
        p.is(-4, 0, 5, 4, 0, 9);
        assertTrue(p.zone.continues());
        new Player(floor(), .5, 1, .5).mode(Place.ADD).press(-3.5, 1, 5.5).look(4.5, 4.5, 5.5).is(-4, 0, 5, 4, 4, 5);
    }

    @Test
    void lesFleursAEnleverSontDevantLeSol() {
        double[] eye = {.5, 2.62, .5};
        WorkZone z = new WorkZone(new UUID(0, 1), new int[] {3, 1, 4}, 1, 1, 1, true, false, Place.IN, OPEN);
        for (int i = 0; i < 3; i++) z.draw(eye, to(eye, -3.5, 1, 9.5), floor());
        is(z, -4, 1, 4, 3, 1, 9);
    }

    // ------------------------------------------------------------------ l'étirer

    @Test
    void leBordDUnePlateformeSeTireDansSonPlan() {
        Player p = new Player(platform(), .5, 1, 2.5).press(4.5, 1, 4.5).look(-3.5, 1, 14.5);
        p.is(-4, 0, 5, 4, 0, 14);
        Grip g = p.pull(new double[] {.5, 1, 14.5}, new double[] {.5, 1, 16.5});
        assertEquals(new Grip(2, 0, 1), g, "le dessus, près de son bout");
        p.is(-4, 0, 5, 4, 0, 16);
        // rentré de trois rangs, puis son côté gauche, puis un coin
        p.pull(new double[] {.5, 1, 16.5}, new double[] {.5, 1, 13.5});
        p.is(-4, 0, 5, 4, 0, 13);
        p.pull(new double[] {-3.5, 1, 9.5}, new double[] {-6.5, 1, 9.5});
        p.is(-7, 0, 5, 4, 0, 13);
        assertEquals(new Grip(2, 1, 1), p.pull(new double[] {4.5, 1, 13.5}, new double[] {6.5, 1, 11.5}));
        p.is(-7, 0, 5, 6, 0, 11);
    }

    @Test
    void leBordPrisEnDedansNeRentrePasToutSeul() {
        Player p = new Player(platform(), .5, 1, 2.5).press(4.5, 1, 4.5).look(-3.5, 1, 11.5);
        p.is(-4, 0, 5, 4, 0, 11);
        // pris un rang avant le bord
        p.pull(new double[] {.5, 1, 10.8}, new double[] {.5, 1, 11.4});
        p.is(-4, 0, 5, 4, 0, 11);
        p.pull(new double[] {.5, 1, 10.8}, new double[] {.5, 1, 9.5});
        p.is(-4, 0, 5, 4, 0, 10);
    }

    @Test
    void auDessusDuVideLeBordSePrendUnPeuACote() {
        Player p = new Player(platform(), .5, 1, 2.5).press(4.5, 1, 4.5).look(-3.5, 1, 9.5);
        double[] eye = p.eye;
        assertEquals(new Grip(2, 0, 1), p.zone.grip(eye, to(eye, .5, 1, 11), Double.POSITIVE_INFINITY));
        assertNull(p.zone.grip(eye, to(eye, .5, 1, 15), Double.POSITIVE_INFINITY));
        // sur du plein, un demi-bloc : plus loin, il commence autre chose
        Player q = new Player(floor(), .5, 1, .5).press(-3.5, 1, 5.5).look(3.5, 1, 8.5);
        assertNotNull(q.zone.grip(q.eye, to(q.eye, 4.3, 2, 7.5), 7.5));
        assertNull(q.zone.grip(q.eye, to(q.eye, 7.5, 1, 7.5), dist(q.eye, 7.5, 1, 7.5)));
    }

    @Test
    void sesTouchesPoussentCeQuIlTient() {
        // neuf sur neuf, sur un sol, tenue par son coin du fond à droite
        Player p = new Player(floor(), .5, 1, .5).press(-3.5, 1, 5.5).look(4.5, 1, 13.5);
        p.is(-4, 1, 5, 4, 1, 13);
        double[] look = to(p.eye, 4.5, 1, 13.5);
        p.zone.take(new Grip(2, 1, 1), p.eye, look);
        assertEquals(1, p.zone.pulls(0));
        assertEquals(0, p.zone.pulls(1), "sa hauteur n'est pas ce qu'il tient");
        assertEquals(1, p.zone.pulls(2));
        assertTrue(p.zone.nudge(0, 1));
        assertTrue(p.zone.nudge(2, -1));
        assertFalse(p.zone.nudge(1, 1));
        p.is(-4, 1, 5, 5, 1, 12);
        // poussé au-delà du bord d'en face, il passe de l'autre côté, sans sauter de case
        for (int i = 0; i < 11; i++) assertTrue(p.zone.nudge(0, -1));
        p.is(-6, 1, 5, -4, 1, 12);
        p.zone.drop();
        // par le milieu du dessus, elle monte et redescend
        p.zone.take(new Grip(2, 0, 0), p.eye, look);
        assertEquals(1, p.zone.pulls(1));
        assertTrue(p.zone.nudge(1, 1));
        assertTrue(p.zone.nudge(1, 1));
        p.is(-6, 1, 5, -4, 3, 12);
        assertEquals(3.5, p.zone.corner()[1], "son étiquette suit le côté qu'il pousse");
        assertTrue(p.zone.nudge(1, -1));
        p.is(-6, 1, 5, -4, 2, 12);
        p.zone.drop();
    }

    private static double dist(double[] a, double... b) {
        return Math.sqrt(Math.pow(a[0] - b[0], 2) + Math.pow(a[1] - b[1], 2) + Math.pow(a[2] - b[2], 2));
    }

    @Test
    void leHautDUnMurEtLeBoutDUneRangee() {
        Player p = new Player(floor(), .5, 1, .5).press(-3.5, 1, 5.5).look(4.5, 4.5, 5.5);
        p.pull(new double[] {.5, 4.5, 5}, new double[] {.5, 6.5, 5});
        p.is(-4, 1, 5, 4, 6, 5);
        Player q = new Player(floor(), .5, 1, .5).press(-3.5, 1, 5.5).look(1.5, 1, 5.5);
        q.is(-4, 1, 5, 1, 1, 5);
        q.pull(new double[] {1.5, 1.4, 5}, new double[] {4.5, 1.4, 5});
        q.is(-4, 1, 5, 4, 1, 5);
        // passé de l'autre côté de son premier bloc, elle part de ce côté
        q.pull(new double[] {4.5, 1.4, 5}, new double[] {-6.5, 1.4, 5});
        q.is(-7, 1, 5, -4, 1, 5);
    }

    /** Une couche posée sur le sol : le regard suit le sol au-delà de son bord, à travers elle, comme quand il l'a dessinée. */
    @Test
    void leBordDUneCouchePoseeParTerre() {
        for (double far : new double[] {9.5, 7.5}) {
            Player p = new Player(floor(), .5, 1, .5).press(-3.5, 1, 4.5).look(4.5, 1, far);
            p.pull(new double[] {.5, 2, far + .4}, new double[] {.5, 1, far + 3});
            p.is(-4, 1, 4, 4, 1, (int) far + 3);
        }
        // relâché trop tôt : il reprend au même endroit et continue
        Player p = new Player(floor(), .5, 1, .5).press(-3.5, 1, 4.5).look(4.5, 1, 9.5);
        assertEquals(new Grip(3, 1, 1), p.pull(new double[] {4.5, 1, 9.5}, new double[] {4.5, 1, 12.5}));
        p.is(-4, 1, 4, 4, 1, 12);
        p = new Player(floor(), .5, 1, .5).press(-3.5, 1, 4.5).look(3.5, 1, 7.5);
        p.pull(new double[] {3.5, 1, 7.5}, new double[] {5.5, 1, 9.5});
        p.is(-4, 1, 4, 5, 1, 9);
    }

    /** Un tas de terre vu de face : lever les yeux enfonce la zone, jusqu'où il y a quelque chose à enlever. */
    @Test
    void leverLesYeuxCreuse() {
        World w = floor().with(-4, 1, 4, 4, 3, 9);
        Player p = new Player(w, .5, 1, .5).mode(Place.IN).press(-3.5, 1.5, 4).look(4.5, 3.5, 4);
        p.is(-4, 1, 4, 4, 3, 4);
        p.pull(new double[] {.5, 2.5, 4}, new double[] {.5, 3, 4});
        assertTrue(p.zone.max[2] > 4 && p.zone.max[2] < 9, Arrays.toString(p.zone.max));
        p.pull(new double[] {.5, 2.5, 4}, new double[] {.5, 8, 4});
        p.is(-4, 1, 4, 4, 3, 9);
    }

    /** La façade d'une maison, prise de face : il en fait le tour ou la survole sans lâcher, et montre le fond. */
    @Test
    void ilContourneLaMaison() {
        World w = floor().with(0, 1, 8, 4, 4, 12);
        double[] face = {2.5, 3, 8};
        double[][] places = {{11, 2.62, 10.5}, {-6, 2.62, 9}, {2.5, 11, 9.5}, {8, 9, 15}, {2.5, 2.62, 19}, {7, 2.62, 18}};
        double[][] ends = {{5, 2.5, 12.9}, {0, 2.5, 12.9}, {2.5, 5, 12.9}, {5, 5, 12.9}, {2.5, 2, 13}, {5, 2.62, 13}};
        for (int i = 0; i < places.length; i++) {
            Player p = new Player(w, 2.5, 1, .5).mode(Place.IN).press(.5, 1.5, 8).look(4.5, 4.5, 8);
            p.is(0, 1, 8, 4, 4, 8);
            p.walk(face, places[i], ends[i]).is(0, 1, 8, 4, 4, 12);
            assertEquals(4, p.lit, "le fond s'allume");
        }
        // à mi-chemin, elle s'arrête où il regarde ; de face, il n'a rien demandé
        Player half = new Player(w, 2.5, 1, .5).mode(Place.IN).press(.5, 1.5, 8).look(4.5, 4.5, 8);
        half.walk(face, new double[] {11, 2.62, 10.5}, new double[] {5, 2.5, 10.9}).is(0, 1, 8, 4, 4, 10);
        Player still = new Player(w, 2.5, 1, .5).mode(Place.IN).press(.5, 1.5, 8).look(4.5, 4.5, 8);
        still.walk(face, new double[] {6.5, 2.62, 3}, face).is(0, 1, 8, 4, 4, 8);
        assertEquals(5, still.lit, "la façade s'allume");
        // dans sa zone, il en tire le côté d'en face : rien ne saute quand il le prend, puis il montre le sol où il doit venir
        Player in = new Player(floor(), .5, 1, .5).press(-4.5, 1, 3.5).look(5.5, 1, 11.5);
        in.pull(new double[] {.5, 1, 7.5}, new double[] {.5, 5.2, 7.5});
        in.eye[2] = 5.5;
        in.pull(new double[] {.5, 2.5, 12}, new double[] {.5, 2.5, 12});
        in.is(-5, 1, 3, 5, 4, 11);
        in.pull(new double[] {.5, 2.5, 12}, new double[] {.5, 1, 15.5});
        in.is(-5, 1, 3, 5, 4, 15);
    }

    @Test
    void uneTourMonteJusquAuCiel() {
        // une base de 17 sur 16 ; il la tient par le milieu et lève les yeux, puis reprend son bord du haut et regarde plus haut encore
        Player p = new Player(field(), .5, 1, .5).press(-7.5, 1, 4.5).look(8.5, 1, 19.5);
        p.is(-8, 1, 4, 8, 1, 19);
        assertTrue(p.pull(new double[] {.5, 1, 12.5}, new double[] {.5, 22, 12.5}).middle());
        assertTrue(Math.abs(p.zone.side(1) - 21) <= 1, p.zone.sizes());
        p.pull(new double[] {.5, p.zone.max[1] + 0.6, 4}, new double[] {.5, 100.5, 4});
        p.is(-8, 1, 4, 8, 100, 19);
        // tenue par le milieu, droit vers le ciel : jusqu'en haut du monde
        p = new Player(field(), .5, 1, .5).press(-7.5, 1, 4.5).look(8.5, 1, 19.5);
        sky(p, 1);
        assertEquals(319, p.zone.max[1]);
        assertEquals(1, p.zone.min[1]);
        // enlever : sous ses pieds, jusqu'au fond
        Player q = new Player(field(), .5, 1, .5).mode(Place.IN).press(-7.5, 1, 4.5).look(8.5, 1, 19.5);
        sky(q, -1);
        assertEquals(-64, q.zone.min[1]);
        assertEquals(0, q.zone.max[1]);
        // le bord du haut d'un mur bien en face monte aussi, au-delà de la portée
        Player r = new Player(field(), .5, 1, .5).press(4.5, 1, 9.5).look(3, -3.5, 4.5, 9.5);
        r.is(-4, 1, 9, 4, 4, 9);
        r.pull(new double[] {.5, 4.8, 9.5}, new double[] {.5, 60.5, 9.5});
        r.is(-4, 1, 9, 4, 60, 9);
    }

    /** Il tient le milieu de sa zone, puis regarde droit au-dessus de lui (1) ou sous ses pieds (-1). */
    private static void sky(Player p, int way) {
        double[] look = to(p.eye, .5, 1, 12.5);
        Grip g = p.zone.grip(p.eye, look, Double.POSITIVE_INFINITY);
        assertTrue(g != null && g.middle() && g.face() == 2, String.valueOf(g));
        p.zone.take(g, p.eye, look);
        for (int i = 1; i <= 12; i++) {
            double a = Math.asin(look[1]) + (way * Math.toRadians(89) - Math.asin(look[1])) * i / 12;
            p.zone.pull(p.eye, new double[] {0, Math.sin(a), Math.cos(a)}, p.world);
        }
        p.zone.drop();
    }

    @Test
    void uneZoneNeDepasseNiSaTailleNiSonNombreDeCases() {
        Limits small = new Limits(400, 1000, 30, -64, 319, null);
        // 40 sur 29 feraient 1 160 cases : le côté le plus long s'arrête avant
        Player p = new Player(field(), .5, 1, .5).limits(small).press(.5, 1, 1.5).look(24.5, 1, 14.5);
        assertTrue(p.zone.cells() <= 1000, p.zone.sizes());
        Player q = new Player(field(), .5, 1, .5).limits(small).press(-4.5, 1, 4.5).look(5.5, 1, 13.5);
        q.is(-5, 1, 4, 5, 1, 13);
        q.zone.take(new Grip(2, 0, 0), q.eye, to(q.eye, .5, 2, 9.5));
        q.zone.pull(q.eye, to(q.eye, .5, 60, 9.5), q.world);
        assertEquals(9, q.zone.side(1));
        assertEquals(Cut.FULL, q.zone.cut());
    }

    @Test
    void auMilieuCEstLEpaisseur() {
        Player p = new Player(floor(), .5, 1, .5).press(-4.5, 1, 3.5).look(5.5, 1, 11.5);
        p.is(-5, 1, 3, 5, 1, 11);
        assertTrue(p.pull(new double[] {.5, 1, 7.5}, new double[] {.5, 5.2, 7.5}).middle());
        p.is(-5, 1, 3, 5, 4, 11);
        // un mur de face vient où le joueur montre le sol
        Player q = new Player(floor(), .5, 1, .5).press(-3.5, 1, 9.5).look(4.5, 6.5, 9.5);
        assertTrue(q.pull(new double[] {.5, 3, 9}, new double[] {.5, 1, 6}).middle());
        q.is(-4, 1, 6, 4, 6, 9);
    }

    /** Un cube de 5 : le côté qu'il vise est celui qui bouge, jusqu'à ses bords. Seul un côté qu'il ne voit pas se prend par le bord d'un autre. */
    @Test
    void surUnVolumeLeCoteVise() {
        Player p = new Player(floor(), .5, 1, .5).press(-1.5, 1, 6.5).look(3.5, 1, 10.5);
        p.is(-2, 1, 6, 3, 1, 10);
        assertTrue(p.pull(new double[] {.5, 1, 8.5}, new double[] {.5, 6.2, 8.5}).middle());
        int top = p.zone.max[1];
        assertTrue(top >= 4, p.zone.sizes());
        // de face, son œil sous le haut : ni le dessus ni les flancs ne se voient, leurs bords les tirent
        assertEquals(1 << 5, seen(p, .5, 3, 6));
        assertEquals(1 << 2, seen(p, .5, top + .7, 6));
        assertEquals(1, seen(p, 3.8, 3, 6));
        assertEquals(1 << 1, seen(p, -1.8, 3, 6));
        assertEquals(1 << 2 | 1, seen(p, 3.8, top + .7, 6));
        // un peu sous ses yeux, c'est encore la face ; son pied, tout en bas
        assertEquals(1 << 5, seen(p, .5, 1.7, 6));
        assertEquals(1 << 3, seen(p, .5, 1.3, 6));
        // d'un coin, le flanc gauche se voit : son bord devient la face visée ; le droit reste caché
        p.eye[0] = -6.5;
        assertEquals(1 << 5, seen(p, -1.8, 3, 6));
        assertEquals(1 << 1, seen(p, -2, 3, 6.3));
        assertEquals(1, seen(p, 3.8, 3, 6));
        // d'en haut, le dessus se voit aussi
        p.eye[1] = top + 6;
        assertEquals(1 << 5, seen(p, .5, top + .7, 6));
        assertEquals(1 << 2, seen(p, .5, top + 1, 6.4));
        assertEquals(1, seen(p, 3.8, top + 1, 8.5));
        // dedans, il les voit tous
        p.eye[0] = .5;
        p.eye[1] = 2.62;
        p.eye[2] = 8.5;
        assertEquals(1 << 4, seen(p, 3.6, 2.62, 11));
    }

    /** Les faces qui bougeraient s'il tirait en visant ce point, un bit chacune. */
    private static int seen(Player p, double... at) {
        Grip g = p.zone.grip(p.eye, to(p.eye, at), Double.POSITIVE_INFINITY);
        assertNotNull(g, "il ne la prend pas");
        return g.moves();
    }

    @Test
    void uneZonePlateGardeSesBords() {
        Player p = new Player(floor(), .5, 1, .5).press(-4.5, 1, 3.5).look(5.5, 1, 11.5);
        p.is(-5, 1, 3, 5, 1, 11);
        assertEquals(1 << 2, seen(p, .5, 1, 7.5));
        assertEquals(1 << 4, seen(p, .5, 1, 11.6));
        assertEquals(1 | 1 << 4, seen(p, 5.6, 1, 11.6));
        assertEquals(1 << 1, seen(p, -4.6, 1, 7.5));
    }

    // ------------------------------------------------------------------ n'importe quoi

    /** Quoi qu'il regarde, dans n'importe quel décor, la zone reste dans ses bornes, et son coin ne se trouve jamais derrière un mur. */
    @Test
    void auHasard() {
        Random h = new Random(20261226);
        for (int n = 0; n < 4000; n++) {
            World w = new World();
            for (int k = h.nextInt(6); k >= 0; k--) {
                int x = h.nextInt(30) - 15, y = 50 + h.nextInt(30), z = h.nextInt(30) - 15;
                w.with(x, y, z, x + h.nextInt(12), y + h.nextInt(6), z + h.nextInt(12));
            }
            int axis = h.nextInt(3), sign = h.nextBoolean() ? 1 : -1;
            int[] area = {-20 - h.nextInt(20), -20 - h.nextInt(20), 20 + h.nextInt(20), 20 + h.nextInt(20)};
            Limits l = new Limits(1 + h.nextInt(64), 1 + h.nextInt(20000), 5 + h.nextInt(40), 40, 100, h.nextInt(4) == 0 ? null : area);
            int[] at = {h.nextInt(31) - 15, 50 + h.nextInt(40), h.nextInt(31) - 15};
            WorkZone z = new WorkZone(new UUID(0, 1), at.clone(), axis, sign, at[axis] + (sign > 0 ? 1 : 0), h.nextInt(5) == 0, axis != 1 && h.nextBoolean(), Place.values()[h.nextInt(4)], l);
            double[] eye = {at[0] + h.nextGaussian() * 8, at[1] + h.nextGaussian() * 5, at[2] + h.nextGaussian() * 8};
            double[] look = to(new double[3], h.nextGaussian(), h.nextGaussian(), h.nextGaussian());
            for (int k = 0; k < 40; k++) {
                if (h.nextInt(4) == 0) look = to(new double[3], h.nextGaussian(), h.nextGaussian(), h.nextGaussian());
                else look = to(new double[3], look[0] + h.nextGaussian() * .2, look[1] + h.nextGaussian() * .2, look[2] + h.nextGaussian() * .2);
                if (h.nextInt(12) == 0) look = new double[] {0, h.nextBoolean() ? 1 : -1, 0};
                if (h.nextInt(8) == 0) z.flip();
                for (int r = 0; r < 1 + h.nextInt(4); r++) z.draw(eye, look, w);
                bounds(z, l, at);
            }
            for (int k = 0; k < 6; k++) {
                look = to(new double[3], h.nextGaussian(), h.nextGaussian(), h.nextGaussian());
                Grip g = z.grip(eye, look, 1000);
                if (g == null) g = new Grip(h.nextInt(6), h.nextInt(3) - 1, h.nextInt(3) - 1);
                z.take(g, eye, look);
                for (int r = 0; r < 10; r++) {
                    z.pull(eye, to(new double[3], look[0] + h.nextGaussian() * 0.4, look[1] + h.nextGaussian() * 0.4, look[2] + h.nextGaussian() * 0.4), w);
                    bounds(z, l, at);
                    // un bord reste sur sa face ; une face poussée vers le fond devient celle du fond
                    assertEquals(g.middle() ? g.face() / 2 : g.face(), g.middle() ? z.holds().face() / 2 : z.holds().face());
                }
                z.drop();
            }
        }
    }

    private static void bounds(WorkZone z, Limits l, int[] at) {
        for (int i = 0; i < 3; i++) {
            assertTrue(z.min[i] <= z.max[i]);
            assertTrue(z.side(i) <= l.side() + 1, () -> "côté " + Arrays.toString(z.min) + Arrays.toString(z.max));
        }
        assertTrue(z.cells() <= Math.max(l.cells(), 65 * 65));
        assertTrue(z.min[1] >= 39 && z.max[1] <= 101);
        if (l.area() != null) {
            assertTrue(z.min[0] >= l.area()[0] - 1 && z.max[0] <= l.area()[2] + 1 && z.min[2] >= l.area()[1] - 1 && z.max[2] <= l.area()[3] + 1);
        }
    }
}

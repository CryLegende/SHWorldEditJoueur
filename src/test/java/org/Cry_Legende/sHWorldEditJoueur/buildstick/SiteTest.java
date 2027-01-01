package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.Cry_Legende.sHWorldEditJoueur.buildstick.Site.Left;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.Site.Order;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.StickSession.Mode;
import org.Cry_Legende.sHWorldEditJoueur.managers.Boxes;
import org.Cry_Legende.sHWorldEditJoueur.managers.Turn;
import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneEditor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Un chantier : la boîte de ce qu'il en reste, ce qui le remplace, et son fichier. */
class SiteTest {

    private static final UUID WORLD = new UUID(1, 2);

    private static Order order(int[] first, int[] last) {
        return new Order(WORLD, Mode.REMOVE, first, last, null, null, Turn.NONE);
    }

    private static int[] p(int x, int y, int z) {
        return new int[] {x, y, z};
    }

    private static Left left(boolean apart, int total, long... cells) {
        return Left.of(null, cells, new BitSet(), total, 0, apart, 0);
    }

    // ------------------------------------------------------------------ ce qu'il en reste

    @Test
    void saBoiteSuitCeQuiReste() {
        Site site = new Site(1, order(p(10, 5, 10), p(0, 0, 0)), 0);
        assertArrayEquals(p(0, 0, 0), site.min());
        assertArrayEquals(p(10, 5, 10), site.max());
        long[] cells = {ZoneEditor.pack(3, 2, 4), ZoneEditor.pack(5, 2, 9)};
        assertTrue(site.left(left(false, 2, cells)));
        assertArrayEquals(p(3, 2, 4), site.min());
        assertArrayEquals(p(5, 2, 9), site.max());
        assertTrue(site.target().has(3, 2, 4));
        assertFalse(site.target().has(4, 2, 4));
        // la même lecture : rien à remontrer
        assertFalse(site.left(left(false, 2, cells.clone())));
    }

    @Test
    void quelquUnQuiSEnVaSeVoit() {
        Site site = new Site(1, order(p(0, 0, 0), p(4, 0, 4)), 0);
        assertTrue(site.left(Left.of(null, new long[0], new BitSet(), 0, 0, false, 1)));
        // sa boîte est alors tout le chantier : il se vise encore
        assertTrue(site.target().has(2, 0, 2));
        assertFalse(site.left(Left.of(null, new long[0], new BitSet(), 0, 0, false, 1)));
        assertTrue(site.left(left(false, 1, ZoneEditor.pack(2, 0, 2))));
        assertArrayEquals(p(2, 0, 2), site.min());
        assertArrayEquals(p(2, 0, 2), site.max());
    }

    @Test
    void saFormeSeCalculeAPart() {
        Site site = new Site(1, order(p(10, 5, 10), p(0, 0, 0)), 0);
        Left now = left(false, 2, ZoneEditor.pack(3, 2, 4), ZoneEditor.pack(5, 2, 9));
        Site.Shape shape = site.shape(now);
        // tant qu'elle n'est pas prise, rien n'a bougé
        assertArrayEquals(p(0, 0, 0), site.min());
        site.left(now, shape);
        assertArrayEquals(p(3, 2, 4), site.min());
        assertArrayEquals(p(5, 2, 9), site.max());
        assertTrue(site.same(now));
    }

    @Test
    void ceQuOnNeConnaitPasEnEntierSeViseParSaBoite() {
        Site site = new Site(1, order(p(0, 0, 0), p(99, 9, 99)), 0);
        // les premières cases seulement, ou un bout trop loin pour se lire
        site.left(left(false, 100_000, ZoneEditor.pack(3, 2, 4)));
        assertTrue(site.target().has(80, 8, 80));
        site.left(left(true, 1, ZoneEditor.pack(3, 2, 4)));
        assertTrue(site.target().has(80, 8, 80));
        assertArrayEquals(p(99, 9, 99), site.max());
    }

    @Test
    void leResteDUneCopieDort() {
        Site site = new Site(1, Order.copy(WORLD, Boxes.full(3, 1, 3), Turn.NONE, p(0, 0, 0)), 0);
        Map<Material, Integer> all = Map.of(Material.RED_CARPET, 9), carpets = Map.of(Material.RED_CARPET, 4);
        assertFalse(site.sleeps(all), "il n'est pas encore lu");
        site.left(Left.remembered(9, all));
        assertFalse(site.sleeps(all), "rien n'en est posé : c'est un projet, il reste devant ses yeux");
        site.left(Left.remembered(4, carpets));
        assertTrue(site.sleeps(carpets), "il n'a aucun tapis");
        assertFalse(site.sleeps(Map.of(Material.RED_CARPET, 3)), "il en a un : il se réveille");
        assertFalse(site.sleeps(Map.of()));
        // endormi, il ne revient pas hanter celui qui casse ce qui en était posé
        assertFalse(site.broken());
        site.asleep = true;
        assertFalse(site.broken());
        site.left(Left.remembered(3, Map.of(Material.RED_CARPET, 3)));
        assertFalse(site.broken(), "quelqu'un en a posé un");
        site.left(Left.remembered(7, Map.of(Material.RED_CARPET, 4, Material.OAK_PLANKS, 3)));
        assertTrue(site.broken());
        site.asleep = false;
        assertFalse(site.broken());
        // une zone à remplir n'est jamais laissée de côté
        Site zone = new Site(2, order(p(0, 0, 0), p(2, 0, 2)), 0);
        zone.left(Left.remembered(4, carpets));
        assertFalse(zone.sleeps(carpets));
    }

    @Test
    void finiSeulementSiToutSeLit() {
        assertTrue(left(false, 0).nothing());
        assertFalse(left(true, 0).nothing());
        assertFalse(left(false, 1, 0).nothing());
        // quelqu'un se tient dans la dernière case : il y restera à faire
        assertFalse(Left.of(null, new long[0], new BitSet(), 0, 0, false, 1).nothing());
        // ce dont il se souvient n'est jamais fini : il se relit
        assertFalse(Left.remembered(0, Map.of()).nothing());
    }

    @Test
    void sesYeuxDedansOuDehors() {
        Site site = new Site(1, order(p(0, 0, 0), p(9, 9, 9)), 0);
        assertEquals(0, site.distance(new Location(null, 5, 5, 5)));
        assertEquals(10, site.distance(new Location(null, 20, 5, 5)), 1e-9);
        assertEquals(5, site.distance(new Location(null, 13, 14, 5)), 1e-9);
    }

    // ------------------------------------------------------------------ redessiner, ou en ajouter un

    private static boolean covers(int[] a, int[] b, int[] c, int[] d) {
        assertEquals(Order.covers(a, b, c, d), Order.covers(c, d, a, b));
        return Order.covers(a, b, c, d);
    }

    @Test
    void laMemeZoneMieuxPlaceeLaRemplace() {
        // décalée d'une case, ou plus grande, ou plus petite
        assertTrue(covers(p(0, 0, 0), p(4, 0, 4), p(1, 0, 0), p(5, 0, 4)));
        assertTrue(covers(p(0, 0, 0), p(4, 0, 4), p(0, 0, 0), p(20, 0, 20)));
        assertTrue(covers(p(0, 0, 0), p(9, 3, 0), p(2, 0, 0), p(4, 3, 0)));
    }

    @Test
    void lesPartiesDUneMaisonRestentToutesLa() {
        // deux murs qui partagent un angle, un sol et le mur posé sur son bord, deux rangées côte à côte, deux sols qui se touchent à peine
        assertFalse(covers(p(0, 0, 0), p(9, 3, 0), p(9, 0, 0), p(9, 3, 9)));
        assertFalse(covers(p(0, 0, 0), p(9, 0, 9), p(0, 0, 0), p(9, 3, 0)));
        assertFalse(covers(p(0, 0, 0), p(9, 0, 0), p(0, 0, 1), p(9, 0, 1)));
        assertFalse(covers(p(0, 0, 0), p(9, 0, 9), p(8, 0, 0), p(17, 0, 9)));
    }

    @Test
    void leMemeTravailAuMemeEndroitNEnFaitQuUn() {
        assertTrue(order(p(0, 0, 0), p(4, 0, 4)).same(order(p(4, 0, 4), p(0, 0, 0))));
        assertFalse(order(p(0, 0, 0), p(4, 0, 4)).same(order(p(0, 0, 0), p(4, 0, 5))));
        assertFalse(order(p(0, 0, 0), p(4, 0, 4)).same(new Order(new UUID(1, 3), Mode.REMOVE, p(0, 0, 0), p(4, 0, 4), null, null, Turn.NONE)));
    }

    // ------------------------------------------------------------------ son fichier

    private static DataInputStream in(byte[] file) {
        return new DataInputStream(new ByteArrayInputStream(file));
    }

    private static byte[] file(Order order, long touched, Left left) throws IOException {
        Site site = new Site(7, order, touched);
        return SiteStore.write(List.of(new SiteStore.Entry(site, touched, left), new SiteStore.Entry(new Site(8, order(p(1, 1, 1), p(1, 1, 1)), 5), 5, null)));
    }

    @Test
    void ilSeRetrouveCommeIlEtait() throws IOException {
        Map<Material, Integer> needs = new LinkedHashMap<>();
        needs.put(Material.STONE_BRICKS, 40);
        needs.put(Material.OAK_PLANKS, 2);
        Order order = order(p(-3000, 200, 14), p(-2990, 190, 20));
        List<Site> all = SiteStore.read(in(file(order, 123456789L, new Left(new long[] {4}, new BitSet(), 77, 42, needs, false, null, 0, 3))), null);
        assertEquals(2, all.size());
        Site site = all.getFirst();
        assertTrue(site.order.same(order));
        assertArrayEquals(order.first(), site.order.first());
        assertEquals(123456789L, site.touched);
        assertEquals(77, site.left().total());
        assertEquals(42, site.left().price());
        assertEquals(needs, site.left().needs());
        // ses cases sont à relire
        assertTrue(site.left().apart());
        assertEquals(null, all.get(1).left());
    }

    @Test
    void unFichierAbimeSeRefuse() throws IOException {
        byte[] good = file(order(p(0, 0, 0), p(5, 5, 5)), 1, null), other = good.clone();
        other[0]++;
        assertThrows(IOException.class, () -> SiteStore.read(in(other), null));
        assertThrows(IOException.class, () -> SiteStore.read(in(Arrays.copyOf(good, good.length - 3)), null));
        assertThrows(IOException.class, () -> SiteStore.read(in(new byte[0]), null));
        byte[] huge = file(order(p(0, 0, 0), p(1_000_000, 5, 1_000_000)), 1, null);
        assertThrows(IOException.class, () -> SiteStore.read(in(huge), null));
    }
}

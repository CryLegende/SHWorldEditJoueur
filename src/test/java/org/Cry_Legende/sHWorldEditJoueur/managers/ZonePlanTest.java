package org.Cry_Legende.sHWorldEditJoueur.managers;

import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneEditor.Stop;
import org.Cry_Legende.sHWorldEditJoueur.managers.ZonePlan.Drop;
import org.Cry_Legende.sHWorldEditJoueur.managers.ZonePlan.Room;
import org.Cry_Legende.sHWorldEditJoueur.managers.ZonePlan.Supply;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Random;
import java.util.function.IntFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ZonePlanTest {

    private static final int NO_LIMIT = Integer.MAX_VALUE;
    private static final BitSet SINGLE = new BitSet();
    private static final Drop[] ONE = {new Drop(0, 1)};
    private static final Drop[] NOTHING = {};

    /** Ce que le joueur possède, et ce que lui coûte chaque bloc. */
    private record Purse(Supply supply, int cost) {
    }

    private static final Purse NO_COST = new Purse(Supply.NONE, 0);

    private static Purse supply(int perBlock, int... worn) {
        int owned = 0;
        for (int pile : worn) owned += pile;
        return new Purse(new Supply(owned, worn, 64, -1), perBlock);
    }

    private static ZonePlan of(int blocks, BitSet withNext, int limit, Purse purse, IntFunction<Drop[]> drops, Room room) {
        return ZonePlan.of(blocks, withNext, limit, purse.supply, i -> purse.cost, drops, room);
    }

    private static Room room(int empty, int partial) {
        return new Room(empty, new int[]{partial}, new int[]{64});
    }

    private static ZonePlan place(int blocks, int limit, Purse supply) {
        return of(blocks, SINGLE, limit, supply, i -> NOTHING, Room.NONE);
    }

    private static ZonePlan remove(int blocks, int limit, Drop[] drops, Room room) {
        return of(blocks, SINGLE, limit, NO_COST, i -> drops, room);
    }

    @Test
    void placingStopsAtTheLastBlockOwnedOrAtTheLimit() {
        assertEquals(new ZonePlan(100, Stop.NONE), place(100, NO_LIMIT, supply(1, 64, 64)));
        assertEquals(new ZonePlan(128, Stop.BLOCKS), place(200, NO_LIMIT, supply(1, 64, 64)));
        assertEquals(new ZonePlan(0, Stop.BLOCKS), place(200, NO_LIMIT, supply(1)));
        assertEquals(new ZonePlan(50, Stop.LIMIT), place(200, 50, supply(1, 64)));
        // Les deux au même bloc : la limite
        assertEquals(new ZonePlan(64, Stop.LIMIT), place(200, 64, supply(1, 64)));
        assertEquals(new ZonePlan(64, Stop.NONE), place(64, 64, supply(1, 64)));
    }

    @Test
    void aDoubleSlabCostsTwoSlabs() {
        assertEquals(new ZonePlan(32, Stop.BLOCKS), place(200, NO_LIMIT, supply(2, 64)));
        assertEquals(new ZonePlan(32, Stop.BLOCKS), place(200, NO_LIMIT, supply(2, 65)));
        assertEquals(new ZonePlan(16, Stop.BLOCKS), place(200, NO_LIMIT, supply(4, 64)));
    }

    @Test
    void removingStopsWhenTheItemsNoLongerFit() {
        assertEquals(new ZonePlan(74, Stop.ROOM), remove(100, NO_LIMIT, ONE, room(1, 10)));
        assertEquals(new ZonePlan(0, Stop.ROOM), remove(100, NO_LIMIT, ONE, room(0, 0)));
        // Trois poudres par bloc : la dernière case n'est pas remplie, un bloc de plus en demanderait une autre
        assertEquals(new ZonePlan(21, Stop.ROOM), remove(100, NO_LIMIT, new Drop[]{new Drop(0, 3)}, room(1, 0)));
        assertEquals(new ZonePlan(30, Stop.LIMIT), remove(100, 30, ONE, room(1, 0)));
    }

    @Test
    void blocksThatGiveNothingNeedNoRoom() {
        assertEquals(new ZonePlan(100, Stop.NONE), remove(100, NO_LIMIT, NOTHING, Room.NONE));
    }

    @Test
    void twoKindsShareTheEmptySlots() {
        // Une case vide, une pile de terre entamée (10 places) : la pierre prend la case, la terre complète sa pile
        Room room = new Room(1, new int[]{10, 0}, new int[]{64, 64});
        Drop[] dirt = {new Drop(0, 1)};
        Drop[] stone = {new Drop(1, 1)};
        assertEquals(new ZonePlan(20, Stop.ROOM), of(100, SINGLE, NO_LIMIT, NO_COST, i -> i % 2 == 0 ? dirt : stone, room));
        // Un pot garni rend deux objets : il lui faut une case pour chacun
        Drop[] potted = {new Drop(0, 1), new Drop(1, 1)};
        assertEquals(new ZonePlan(0, Stop.ROOM), of(5, SINGLE, NO_LIMIT, NO_COST, i -> potted, new Room(1, new int[2], new int[]{64, 64})));
        assertEquals(new ZonePlan(5, Stop.NONE), of(5, SINGLE, NO_LIMIT, NO_COST, i -> potted, new Room(2, new int[2], new int[]{64, 64})));
    }

    @Test
    void anEmptiedPileMakesRoomForTheOldBlocks() {
        // Inventaire plein : la pile de 64 blocs posés laisse sa case aux 64 blocs enlevés
        assertEquals(new ZonePlan(64, Stop.NONE), of(64, SINGLE, NO_LIMIT, supply(1, 64), i -> ONE, room(0, 0)));
        assertEquals(new ZonePlan(64, Stop.ROOM), of(100, SINGLE, NO_LIMIT, supply(1, 64, 64), i -> ONE, room(0, 0)));
        assertEquals(new ZonePlan(0, Stop.ROOM), of(50, SINGLE, NO_LIMIT, supply(1, 64), i -> ONE, room(0, 0)));
        // 64 sur soi, 640 dans les autres pages, tout le reste plein
        assertEquals(new ZonePlan(704, Stop.NONE), of(704, SINGLE, NO_LIMIT, new Purse(new Supply(704, new int[]{64}, 64, -1), 1), i -> ONE, room(0, 0)));
    }

    /** Un bloc mis partout : chaque case en prend un, seules celles qui avaient un bloc rendent quelque chose. */
    @Test
    void aBlockPutEverywhereOnlyNeedsRoomForTheOldBlocks() {
        IntFunction<Drop[]> everyOther = i -> i % 2 == 0 ? NOTHING : ONE;
        assertEquals(new ZonePlan(40, Stop.NONE), of(40, SINGLE, NO_LIMIT, supply(1, 64), everyOther, room(1, 0)));
        // Une seule place : le premier vieux bloc y entre, le deuxième non, la case libre entre les deux est remplie
        assertEquals(new ZonePlan(3, Stop.ROOM), of(40, SINGLE, NO_LIMIT, supply(1, 64), everyOther, room(0, 1)));
        // La pile de 64 finie laisse sa case aux 31 autres
        assertEquals(new ZonePlan(64, Stop.NONE), of(64, SINGLE, NO_LIMIT, supply(1, 64), everyOther, room(0, 1)));
        assertEquals(new ZonePlan(10, Stop.BLOCKS), of(40, SINGLE, NO_LIMIT, supply(1, 10), everyOther, room(1, 0)));
        assertEquals(new ZonePlan(5, Stop.BLOCKS), of(40, SINGLE, NO_LIMIT, supply(2, 11), everyOther, room(1, 0)));
        assertEquals(new ZonePlan(7, Stop.LIMIT), of(40, SINGLE, 7, supply(1, 64), everyOther, room(1, 0)));
    }

    @Test
    void theSameItemPlacedAndReturnedNeedsNoRoom() {
        // Pierre remplacée par de la pierre taillée : chaque pierre taillée posée laisse sa place à celle qui revient
        Purse cobblestone = new Purse(new Supply(64, new int[]{64}, 64, 0), 1);
        for (int blocks : new int[]{1, 30, 63, 64}) {
            assertEquals(new ZonePlan(blocks, Stop.NONE), of(blocks, SINGLE, NO_LIMIT, cobblestone, i -> ONE, room(0, 0)));
        }
        assertEquals(new ZonePlan(64, Stop.BLOCKS), of(65, SINGLE, NO_LIMIT, cobblestone, i -> ONE, room(0, 0)));
    }

    @Test
    void theTwoHalvesOfADoorAreNeverSplit() {
        BitSet doors = new BitSet();
        for (int i = 0; i < 10; i += 2) doors.set(i);   // cinq portes, la moitié haute à la suite
        Drop[] door = {new Drop(0, 1)};
        assertEquals(new ZonePlan(10, Stop.NONE), of(10, doors, 10, NO_COST, i -> i % 2 == 0 ? door : NOTHING, room(1, 0)));
        assertEquals(new ZonePlan(6, Stop.LIMIT), of(10, doors, 7, NO_COST, i -> i % 2 == 0 ? door : NOTHING, room(1, 0)));
        assertEquals(new ZonePlan(6, Stop.LIMIT), of(10, doors, 6, NO_COST, i -> i % 2 == 0 ? door : NOTHING, room(1, 0)));
        assertEquals(new ZonePlan(4, Stop.ROOM), of(10, doors, 10, NO_COST, i -> i % 2 == 0 ? door : NOTHING, room(0, 2)));
    }

    /** Un inventaire où l'on retire et range vraiment les objets : le plan ne promet jamais plus, et jamais trop peu. */
    @Test
    void agreesWithARealInventory() {
        Random random = new Random(25122026);
        int stopsForRoom = 0;
        for (int round = 0; round < 20_000; round++) {
            int kinds = 1 + random.nextInt(3);
            int slots = 1 + random.nextInt(5);
            boolean same = random.nextInt(4) == 0;   // l'objet posé est aussi le premier objet rendu
            int placedKind = same ? 0 : kinds;
            int[] kind = new int[slots];
            int[] amount = new int[slots];
            for (int s = 0; s < slots; s++) {
                kind[s] = random.nextInt(kinds + 2) - 1;   // -1 : vide, kinds : l'objet posé
                if (kind[s] >= 0) amount[s] = 1 + random.nextInt(8);
            }
            int most = random.nextInt(3);   // une dalle double en coûte deux, compléter une dalle une seule
            int blocks = 1 + random.nextInt(20);
            int[] cost = random.ints(blocks, 0, most + 1).toArray();
            Drop[][] drops = new Drop[blocks][];
            for (int i = 0; i < blocks; i++) {
                drops[i] = random.nextInt(5) == 0 ? NOTHING : new Drop[]{new Drop(random.nextInt(kinds), 1 + random.nextInt(3))};
            }
            int limit = random.nextInt(6) == 0 ? 1 + random.nextInt(blocks) : NO_LIMIT;

            int empty = 0;
            int[] partial = new int[kinds];
            List<Integer> worn = new ArrayList<>();
            int owned = 0;
            for (int s = 0; s < slots; s++) {
                if (kind[s] < 0) empty++;
                else {
                    if (kind[s] < kinds) partial[kind[s]] += 8 - amount[s];
                    if (kind[s] == placedKind) {
                        worn.add(amount[s]);
                        owned += amount[s];
                    }
                }
            }
            int[] stack = new int[kinds];
            java.util.Arrays.fill(stack, 8);
            Supply supply = most == 0 ? Supply.NONE : new Supply(owned, worn.stream().mapToInt(Integer::intValue).toArray(), 8, same ? 0 : -1);
            ZonePlan plan = ZonePlan.of(blocks, SINGLE, limit, supply, i -> cost[i], i -> drops[i], new Room(empty, partial, stack));

            int best = 0, taken = 0;
            for (int count = 1; count <= Math.min(blocks, limit) && taken + cost[count - 1] <= owned; count++) {
                taken += cost[count - 1];
                if (fits(kind, amount, placedKind, taken, drops, count)) best = count;
            }
            assertEquals(best, plan.count(), "essai " + round);
            assertTrue(plan.count() == blocks == (plan.stop() == Stop.NONE), "essai " + round + " : " + plan);
            if (plan.stop() == Stop.ROOM) stopsForRoom++;
        }
        assertTrue(stopsForRoom > 1_000, "assez d'inventaires pleins pour que l'essai prouve quelque chose : " + stopsForRoom);
    }

    /** Retire {@code taken} objets posés, puis range les objets des {@code count} premiers blocs : tout tient-il ? */
    private static boolean fits(int[] kindBefore, int[] amountBefore, int placedKind, int taken, Drop[][] drops, int count) {
        int[] kind = kindBefore.clone();
        int[] amount = amountBefore.clone();
        for (int s = 0; s < kind.length && taken > 0; s++) {
            if (kind[s] != placedKind) continue;
            int n = Math.min(taken, amount[s]);
            amount[s] -= n;
            taken -= n;
            if (amount[s] == 0) kind[s] = -1;
        }
        int[] given = new int[8];
        for (int i = 0; i < count; i++) for (Drop drop : drops[i]) given[drop.kind()] += drop.amount();
        for (int k = 0; k < given.length; k++) {
            for (int s = 0; s < kind.length; s++) if (kind[s] == k) {
                int n = Math.min(given[k], 8 - amount[s]);
                amount[s] += n;
                given[k] -= n;
            }
            for (int s = 0; s < kind.length && given[k] > 0; s++) if (kind[s] < 0) {
                kind[s] = k;
                amount[s] = Math.min(8, given[k]);
                given[k] -= amount[s];
            }
            if (given[k] > 0) return false;
        }
        return true;
    }
}

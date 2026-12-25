package org.Cry_Legende.sHWorldEditJoueur.managers;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Des milliers d'actions au hasard de deux joueurs sur la même zone : poses, casses et poses à la main, pistons,
 * explosions, blocs apparus tout seuls, coupes, remplacements, [Défaire] (double clic compris), et par l'API un bloc mis
 * partout puis défait. Après chacune, aucun bloc ne doit être apparu ni avoir disparu, et une pose ne doit jamais rendre
 * plus que ce qu'elle a coûté.
 */
class ConservationTest {

    private static final UUID WORLD = UUID.randomUUID();
    private static final int ZONE = 40;
    private static final int PLACE_PRICE = 34;
    private static final int CUT_PRICE = 30;
    private static final String[] BLOCKS = {"pierre", "terre"};

    private static final class Player {
        final UUID id = UUID.randomUUID();
        final Map<String, Integer> stock = new HashMap<>(Map.of("pierre", 100, "terre", 100));
        long money = 20_000;
        UndoLedger.Pose<Pose> last;
        UndoLedger.Pose<Cover> lastCover;
    }

    /** Un bloc mis partout : ce que chaque case avait avant, null pour une case libre. */
    private record Cover(String block, int[] positions, String[] before) {
    }

    private static final class Pose {
        final String block;
        final int[] positions;
        long paid;
        long refunded;

        Pose(String block, int[] positions) {
            this.block = block;
            this.positions = positions;
            this.paid = (long) positions.length * PLACE_PRICE;
        }
    }

    private final Random random = new Random(20261223);
    private final UndoLedger<Pose> ledger = new UndoLedger<>();
    private final UndoLedger<Cover> covers = new UndoLedger<>();
    private final String[] zone = new String[ZONE];
    private final Player[] players = {new Player(), new Player()};
    /** Blocs qui doivent exister en tout, zone et inventaires. */
    private final Map<String, Integer> expected = new HashMap<>(Map.of("pierre", 200, "terre", 200));
    private long expectedMoney = 40_000;

    private static long at(int x) {
        return Positions.pack(x, 64, 0);
    }

    @Test
    void nothingIsEverDuplicatedOrLost() {
        int undone = 0;
        int uncovered = 0;
        for (int step = 0; step < 60_000; step++) {
            Player player = players[random.nextInt(players.length)];
            String block = BLOCKS[random.nextInt(BLOCKS.length)];
            int x = random.nextInt(ZONE);
            switch (random.nextInt(12)) {
                case 0, 1 -> place(player, block);
                case 2 -> breakByHand(player, x);
                case 3 -> putByHand(player, x, block);
                case 4 -> piston(x);
                case 5 -> withoutEvent(x, block);
                case 6 -> cut(player);
                case 7 -> replace(player, block);
                case 8, 9 -> cover(player, block);
                case 10 -> {
                    uncovered += uncover(player) ? 1 : 0;
                    uncover(player);   // second geste
                }
                default -> {
                    undone += undo(player) ? 1 : 0;
                    undo(player);   // second clic
                }
            }
            check(step);
        }
        assertTrue(undone > 1_000, "assez de poses défaites pour que l'essai prouve quelque chose : " + undone);
        assertTrue(uncovered > 1_000, "assez de zones couvertes défaites : " + uncovered);
    }

    private void check(int step) {
        for (String block : BLOCKS) {
            int count = (int) Arrays.stream(zone).filter(block::equals).count();
            for (Player player : players) count += player.stock.get(block);
            assertEquals(expected.get(block), count, "étape " + step + " : " + block);
        }
        assertEquals(expectedMoney, players[0].money + players[1].money, "étape " + step + " : argent");
        for (Player player : players) assertTrue(player.money >= 0 && player.stock.values().stream().allMatch(n -> n >= 0));
        if (ledger.isEmpty()) assertEquals(0, ledger.trackedBlocks(), "étape " + step + " : blocs suivis sans pose");
        if (covers.isEmpty()) assertEquals(0, covers.trackedBlocks(), "étape " + step + " : blocs suivis sans zone");
    }

    private void place(Player player, String block) {
        List<Integer> free = new ArrayList<>();
        int most = Math.min(player.stock.get(block), random.nextInt(ZONE) + 1);
        for (int x = 0; x < ZONE && free.size() < most; x++) if (zone[x] == null) free.add(x);
        if (free.isEmpty() || player.money < (long) free.size() * PLACE_PRICE) return;
        int[] positions = free.stream().mapToInt(Integer::intValue).toArray();
        for (int x : positions) {
            zone[x] = block;
            touch(x);
        }
        Pose pose = new Pose(block, positions);
        player.stock.merge(block, -positions.length, Integer::sum);
        pay(player, pose.paid);
        player.last = ledger.record(player.id, WORLD, Arrays.stream(positions).mapToLong(ConservationTest::at).toArray(), pose);
    }

    /** Comme WorldEditManager.applyUndo : les blocs encore à cette pose et encore du même type, une fois. */
    private boolean undo(Player player) {
        UndoLedger.Pose<Pose> found = player.last;
        int[] still = found == null ? null : ledger.claim(found);
        if (still == null) return false;
        Pose pose = found.data;
        int given = 0;
        for (int i : still) {
            if (pose.block.equals(zone[pose.positions[i]])) {
                zone[pose.positions[i]] = null;
                given++;
            }
        }
        player.stock.merge(pose.block, given, Integer::sum);
        long money = (long) given * PLACE_PRICE;
        pose.refunded += money;
        assertTrue(pose.refunded <= pose.paid, "rendu plus que payé");
        pay(player, -money);
        return true;
    }

    private void breakByHand(Player player, int x) {
        if (zone[x] == null) return;
        player.stock.merge(zone[x], 1, Integer::sum);
        zone[x] = null;
        touch(x);
    }

    private void putByHand(Player player, int x, String block) {
        if (zone[x] != null || player.stock.get(block) == 0) return;
        player.stock.merge(block, -1, Integer::sum);
        zone[x] = block;
        touch(x);
    }

    /** Pousse d'une case les blocs qui suivent, jusqu'au premier vide. */
    private void piston(int from) {
        int end = from;
        while (end < ZONE && zone[end] != null) end++;
        if (end == ZONE || end == from) return;
        for (int x = end; x > from; x--) zone[x] = zone[x - 1];
        zone[from] = null;
        for (int x = from; x <= end; x++) touch(x);
    }

    /** Bloc soufflé ou apparu sans que le plugin le sache : le total attendu change, la pose ne le sait pas. */
    private void withoutEvent(int x, String block) {
        if (zone[x] != null) {
            expected.merge(zone[x], -1, Integer::sum);
            zone[x] = null;
        } else {
            zone[x] = block;
            expected.merge(block, 1, Integer::sum);
        }
    }

    private void cut(Player player) {
        int from = random.nextInt(ZONE);
        int to = Math.min(ZONE, from + 1 + random.nextInt(10));
        for (int x = from; x < to; x++) {
            if (zone[x] == null || player.money < CUT_PRICE) continue;
            player.stock.merge(zone[x], 1, Integer::sum);
            zone[x] = null;
            touch(x);
            pay(player, CUT_PRICE);
        }
    }

    private void replace(Player player, String block) {
        String old = block.equals("pierre") ? "terre" : "pierre";
        int[] targets = java.util.stream.IntStream.range(0, ZONE).filter(x -> old.equals(zone[x])).toArray();
        int[] returned = new int[targets.length];
        Arrays.fill(returned, 1);
        int owned = player.stock.get(block);
        ReplacePlan plan = ReplacePlan.of(returned, owned, owned == 0 ? new int[0] : new int[]{owned}, 64, 64,
            random.nextInt(30), player.money, PLACE_PRICE + CUT_PRICE);
        assertTrue(plan.count() <= owned && plan.count() <= targets.length);
        for (int i = 0; i < plan.count(); i++) {
            zone[targets[i]] = block;
            touch(targets[i]);
        }
        player.stock.merge(block, -plan.count(), Integer::sum);
        player.stock.merge(old, plan.count(), Integer::sum);
        pay(player, (long) plan.count() * (PLACE_PRICE + CUT_PRICE));
    }

    /** Comme ZoneManager.change pour SET : le bloc partout, sauf où il est déjà, avec ce que le joueur a et sa place. */
    private void cover(Player player, String block) {
        int from = random.nextInt(ZONE);
        int to = Math.min(ZONE, from + 1 + random.nextInt(15));
        int[] targets = java.util.stream.IntStream.range(from, to).filter(x -> !block.equals(zone[x])).toArray();
        String[] before = Arrays.stream(targets).mapToObj(x -> zone[x]).toArray(String[]::new);
        int owned = player.stock.get(block);
        ZonePlan.Drop[] nothing = {};
        ZonePlan.Drop[] one = {new ZonePlan.Drop(0, 1)};
        ZonePlan plan = ZonePlan.of(targets.length, new BitSet(), 1 + random.nextInt(20),
            new ZonePlan.Supply(1, owned, owned == 0 ? new int[0] : new int[]{owned}, 64, -1),
            i -> before[i] == null ? nothing : one, new ZonePlan.Room(0, new int[]{random.nextInt(12)}, new int[]{64}));
        assertTrue(plan.count() <= owned && plan.count() <= targets.length);
        if (plan.count() == 0) return;
        int[] done = Arrays.copyOf(targets, plan.count());
        for (int i = 0; i < done.length; i++) {
            if (before[i] != null) player.stock.merge(before[i], 1, Integer::sum);
            zone[done[i]] = block;
            touch(done[i]);
        }
        player.stock.merge(block, -done.length, Integer::sum);
        player.lastCover = covers.record(player.id, WORLD, Arrays.stream(done).mapToLong(ConservationTest::at).toArray(),
            new Cover(block, done, Arrays.copyOf(before, done.length)));
    }

    /** Comme ZoneManager.undo : chaque case encore à cette action revient comme avant, son vieux bloc repris au joueur. */
    private boolean uncover(Player player) {
        int[] still = player.lastCover == null ? null : covers.claim(player.lastCover);
        if (still == null) return false;
        Cover cover = player.lastCover.data;
        for (int i : still) {
            int x = cover.positions[i];
            String old = cover.before[i];
            if (!cover.block.equals(zone[x]) || (old != null && player.stock.get(old) == 0)) continue;
            if (old != null) player.stock.merge(old, -1, Integer::sum);
            zone[x] = old;
            player.stock.merge(cover.block, 1, Integer::sum);
            touch(x);
        }
        return true;
    }

    /** Comme WorldEditManager.disown : la case n'appartient plus à aucune action à défaire. */
    private void touch(int x) {
        ledger.touch(WORLD, at(x));
        covers.touch(WORLD, at(x));
    }

    private void pay(Player player, long amount) {
        player.money -= amount;
        expectedMoney -= amount;
        // De quoi continuer l'essai
        if (player.money < 2_000) {
            player.money += 10_000;
            expectedMoney += 10_000;
        }
    }
}

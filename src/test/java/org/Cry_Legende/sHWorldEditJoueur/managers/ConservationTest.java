package org.Cry_Legende.sHWorldEditJoueur.managers;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Des milliers d'actions au hasard de deux joueurs sur la même zone : poses, casses et poses à la main, pistons,
 * explosions, blocs apparus tout seuls, coupes, remplacements et [Défaire] (double clic compris). Après chacune, aucun
 * bloc ne doit être apparu ni avoir disparu, et une pose ne doit jamais rendre plus que ce qu'elle a coûté.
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
        for (int step = 0; step < 60_000; step++) {
            Player player = players[random.nextInt(players.length)];
            String block = BLOCKS[random.nextInt(BLOCKS.length)];
            int x = random.nextInt(ZONE);
            switch (random.nextInt(9)) {
                case 0, 1 -> place(player, block);
                case 2 -> breakByHand(player, x);
                case 3 -> putByHand(player, x, block);
                case 4 -> piston(x);
                case 5 -> withoutEvent(x, block);
                case 6 -> cut(player);
                case 7 -> replace(player, block);
                default -> {
                    undone += undo(player) ? 1 : 0;
                    undo(player);   // second clic
                }
            }
            check(step);
        }
        assertTrue(undone > 1_000, "assez de poses défaites pour que l'essai prouve quelque chose : " + undone);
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
    }

    private void place(Player player, String block) {
        List<Integer> free = new ArrayList<>();
        int most = Math.min(player.stock.get(block), random.nextInt(ZONE) + 1);
        for (int x = 0; x < ZONE && free.size() < most; x++) if (zone[x] == null) free.add(x);
        if (free.isEmpty() || player.money < (long) free.size() * PLACE_PRICE) return;
        int[] positions = free.stream().mapToInt(Integer::intValue).toArray();
        for (int x : positions) zone[x] = block;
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
        ledger.touch(WORLD, at(x));
    }

    private void putByHand(Player player, int x, String block) {
        if (zone[x] != null || player.stock.get(block) == 0) return;
        player.stock.merge(block, -1, Integer::sum);
        zone[x] = block;
        ledger.touch(WORLD, at(x));
    }

    /** Pousse d'une case les blocs qui suivent, jusqu'au premier vide. */
    private void piston(int from) {
        int end = from;
        while (end < ZONE && zone[end] != null) end++;
        if (end == ZONE || end == from) return;
        for (int x = end; x > from; x--) zone[x] = zone[x - 1];
        zone[from] = null;
        for (int x = from; x <= end; x++) ledger.touch(WORLD, at(x));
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
            ledger.touch(WORLD, at(x));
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
            ledger.touch(WORLD, at(targets[i]));
        }
        player.stock.merge(block, -plan.count(), Integer::sum);
        player.stock.merge(old, plan.count(), Integer::sum);
        pay(player, (long) plan.count() * (PLACE_PRICE + CUT_PRICE));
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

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
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Des milliers d'actions au hasard de deux joueurs sur la même zone : un bloc mis partout ou des blocs enlevés, par tranches, casses et poses à la main,
 * pistons, explosions, blocs apparus tout seuls, et tout ce qui se défait, par tranches aussi, deux fois de suite comprises. Entre deux tranches, l'autre
 * joueur peut agir. Après chaque action, aucun bloc ne doit être apparu ni avoir disparu.
 */
class ConservationTest {

    private static final UUID WORLD = UUID.randomUUID();
    private static final int ZONE = 40;
    private static final String[] BLOCKS = {"pierre", "terre"};

    private static final class Player {
        final UUID id = UUID.randomUUID();
        final Map<String, Integer> stock = new HashMap<>(Map.of("pierre", 100, "terre", 100));
        /** Ce qu'il est en train de faire, null : rien. */
        Change work;
    }

    /** Une action : le bloc mis partout (null : on enlève), et ce que chaque case changée avait avant. */
    private static final class Change {
        final String block;
        final int[] cells;
        final List<Integer> done = new ArrayList<>();
        final List<String> before = new ArrayList<>();
        UndoLedger.Pose<Change> pose;
        int next;

        Change(String block, int[] cells) {
            this.block = block;
            this.cells = cells;
        }
    }

    private final Random random = new Random(20261225);
    private final UndoLedger<Change> ledger = new UndoLedger<>(Runnable::run);
    private final String[] zone = new String[ZONE];
    private final Player[] players = {new Player(), new Player()};
    /** Blocs qui doivent exister en tout, zone et inventaires. */
    private final Map<String, Integer> expected = new HashMap<>(Map.of("pierre", 200, "terre", 200));
    private int slices, undone;

    private static long at(int x) {
        return Positions.pack(x, 64, 0);
    }

    @Test
    void nothingIsEverDuplicatedOrLost() {
        for (int step = 0; step < 80_000; step++) {
            Player player = players[random.nextInt(players.length)];
            String block = BLOCKS[random.nextInt(BLOCKS.length)];
            int x = random.nextInt(ZONE);
            switch (random.nextInt(10)) {
                case 0, 1, 2 -> work(player, block);
                case 3 -> breakByHand(player, x);
                case 4 -> putByHand(player, x, block);
                case 5 -> piston(x);
                case 6 -> withoutEvent(x, block);
                case 7 -> {
                    player.work = null;
                    undo(player);
                    undo(player);
                }
                default -> {
                    player.work = null;
                    undo(player);
                }
            }
            check(step);
        }
        assertTrue(slices > 1_000, "assez d'actions en plusieurs tranches pour que l'essai prouve quelque chose : " + slices);
        assertTrue(undone > 1_000, "assez de cases défaites : " + undone);
    }

    private void check(int step) {
        for (String block : BLOCKS) {
            int count = (int) Arrays.stream(zone).filter(block::equals).count();
            for (Player player : players) {
                count += player.stock.get(block);
            }
            assertEquals(expected.get(block), count, "étape " + step + " : " + block);
        }
        for (Player player : players) {
            assertTrue(player.stock.values().stream().allMatch(n -> n >= 0));
        }
        if (ledger.isEmpty()) {
            assertEquals(0, ledger.trackedBlocks(), "étape " + step + " : blocs suivis sans action");
        }
    }

    /** Comme ZoneManager.change : la tranche suivante de ce qu'il fait, ou le début d'autre chose. */
    private void work(Player player, String block) {
        if (player.work == null || player.work.next >= player.work.cells.length) {
            int from = random.nextInt(ZONE);
            player.work = new Change(random.nextInt(3) == 0 ? null : block, IntStream.range(from, Math.min(ZONE, from + 1 + random.nextInt(25))).toArray());
        }
        Change w = player.work;
        int end = Math.min(w.cells.length, w.next + 1 + random.nextInt(8));
        int[] targets = IntStream.range(w.next, end).map(i -> w.cells[i]).filter(x -> w.block == null ? zone[x] != null : !w.block.equals(zone[x])).toArray();
        w.next = end;
        String[] before = Arrays.stream(targets).mapToObj(x -> zone[x]).toArray(String[]::new);
        int owned = w.block == null ? 0 : player.stock.get(w.block);
        ZonePlan.Drop[] nothing = {};
        ZonePlan.Drop[] one = {new ZonePlan.Drop(0, 1)};
        ZonePlan plan = ZonePlan.of(targets.length, new BitSet(), 1 + random.nextInt(20),
            w.block == null ? ZonePlan.Supply.NONE : new ZonePlan.Supply(owned, owned == 0 ? new int[0] : new int[]{owned}, 64, -1), i -> w.block == null ? 0 : 1,
            i -> before[i] == null ? nothing : one, new ZonePlan.Room(0, new int[]{random.nextInt(12)}, new int[]{64}));
        assertTrue(plan.count() <= targets.length && (w.block == null || plan.count() <= owned));
        if (plan.stop() != ZoneEditor.Stop.NONE) {
            w.next = w.cells.length;
        }
        if (plan.count() == 0) {
            return;
        }
        long[] keys = new long[plan.count()];
        for (int i = 0; i < keys.length; i++) {
            if (before[i] != null) {
                player.stock.merge(before[i], 1, Integer::sum);
            }
            if (w.block != null) {
                player.stock.merge(w.block, -1, Integer::sum);
            }
            zone[targets[i]] = w.block;
            ledger.touch(WORLD, at(targets[i]));
            w.done.add(targets[i]);
            w.before.add(before[i]);
            keys[i] = at(targets[i]);
        }
        if (w.pose != null && ledger.find(player.id, w.pose.id) == w.pose) {
            ledger.extend(w.pose, keys);
            slices++;
        } else {
            // la suite d'une action oubliée en commence une autre
            Change fresh = w.pose == null ? w : new Change(w.block, w.cells);
            if (fresh != w) {
                fresh.next = w.next;
                fresh.done.addAll(w.done.subList(w.done.size() - keys.length, w.done.size()));
                fresh.before.addAll(w.before.subList(w.before.size() - keys.length, w.before.size()));
                player.work = fresh;
            }
            // une fois sur trois, la suite de ce qu'il venait de faire
            fresh.pose = ledger.record(player.id, WORLD, keys, fresh, random.nextInt(3) == 0);
        }
    }

    /** Comme ZoneManager.undo : ses dernières cases reviennent comme avant, tant qu'il a de quoi remettre leur vieux bloc. */
    private void undo(Player player) {
        UndoLedger.Pose<Change> pose = ledger.find(player.id, 0);
        if (pose == null) {
            return;
        }
        Change c = pose.data;
        int from = Math.max(0, c.done.size() - 1 - random.nextInt(10));
        int[] still = Arrays.stream(ledger.still(pose, from)).map(i -> from + i).filter(i -> c.block == null ? zone[c.done.get(i)] == null : c.block.equals(zone[c.done.get(i)])).toArray();
        Map<String, Integer> purse = new HashMap<>(player.stock);
        int first = still.length;
        while (first > 0) {
            String old = c.before.get(still[first - 1]);
            if (old != null && purse.merge(old, -1, Integer::sum) < 0) {
                break;
            }
            first--;
        }
        if (first == still.length && still.length > 0) {
            return;
        }
        int start = first > 0 ? still[first - 1] + 1 : from;
        assertTrue(ledger.claim(pose, start));
        for (int k = first; k < still.length; k++) {
            int x = c.done.get(still[k]);
            String old = c.before.get(still[k]);
            if (old != null) {
                player.stock.merge(old, -1, Integer::sum);
            }
            if (c.block != null) {
                player.stock.merge(c.block, 1, Integer::sum);
            }
            zone[x] = old;
            ledger.touch(WORLD, at(x));
            undone++;
        }
        c.done.subList(start, c.done.size()).clear();
        c.before.subList(start, c.before.size()).clear();
    }

    private void breakByHand(Player player, int x) {
        if (zone[x] == null) {
            return;
        }
        player.stock.merge(zone[x], 1, Integer::sum);
        zone[x] = null;
        ledger.touch(WORLD, at(x));
    }

    private void putByHand(Player player, int x, String block) {
        if (zone[x] != null || player.stock.get(block) == 0) {
            return;
        }
        player.stock.merge(block, -1, Integer::sum);
        zone[x] = block;
        ledger.touch(WORLD, at(x));
    }

    /** Pousse d'une case les blocs qui suivent, jusqu'au premier vide. */
    private void piston(int from) {
        int end = from;
        while (end < ZONE && zone[end] != null) {
            end++;
        }
        if (end == ZONE || end == from) {
            return;
        }
        for (int x = end; x > from; x--) {
            zone[x] = zone[x - 1];
        }
        zone[from] = null;
        for (int x = from; x <= end; x++) {
            ledger.touch(WORLD, at(x));
        }
    }

    /** Bloc soufflé ou apparu sans que le plugin le sache : le total attendu change, l'action ne le sait pas. */
    private void withoutEvent(int x, String block) {
        if (zone[x] != null) {
            expected.merge(zone[x], -1, Integer::sum);
            zone[x] = null;
        } else {
            zone[x] = block;
            expected.merge(block, 1, Integer::sum);
        }
    }
}

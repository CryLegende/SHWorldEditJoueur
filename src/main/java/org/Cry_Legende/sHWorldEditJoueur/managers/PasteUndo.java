package org.Cry_Legende.sHWorldEditJoueur.managers;

import com.bgsoftware.superiorskyblock.api.island.Island;
import net.kyori.adventure.text.Component;
import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneManager.Area;
import org.Cry_Legende.sHWorldEditJoueur.utils.Kind;
import org.Cry_Legende.sHWorldEditJoueur.utils.LongSet;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.bxteam.divinemc.block.BlockBatch;

import java.util.ArrayDeque;
import java.util.BitSet;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;

/**
 * Défait un {@link Paste} d'un coup. Une copie encore en place s'en va et rend ses objets, autant que le joueur peut en porter. Un bloc déplacé retourne d'où il
 * vient s'il n'a pas bougé depuis et si sa place y est toujours libre, ou quittée par un autre qui y retourne aussi.
 */
final class PasteUndo implements ZoneEditor.Edit {

    private static final int TRIES = 5;

    private final ZoneManager zones;
    private final Player player;
    private final UndoLedger.Pose<Done> pose;
    private final World world;
    private final int all;

    private volatile Plan plan;
    private boolean asked, done;
    private int refused, changed;
    private Map<ItemStack, Integer> given = Map.of();

    /**
     * @param empty   ses cases vides, toutes pages comprises
     * @param partial ce qui tient encore dans ses piles entamées, par objet
     */
    private record Means(Island island, Area area, List<BoundingBox> bodies, int empty, Map<Material, Integer> partial) {
    }

    private record Plan(Means means, Throwable failure, String refusal, BlockBatch batch, int start, ZoneEditor.Stop stop, Positions before, Positions now, LongSet filled, int blocks,
                        Map<ItemStack, Integer> given, Map<Material, Integer> counts, long[] chunks, long[] keys) {
        static Plan without(Means means, Throwable failure, String refusal, ZoneEditor.Stop stop) {
            return new Plan(means, failure, refusal, null, 0, stop, null, null, null, 0, null, null, null, null);
        }
    }

    PasteUndo(ZoneManager zones, Player player, UndoLedger.Pose<Done> pose, World world) {
        this.zones = zones;
        this.player = player;
        this.pose = pose;
        this.world = world;
        all = zones.undoable.size(pose);
    }

    @Override
    public boolean waits() {
        return !done && (asked && plan == null || !zones.undoable.followed(pose));
    }

    @Override
    public boolean done() {
        return done;
    }

    @Override
    public ZoneEditor.Result step(int count) {
        zones.requireMainThread();
        if (done) {
            return nothing(ZoneEditor.Stop.NONE);
        }
        Island island = zones.island(player);
        Component refusal = zones.undoRefusal(player, world, island, pose);
        if (refusal != null) {
            return refused(refusal);
        }
        Plan p = plan;
        if (p == null) {
            if (!asked && zones.undoable.followed(pose)) {
                ask(island);
            }
            return nothing(ZoneEditor.Stop.NONE);
        }
        plan = null;
        asked = false;
        try {
            return apply(p, island);
        } catch (RuntimeException e) {
            done = true;
            return zones.failed(player, world, ZoneEditor.Action.SET, e);
        }
    }

    private static ZoneEditor.Result nothing(ZoneEditor.Stop stop) {
        return ZoneManager.nothing(ZoneEditor.Action.SET, stop);
    }

    private ZoneEditor.Result refused(Component refusal) {
        done = true;
        return new ZoneEditor.Result(ZoneEditor.Action.SET, 0, 0, ZoneManager.NO_CELLS, ZoneEditor.Stop.REFUSED, refusal);
    }

    private void ask(Island island) {
        Done made = pose.data;
        List<BoundingBox> bodies = zones.bodies(world, island, player);
        BoundingBox own = ZoneManager.body(player);
        if (own != null) {
            bodies.add(own);
        }
        int empty = 0;
        Map<Material, Integer> partial = new EnumMap<>(Material.class);
        if (made.source == null) {
            empty = zones.pockets.pages.emptySlots(player);
            for (Material item : made.items) {
                ItemStack one = new ItemStack(item);
                partial.put(item, Math.max(0, zones.pockets.pages.freeSpace(player, one) - empty * one.getMaxStackSize()));
            }
        }
        Means means = new Means(island, Area.of(island), bodies, empty, partial);
        asked = true;
        if (!zones.aside(() -> {
            try {
                plan = plan(means);
            } catch (RuntimeException | LinkageError e) {
                plan = Plan.without(means, e, null, ZoneEditor.Stop.ERROR);
            }
        })) {
            done = true;
        }
    }

    // ------------------------------------------------------------------ sur l'autre fil

    private Plan plan(Means m) {
        Done made = pose.data;
        Positions cells = made.cells;
        BlockBatch batch = BlockBatch.of(world);
        for (int i = 0; i < cells.size; i++) {
            if (batch.peek(cells.x[i], cells.y[i], cells.z[i]) == BlockBatch.UNKNOWN
                || made.source != null && batch.peek(made.source.x[i], made.source.y[i], made.source.z[i]) == BlockBatch.UNKNOWN) {
                return Plan.without(m, null, "undo-too-far", ZoneEditor.Stop.REFUSED);
            }
        }
        BitSet intact = new BitSet(cells.size);
        for (int i : zones.undoable.still(pose, 0)) {
            int x = cells.x[i], y = cells.y[i], z = cells.z[i];
            Kind now = Kind.of(batch.peek(x, y, z));
            if (now.stillAsPlaced(made.after[i]) && zones.isPlain(now) && m.area.contains(x, z) && !zones.config().isProtected(world, x, y, z)) {
                intact.set(i);
            }
        }
        // les deux moitiés d'une porte vont ensemble
        Map<Long, Integer> halves = new HashMap<>();
        for (int i = 0; i < cells.size; i++) {
            if (made.after[i].twoPart) {
                halves.put(cells.key(i), i);
            }
        }
        return made.source == null ? remove(m, made, batch, intact, halves) : back(m, made, batch, intact, halves);
    }

    /** L'autre moitié de ce bloc, -1 s'il n'en a pas, -2 si elle n'est plus de cette pose. */
    private static int half(Done made, Map<Long, Integer> halves, int i) {
        Kind kind = made.after[i];
        return !kind.twoPart ? -1 : halves.getOrDefault(Positions.pack(made.cells.x[i] + kind.partnerDx, made.cells.y[i] + kind.partnerDy, made.cells.z[i] + kind.partnerDz), -2);
    }

    /** Une copie : de la dernière case à la première, tant que ses objets tiennent chez lui. */
    private Plan remove(Means m, Done made, BlockBatch batch, BitSet intact, Map<Long, Integer> halves) {
        Positions cells = made.cells, before = new Positions(cells.size), now = new Positions(cells.size);
        Map<Material, Integer> given = new EnumMap<>(Material.class);
        Kind air = Kind.of(Material.AIR);
        int slots = 0, start = 0;
        ZoneEditor.Stop stop = ZoneEditor.Stop.NONE;
        for (int i = cells.size - 1; i >= 0; i--) {
            Kind put = made.after[i], old = cells.kind[i];
            int half = half(made, halves, i);
            if (!intact.get(i) || half == -2 || half >= 0 && !intact.get(half) || put.twoPart && put.cutItems == 0) {
                continue;
            }
            Material item = Copier.paidWith(put);
            int price = put.cost(old), had = given.getOrDefault(item, 0);
            int more = slots(m, item, had + price) - slots(m, item, had);
            if (slots + more > m.empty) {
                start = Math.max(i, half) + 1;
                stop = ZoneEditor.Stop.ROOM;
                break;
            }
            slots += more;
            given.put(item, had + price);
            before.add(cells.x[i], cells.y[i], cells.z[i], put);
            now.add(cells.x[i], cells.y[i], cells.z[i], old.replaceable || put.addsTo(old) ? old : air);
            if (half >= 0) {
                before.add(cells.x[half], cells.y[half], cells.z[half], made.after[half]);
                now.add(cells.x[half], cells.y[half], cells.z[half], cells.kind[half].replaceable ? cells.kind[half] : air);
            }
        }
        Map<ItemStack, Integer> items = new LinkedHashMap<>();
        given.forEach((item, amount) -> items.put(new ItemStack(item), amount));
        return ready(m, batch, start, stop, before, now, before.size, items);
    }

    /** Les cases vides que tant de cet objet prennent. */
    private static int slots(Means m, Material item, int amount) {
        int stack = item.getMaxStackSize();
        return (Math.max(0, amount - m.partial.getOrDefault(item, 0)) + stack - 1) / stack;
    }

    /** Un déplacement : chaque bloc qui le peut retourne d'où il vient, tel qu'il est maintenant. Un champ récolté entre-temps ne revient pas mûr. */
    private Plan back(Means m, Done made, BlockBatch batch, BitSet ok, Map<Long, Integer> halves) {
        Positions cells = made.cells, source = made.source;
        int n = cells.size;
        Turn turn = made.turn.back();
        Kind[] home = new Kind[n];
        Map<Kind, Kind> turned = new IdentityHashMap<>();
        for (int i = ok.nextSetBit(0); i >= 0; i = ok.nextSetBit(i + 1)) {
            home[i] = turned.computeIfAbsent(Kind.of(batch.peek(cells.x[i], cells.y[i], cells.z[i])), turn::of);
        }
        // qui est arrivé là d'où ce bloc est parti, et qui est parti de là où il est arrivé
        Map<Long, Integer> arrived = new HashMap<>(n * 2), left = new HashMap<>(n * 2);
        for (int i = 0; i < n; i++) {
            arrived.put(cells.key(i), i);
            left.put(source.key(i), i);
        }
        Deque<Integer> stay = new ArrayDeque<>();
        for (int i = 0; i < n; i++) {
            int x = source.x[i], y = source.y[i], z = source.z[i], half = half(made, halves, i);
            boolean free = arrived.containsKey(source.key(i)) || Kind.of(batch.peek(x, y, z)).replaceable;
            if (!ok.get(i) || !free || half == -2 || !m.area.contains(x, z) || zones.config().isProtected(world, x, y, z)) {
                ok.clear(i);
                stay.add(i);
            } else if (home[i].tall() > 0 && ZoneManager.occupied(m.bodies, x, y, z)) {
                // il s'écarte et recommence : sans ce bloc-là, ce qui revient aurait un trou pour toujours
                return Plan.without(m, null, "undo-standing", ZoneEditor.Stop.REFUSED);
            }
        }
        // un bloc qui reste garde sa case : celui qui en venait reste aussi, et de proche en proche
        for (Integer i; (i = stay.poll()) != null; ) {
            int half = half(made, halves, i);
            Integer behind = Kind.of(batch.peek(cells.x[i], cells.y[i], cells.z[i])).replaceable ? null : left.get(cells.key(i));
            for (int j : new int[] {half, behind == null ? -1 : behind}) {
                if (j >= 0 && ok.get(j)) {
                    ok.clear(j);
                    stay.add(j);
                }
            }
        }
        Positions before = new Positions(2 * n), now = new Positions(2 * n);
        LongSet back = new LongSet(n);
        for (int i = ok.nextSetBit(0); i >= 0; i = ok.nextSetBit(i + 1)) {
            back.add(source.key(i));
        }
        for (int i = ok.nextSetBit(0); i >= 0; i = ok.nextSetBit(i + 1)) {
            if (!back.contains(cells.key(i))) {
                before.add(cells.x[i], cells.y[i], cells.z[i], Kind.of(batch.peek(cells.x[i], cells.y[i], cells.z[i])));
                now.add(cells.x[i], cells.y[i], cells.z[i], cells.kind[i]);
            }
        }
        for (int i = ok.nextSetBit(0); i >= 0; i = ok.nextSetBit(i + 1)) {
            before.add(source.x[i], source.y[i], source.z[i], Kind.of(batch.peek(source.x[i], source.y[i], source.z[i])));
            now.add(source.x[i], source.y[i], source.z[i], home[i]);
        }
        return ready(m, batch, 0, ZoneEditor.Stop.NONE, before, now, ok.cardinality(), Map.of());
    }

    private Plan ready(Means m, BlockBatch batch, int start, ZoneEditor.Stop stop, Positions before, Positions now, int blocks, Map<ItemStack, Integer> items) {
        LongSet filled = new LongSet(before.size);
        Map<Material, Integer> counts = new EnumMap<>(Material.class);
        for (int i = 0; i < before.size; i++) {
            Kind old = before.kind[i], put = now.kind[i];
            if (!batch.set(before.x[i], before.y[i], before.z[i], put.state)) {
                throw new IllegalStateException(old + " ne se change pas en " + put);
            }
            if (put.tall() > 0 && pose.data.source != null) {
                filled.add(before.key(i));
            }
            if (!old.replaceable) {
                counts.merge(old.material, -old.islandAmount, Integer::sum);
            }
            if (!put.replaceable) {
                counts.merge(put.material, put.islandAmount, Integer::sum);
            }
        }
        Joints.connect(batch, now, now.size, i -> now.kind[i].joins);
        batch.prepare();
        counts.values().removeIf(amount -> amount == 0);
        return new Plan(m, null, null, batch, start, stop, before, now, filled, blocks, items, counts, now.chunks(), before.keys());
    }

    // ------------------------------------------------------------------ d'un coup

    private ZoneEditor.Result apply(Plan p, Island island) {
        if (p.failure != null) {
            zones.plugin().getLogger().log(Level.SEVERE, "BuildStick : un modèle n'a pas pu se défaire", p.failure);
            done = true;
            return nothing(ZoneEditor.Stop.ERROR);
        }
        if (p.refusal != null) {
            return refused(zones.text(p.refusal));
        }
        if (p.blocks > 0 && (p.means.island != island || zones.standing(p.filled, world, island, player) || !p.batch.commit(() -> true))) {
            if (++refused >= TRIES) {
                return refused(zones.text("blocks-moving"));
            }
            ask(island);
            return nothing(ZoneEditor.Stop.NONE);
        }
        done = true;
        if (p.blocks == 0 && p.stop == ZoneEditor.Stop.ROOM) {
            // il pourra la défaire quand il aura de la place
            return nothing(p.stop);
        }
        // ces cases ne se déferont pas une seconde fois
        zones.undoable.claim(pose, p.start);
        pose.data.cut(p.start);
        if (p.blocks == 0) {
            return nothing(p.stop);
        }
        changed = p.blocks;
        given = p.given;
        zones.pockets.give(player, p.given);
        zones.tally(island).add(p.counts);
        if (pose.data.source != null) {
            zones.occupied(island, world, p.chunks);
        }
        zones.tell(player, world, p.before, p.now);
        return new ZoneEditor.Result(ZoneEditor.Action.SET, p.blocks, 0, p.keys, p.stop, null);
    }

    @Override
    public void settle() {
        zones.settle();
    }

    @Override
    public void end() {
        settle();
        zones.logUndo(player, pose.data.source == null ? "copié" : "déplacé", changed, all, Map.of(), given);
    }
}

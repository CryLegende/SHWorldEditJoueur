package org.Cry_Legende.sHWorldEditJoueur.managers;

import com.bgsoftware.superiorskyblock.api.island.Island;
import net.kyori.adventure.text.Component;
import org.Cry_Legende.sHWorldEditJoueur.config.ConfigManager;
import org.Cry_Legende.sHWorldEditJoueur.hooks.PagesHook;
import org.Cry_Legende.sHWorldEditJoueur.utils.Kind;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bxteam.divinemc.block.BlockBatch;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;

/** Une action qui se défait d'un coup, préparée à côté du serveur comme {@link SwapEdit}. Seulement si aucun de ses blocs ne garde quoi que ce soit ({@link Done#plain}). */
final class SwapUndo implements ZoneEditor.Edit {

    private final ZoneManager zones;
    private final Player player;
    private final UndoLedger.Pose<Done> pose;
    private final World world;
    private final ZoneEditor.Action action;
    private final int all;

    private volatile Plan plan;
    private boolean asked, done;
    private int refused, changed;
    private ZoneManager.Undo rest;
    private Map<ItemStack, Integer> taken = Map.of(), given = Map.of();

    /** {@code room} : combien il peut encore recevoir du bloc qu'il avait posé. */
    private record Means(Island island, ZoneManager.Area area, Stock stock, int room) {
    }

    /**
     * @param refusal  on ne peut pas la défaire maintenant (clé de message)
     * @param asks     les objets à compter dans toutes ses pages, null : ce qu'il porte suffit
     * @param start    la première case qui revient : celles d'avant attendent qu'il ait leurs objets
     * @param before   les cases qui reviennent, avec ce que l'action y avait mis ; {@code wanted} : avec ce qui y revient
     * @param old      combien de vieux blocs reviennent
     * @param wet      l'eau et la lave qu'elle réveille ({@link Fluids})
     */
    private record Plan(Means means, Throwable failure, String refusal, List<ItemStack> asks, BlockBatch batch, int start, ZoneEditor.Stop stop, Map<ItemStack, Integer> taken,
                        Map<ItemStack, Integer> given, Map<Material, Integer> counts, long[] chunks, Positions before, Positions wanted, long[] keys, int old, long[] wet) {
        static Plan without(Means means, Throwable failure, String refusal, List<ItemStack> asks) {
            return new Plan(means, failure, refusal, asks, null, 0, ZoneEditor.Stop.ERROR, null, null, null, null, null, null, null, 0, null);
        }
    }

    SwapUndo(ZoneManager zones, Player player, UndoLedger.Pose<Done> pose, World world) {
        this.zones = zones;
        this.player = player;
        this.pose = pose;
        this.world = world;
        action = pose.data.action;
        all = zones.undoable.size(pose);
    }

    @Override
    public void prepare() {
        zones.requireMainThread();
        Island island = asked || done || rest != null || !zones.undoable.followed(pose) ? null : zones.island(player);
        if (island != null && zones.undoRefusal(player, world, island, pose) == null) {
            ask(island, null);
        }
    }

    @Override
    public boolean waits() {
        return !done && rest == null && (asked && plan == null || !zones.undoable.followed(pose));
    }

    @Override
    public boolean done() {
        return done;
    }

    @Override
    public ZoneEditor.Result step(int count) {
        zones.requireMainThread();
        if (done) {
            return ZoneManager.nothing(action, ZoneEditor.Stop.NONE);
        }
        if (rest != null) {
            return oneByOne(count);
        }
        Island island = zones.island(player);
        Component refusal = zones.undoRefusal(player, world, island, pose);
        if (refusal != null) {
            return refused(refusal);
        }
        Plan p = plan;
        if (p == null) {
            if (!asked && zones.undoable.followed(pose)) {
                ask(island, null);
            }
            return ZoneManager.nothing(action, ZoneEditor.Stop.NONE);
        }
        plan = null;
        asked = false;
        try {
            return apply(p, island, count);
        } catch (RuntimeException e) {
            done = true;
            return zones.failed(player, world, action, e);
        }
    }

    private ZoneEditor.Result refused(Component refusal) {
        done = true;
        return new ZoneEditor.Result(action, 0, 0, ZoneManager.NO_CELLS, ZoneEditor.Stop.REFUSED, refusal);
    }

    private void ask(Island island, Stock.Pages pages) {
        // des blocs remplacés s'échangent contre les siens : la place se fait toute seule
        int room = action == ZoneEditor.Action.SET && pose.data.template != null ? zones.pockets.pages.freeSpace(player, pose.data.template) : Integer.MAX_VALUE;
        Means means = new Means(island, ZoneManager.Area.of(island), Stock.of(player, pages), room);
        asked = true;
        if (!zones.aside(() -> {
            try {
                plan = plan(means);
            } catch (RuntimeException | LinkageError e) {
                plan = Plan.without(means, e, null, null);
            }
        })) {
            done = true;
        }
    }

    // ------------------------------------------------------------------ sur l'autre fil

    private Plan plan(Means m) {
        ConfigManager config = zones.config();
        Done made = pose.data;
        Positions cells = made.cells;
        BlockBatch batch = BlockBatch.of(world);
        for (int i = 0; i < cells.size; i++) {
            if (batch.peek(cells.x[i], cells.y[i], cells.z[i]) == BlockBatch.UNKNOWN) {
                return Plan.without(m, null, "undo-too-far", null);
            }
        }
        BitSet intact = new BitSet(cells.size);
        for (int i : zones.undoable.still(pose, 0)) {
            int x = cells.x[i], y = cells.y[i], z = cells.z[i];
            Kind now = Kind.of(batch.peek(x, y, z));
            boolean same = action == ZoneEditor.Action.REMOVE ? now.replaceable : now.stillAsPlaced(made.placed.get(cells.kind[i]));
            if (same && zones.isPlain(now) && m.area.contains(x, z) && !made.lost.get(i) && !config.isProtected(world, x, y, z)) {
                intact.set(i);
            }
        }

        // Ce que le joueur a encore des objets rendus par les blocs à remettre. S'il en manque, on s'arrête là : le reste attend qu'il aille les chercher
        List<int[]> groups = ZoneManager.groups(made, intact);
        Map<ItemStack, Integer> needed = ZoneManager.needed(made, groups), purse = new HashMap<>(needed);
        purse.replaceAll((item, amount) -> m.stock.owned(item));
        int first = ZoneManager.affordable(made, groups, purse), start = 0;
        if (first > 0 && m.stock.pages() == null && PagesHook.present()) {
            return Plan.without(m, null, null, new ArrayList<>(needed.keySet()));
        }
        // Ses blocs à lui qui ne tiendraient pas dans ses pages attendent aussi : une tour ne tombe pas à ses pieds
        int fits = ZoneManager.fitting(made, groups, m.room);
        ZoneEditor.Stop stop = fits > first ? ZoneEditor.Stop.ROOM : first > 0 ? ZoneEditor.Stop.BLOCKS : ZoneEditor.Stop.NONE;
        first = Math.max(first, fits);
        if (first > 0) {
            if (first == groups.size()) {
                return new Plan(m, null, null, null, null, -1, stop, null, null, null, null, null, null, null, 0, null);
            }
            int[] before = groups.get(first - 1);
            start = before[before.length - 1] + 1;
            groups = groups.subList(first, groups.size());
            needed = ZoneManager.needed(made, groups);
        }
        return ready(m, batch, cells.only(groups.stream().flatMapToInt(Arrays::stream).toArray()), start, stop, needed);
    }

    private Plan ready(Means m, BlockBatch batch, Positions wanted, int start, ZoneEditor.Stop stop, Map<ItemStack, Integer> needed) {
        Done made = pose.data;
        for (int i = 0; i < wanted.size; i++) {
            batch.set(wanted.x[i], wanted.y[i], wanted.z[i], wanted.kind[i].state);
        }
        Joints.connect(batch, wanted, wanted.size, true);
        batch.prepare();

        Map<Material, Integer> counts = new EnumMap<>(Material.class);
        int old = 0;
        for (Map.Entry<Kind, Integer> e : wanted.kinds().entrySet()) {
            Kind back = e.getKey();
            if (made.template != null) {
                Kind left = made.placed.get(back);
                counts.merge(left.material, -e.getValue() * left.islandAmount, Integer::sum);
            }
            if (made.tookDown(back) || made.addedTo(back)) {
                old += e.getValue();
                counts.merge(back.material, e.getValue() * back.islandAmount, Integer::sum);
            }
        }
        Map<ItemStack, Integer> given = made.template == null || wanted.size == 0 ? Map.of() : Map.of(made.template, made.price(wanted));
        Positions before = wanted.with(made.placed::get);
        return new Plan(m, null, null, null, batch, start, stop, needed, given, counts, old == 0 ? new long[0] : wanted.chunks(), before, wanted, wanted.keys(), old,
            Fluids.around(Copier.look(batch), before, wanted));
    }

    // ------------------------------------------------------------------ d'un coup

    private ZoneEditor.Result apply(Plan p, Island island, int count) {
        if (p.failure != null) {
            zones.plugin().getLogger().log(Level.SEVERE, "BuildStick : une action n'a pas pu se défaire d'un coup, elle se défait bloc par bloc", p.failure);
            return slices(count);
        }
        if (p.refusal != null) {
            return refused(zones.text(p.refusal));
        }
        if (p.asks != null) {
            ask(island, zones.pockets.pages(player, p.asks, List.of()));
            return ZoneManager.nothing(action, ZoneEditor.Stop.NONE);
        }
        if (p.batch == null) {
            done = true;
            return ZoneManager.nothing(action, p.stop);
        }
        if (p.means.island != island || !p.batch.commit(() -> pay(p))) {
            if (++refused >= SwapEdit.TRIES) {
                return slices(count);
            }
            ask(island, null);
            return ZoneManager.nothing(action, ZoneEditor.Stop.NONE);
        }

        done = true;
        // ces cases ne se déferont pas une seconde fois
        zones.undoable.claim(pose, p.start);
        pose.data.cut(p.start);
        if (p.wanted.size == 0) {
            return ZoneManager.nothing(action, p.stop);
        }
        changed = p.wanted.size;
        taken = p.taken;
        given = p.given;
        zones.pockets.give(player, p.given);
        zones.tally(island).add(p.counts);
        zones.occupied(island, world, p.chunks);
        zones.tell(player, world, p.before, p.wanted);
        zones.fluids.wake(world, p.wet);
        return new ZoneEditor.Result(action, p.wanted.size, pose.data.template == null ? 0 : p.old, p.keys, p.stop, null);
    }

    /** Les objets que les vieux blocs avaient rendus sortent de chez lui. S'il en manque, rien n'est pris. */
    private boolean pay(Plan p) {
        Map<ItemStack, Integer> out = new HashMap<>();
        for (Map.Entry<ItemStack, Integer> e : p.taken.entrySet()) {
            int got = zones.pockets.take(player, e.getKey(), e.getValue());
            out.put(e.getKey(), got);
            if (got < e.getValue()) {
                zones.pockets.give(player, out);
                return false;
            }
        }
        return true;
    }

    private ZoneEditor.Result slices(int count) {
        rest = zones.undoSlices(player, pose);
        return oneByOne(count);
    }

    private ZoneEditor.Result oneByOne(int count) {
        ZoneEditor.Result r = rest.step(count);
        done = rest.done();
        return r;
    }

    @Override
    public void settle() {
        if (rest != null) {
            rest.settle();
        } else {
            zones.settle();
        }
    }

    @Override
    public void end() {
        if (rest != null) {
            rest.end();
        } else {
            settle();
            zones.logUndo(player, action, changed, all, taken, given);
        }
    }
}

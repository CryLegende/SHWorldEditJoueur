package org.Cry_Legende.sHWorldEditJoueur.managers;

import com.bgsoftware.superiorskyblock.api.island.Island;
import net.kyori.adventure.text.Component;
import org.Cry_Legende.sHWorldEditJoueur.config.ConfigManager;
import org.Cry_Legende.sHWorldEditJoueur.hooks.PagesHook;
import org.Cry_Legende.sHWorldEditJoueur.utils.Kind;
import org.Cry_Legende.sHWorldEditJoueur.utils.LongSet;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.bxteam.divinemc.block.BlockBatch;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;

/**
 * Une action préparée à côté du serveur, et faite d'un coup. Lire les cases, voir ce que le joueur peut en changer, relier clôtures et murets, compter ce que
 * l'île y gagne : un autre fil s'en charge, sur une copie. Le fil principal vérifie que rien de cela n'a bougé, prend les objets, échange, rend les autres. Il
 * y passe le même temps pour dix blocs et pour dix mille.
 *
 * <p>Un bloc à changer, ou les objets du joueur, ont bougé entre-temps : tout recommence. Au bout de {@link #TRIES} fois, les blocs se changent un par un
 * ({@link ZoneManager#slices}). Un par un aussi, à la fin, ceux qui gardent quelque chose : coffres, panneaux, têtes, blocs où un autre plugin a des données.
 */
final class SwapEdit implements ZoneEditor.Edit {

    static final int TRIES = 3;

    private final ZoneManager zones;
    private final Player player;
    private final ZoneEditor.Action action;
    private final World world;
    private final long[] cells;
    private final Material type;
    private final Kind placed;
    private final Component invalid;
    private final int most;

    /** Ce que l'autre fil a préparé, null tant qu'il y travaille. */
    private volatile Plan plan;
    private boolean asked, done;
    private int refused;
    /** Ce qui se change un par un. */
    private ZoneManager.Change rest;

    private int changed, replaced;
    private final Map<ItemStack, Integer> returned = Blocks.items();
    private UndoLedger.Pose<Done> pose;

    /** Ce que le fil principal sait au moment de demander. */
    private record Means(Island island, ZoneManager.Area area, List<BoundingBox> bodies, Stock stock, int limit) {
    }

    /**
     * Une action prête.
     *
     * @param failure   l'autre fil a échoué : rien d'autre n'est rempli
     * @param count     blocs qu'elle change, {@code old} : ceux dont un bloc s'en va
     * @param kinds     les objets que ces blocs rendent, sans leur nombre
     * @param filled    les cases où un bloc apparaît : personne ne doit s'y tenir
     * @param counts    ce que l'île gagne et perd, par matériau
     * @param chunks    ceux où elle pose
     * @param rest      les cases à changer une par une
     */
    private record Plan(Means means, Throwable failure, BlockBatch batch, int count, int old, ZoneEditor.Stop stop, List<ItemStack> kinds, Map<ItemStack, Integer> drops,
                        LongSet filled, Map<Material, Integer> counts, long[] chunks, Done done, Positions now, long[] keys, long[] rest) {
        static Plan failed(Means means, Throwable failure) {
            return new Plan(means, failure, null, 0, 0, ZoneEditor.Stop.ERROR, List.of(), Map.of(), null, Map.of(), null, null, null, null, null);
        }
    }

    SwapEdit(ZoneManager zones, Player player, ZoneEditor.Action action, World world, long[] cells, Material type, Kind placed, Component invalid, int most) {
        this.zones = zones;
        this.player = player;
        this.action = action;
        this.world = world;
        this.cells = cells;
        this.type = type;
        this.placed = placed;
        this.invalid = invalid;
        this.most = most;
    }

    @Override
    public void prepare() {
        zones.requireMainThread();
        Island island = asked || done || rest != null || invalid != null ? null : zones.island(player);
        if (island != null && zones.refusal(player, world, island) == null) {
            ask(island, null);
        }
    }

    @Override
    public boolean waits() {
        return !done && rest == null && asked && plan == null;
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
        Component refusal = invalid != null ? invalid : zones.refusal(player, world, island);
        if (refusal != null) {
            done = true;
            return new ZoneEditor.Result(action, 0, 0, ZoneManager.NO_CELLS, ZoneEditor.Stop.REFUSED, refusal);
        }
        Plan p = plan;
        if (p == null) {
            if (!asked) {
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

    private void ask(Island island, Stock.Pages pages) {
        Means means = new Means(island, ZoneManager.Area.of(island), action == ZoneEditor.Action.REMOVE ? List.of() : zones.bodies(world, island), Stock.of(player, pages), most);
        asked = true;
        if (!zones.aside(() -> {
            try {
                plan = plan(means);
            } catch (RuntimeException | LinkageError e) {
                plan = Plan.failed(means, e);
            }
        })) {
            done = true;
        }
    }

    // ------------------------------------------------------------------ sur l'autre fil

    private Plan plan(Means m) {
        ConfigManager config = zones.config();
        Set<Material> banned = config.getBannedCut();
        Material item = ZoneManager.itemOf(type);
        BlockBatch batch = BlockBatch.of(world);
        LongSet seen = new LongSet(cells.length + 2);
        BitSet withNext = new BitSet();
        Positions targets = new Positions(Math.min(cells.length, m.limit) + 2);
        long[] rest = new long[cells.length];
        int left = 0;
        for (long cell : cells) {
            if (targets.size > m.limit) {
                break;
            }
            int x = ZoneEditor.x(cell), y = ZoneEditor.y(cell), z = ZoneEditor.z(cell);
            int state = m.area.contains(x, z) ? batch.peek(x, y, z) : BlockBatch.UNKNOWN;
            Kind kind = state == BlockBatch.UNKNOWN ? null : Kind.of(state);
            if (!ZoneManager.matches(action, kind, item, banned) || config.isProtected(world, x, y, z)
                || !ZoneManager.takesDown(action, kind) && ZoneManager.occupied(m.bodies, x, y, z) || !seen.add(cell)) {
                continue;
            }
            if (!zones.isPlain(kind)) {
                rest[left++] = cell;
                continue;
            }
            if (!kind.twoPart) {
                targets.add(x, y, z, kind);
                continue;
            }
            // Comme quand on casse à la main : l'autre moitié part avec, même hors de la zone
            int px = x + kind.partnerDx, py = y + kind.partnerDy, pz = z + kind.partnerDz;
            int half = m.area.contains(px, pz) ? batch.peek(px, py, pz) : BlockBatch.UNKNOWN;
            Kind other = half == BlockBatch.UNKNOWN ? null : Kind.of(half);
            boolean pair = other != null && kind.twins(other) && !config.isProtected(world, px, py, pz);
            if (pair && !zones.isPlain(other)) {
                rest[left++] = cell;
                continue;
            }
            targets.add(x, y, z, kind);
            if (pair && seen.add(ZoneEditor.pack(px, py, pz))) {
                withNext.set(targets.size - 1);
                targets.add(px, py, pz, other);
            }
        }

        List<ItemStack> kinds = new ArrayList<>();
        ZonePlan z = zones.plan(action, targets, withNext, m.limit, m.stock, placed == null ? null : new ItemStack(placed.material), placed == null ? 0 : placed.cutItems, kinds);
        return ready(m, batch, targets, z, kinds, Arrays.copyOf(rest, left));
    }

    private Plan ready(Means m, BlockBatch batch, Positions targets, ZonePlan z, List<ItemStack> kinds, long[] rest) {
        int n = targets.size = z.count();
        Map<Kind, Kind> after = new IdentityHashMap<>();
        LongSet filled = new LongSet(action == ZoneEditor.Action.REMOVE ? 0 : n);
        for (int i = 0; i < n; i++) {
            Kind before = targets.kind[i], now = after.computeIfAbsent(before, b -> ZoneManager.after(placed, b));
            batch.set(targets.x[i], targets.y[i], targets.z[i], now.state);
            if (!ZoneManager.takesDown(action, before)) {
                filled.add(targets.key(i));
            }
        }
        if (n > 0) {
            Joints.connect(batch, targets, n, placed != null && placed.joins);
        }
        batch.prepare();

        Map<ItemStack, Integer> drops = Blocks.items();
        Map<Material, Integer> counts = new EnumMap<>(Material.class);
        Map<Material, List<ItemStack>> returns = new EnumMap<>(Material.class);
        int old = 0;
        for (Map.Entry<Kind, Integer> e : targets.kinds().entrySet()) {
            Kind before = e.getKey();
            int amount = e.getValue();
            if (ZoneManager.takesDown(action, before)) {
                old += amount;
                counts.merge(before.material, -amount * before.islandAmount, Integer::sum);
                List<ItemStack> items = returns.computeIfAbsent(before.material, zones.blocks::dropsOf);
                if (before.cutItems > 0) {
                    items.forEach(drop -> drops.merge(drop.asOne(), drop.getAmount() * before.cutItems * amount, Integer::sum));
                }
            }
            if (placed != null) {
                Kind now = after.get(before);
                counts.merge(now.material, amount * now.islandAmount, Integer::sum);
            }
        }
        Done done = new Done(action, m.island, targets, placed == null ? null : new ItemStack(placed.material), after, placed == null ? 0 : placed.cutItems, returns, new BitSet(), true);
        return new Plan(m, null, batch, n, old, z.stop(), kinds, drops, filled, counts, placed == null ? new long[0] : targets.chunks(), done, targets.with(after::get), targets.keys(), rest);
    }

    // ------------------------------------------------------------------ d'un coup

    private ZoneEditor.Result apply(Plan p, Island island, int count) {
        if (p.failure != null) {
            zones.plugin().getLogger().log(Level.SEVERE, "BuildStick : une zone n'a pas pu se préparer à côté, elle se fait bloc par bloc", p.failure);
            return slices(cells, count);
        }
        if (p.means.island != island) {
            return again(island, p, count);
        }
        if ((p.stop == ZoneEditor.Stop.BLOCKS || p.stop == ZoneEditor.Stop.ROOM) && p.means.stock.pages() == null && PagesHook.present()) {
            // ce qu'il porte ne suffit pas : ses autres pages, peut-être
            ask(island, zones.pockets.pages(player, p.done.template == null ? List.of() : List.of(p.done.template), p.kinds));
            return ZoneManager.nothing(action, ZoneEditor.Stop.NONE);
        }
        if (p.count == 0) {
            if (p.rest.length > 0) {
                return slices(p.rest, count);
            }
            done = true;
            return ZoneManager.nothing(action, p.stop);
        }
        if (standing(p.filled, island) || !p.batch.commit(() -> pay(p))) {
            return again(island, p, count);
        }

        // Blocs et objets sont justes : une panne d'ici à la fin n'enlèverait rien au joueur
        changed += p.count;
        replaced += placed == null ? 0 : p.old;
        zones.pockets.give(player, p.drops);
        p.drops.forEach((item, amount) -> returned.merge(item, amount, Integer::sum));
        zones.tally(island).add(p.counts);
        zones.occupied(island, world, p.chunks);
        pose = zones.remember(player, world, pose, p.done, p.keys);
        zones.tell(player, world, p.done.cells, p.now);
        if (p.stop == ZoneEditor.Stop.NONE && p.rest.length > 0 && changed < most) {
            rest = zones.slices(player, action, world, p.rest, type, placed, most - changed);
            rest.after(changed, replaced, returned, pose);
        } else {
            done = true;
        }
        return new ZoneEditor.Result(action, p.count, placed == null ? 0 : p.old, p.keys, p.stop, null);
    }

    /** Quelqu'un se tient maintenant où un bloc apparaîtrait. */
    private boolean standing(LongSet filled, Island island) {
        if (action == ZoneEditor.Action.REMOVE) {
            return false;
        }
        for (BoundingBox body : zones.bodies(world, island)) {
            for (int x = (int) Math.floor(body.getMinX()); x < body.getMaxX(); x++) {
                for (int y = (int) Math.floor(body.getMinY()); y < body.getMaxY(); y++) {
                    for (int z = (int) Math.floor(body.getMinZ()); z < body.getMaxZ(); z++) {
                        if (filled.contains(ZoneEditor.pack(x, y, z))) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    /** Les objets à poser sortent de chez lui, juste avant que les blocs ne changent. S'il en manque, rien n'est pris. */
    private boolean pay(Plan p) {
        if (p.done.template == null) {
            return true;
        }
        int price = p.count * p.done.perBlock, taken = zones.pockets.take(player, p.done.template, price);
        if (taken == price) {
            return true;
        }
        zones.pockets.give(player, p.done.template, taken);
        return false;
    }

    private ZoneEditor.Result again(Island island, Plan p, int count) {
        if (++refused >= TRIES) {
            return slices(cells, count);
        }
        ask(island, p.means.stock.pages() == null ? null : zones.pockets.pages(player, p.means.stock.pages().asked(), p.kinds));
        return ZoneManager.nothing(action, ZoneEditor.Stop.NONE);
    }

    private ZoneEditor.Result slices(long[] cells, int count) {
        rest = zones.slices(player, action, world, cells, type, placed, most - changed);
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
            zones.log(player, action, changed, replaced, type, returned);
        }
    }
}

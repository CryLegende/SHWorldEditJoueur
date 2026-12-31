package org.Cry_Legende.sHWorldEditJoueur.managers;

import com.bgsoftware.superiorskyblock.api.island.Island;
import net.kyori.adventure.text.Component;
import org.Cry_Legende.sHWorldEditJoueur.hooks.PagesHook;
import org.Cry_Legende.sHWorldEditJoueur.managers.Copier.Room;
import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneManager.Area;
import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneManager.Whole;
import org.Cry_Legende.sHWorldEditJoueur.utils.Kind;
import org.Cry_Legende.sHWorldEditJoueur.utils.LongSet;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.bxteam.divinemc.block.BlockBatch;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;

/**
 * Un modèle posé d'un coup, préparé à côté du serveur comme un {@link SwapEdit}.
 *
 * <p><b>Copié</b>, il ne se met que dans les cases libres, et chaque bloc se paie avec un objet du joueur : ceux qui lui manquent attendent un autre clic.
 * <b>Déplacé</b>, il ne coûte rien et ne rend rien : ses blocs partent d'ici et arrivent là dans le même échange, avec tout ce qu'on y voit. Si un seul ne trouve pas sa
 * place, aucun ne part.
 */
public final class Paste implements ZoneEditor.Edit {

    private static final int TRIES = 5;
    private static final int[][] AROUND = {{0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {1, 0, 0}, {-1, 0, 0}};

    /**
     * Pourquoi une partie ne s'est pas faite.
     *
     * @param here    blocs qui étaient déjà là
     * @param blocked cases qui ont un autre bloc, ou un joueur, ou où le bloc ne tiendrait pas ; {@code outside} : hors de l'île ou du monde
     * @param missing les objets qui lui manquent
     * @param worn    le BuildStick n'a plus assez de blocs
     * @param far     une partie de ce qui se déplace, ou de sa place, est trop loin de tout joueur pour se lire
     * @param total   blocs qu'il fallait poser ou déplacer
     * @param taken   parmi {@code blocked}, les cases d'une copie où quelqu'un se tient : elles se libéreront
     */
    public record Report(int here, int blocked, int outside, Map<Material, Integer> missing, boolean worn, boolean far, int total, int taken) {
        static final Report NONE = new Report(0, 0, 0, Map.of(), false, false, 0, 0);
    }

    private final ZoneManager zones;
    private final Player player;
    private final World world;
    private final Model model;
    private final Turn turn;
    private final int[] corner;
    /** D'où viennent ses blocs, null s'il est copié. */
    private final Copier.From from;
    private final int most;
    private final boolean more;

    private volatile Plan plan;
    private boolean asked, done;
    private int refused, changed;
    private Report report = Report.NONE;
    private Map<ItemStack, Integer> paid = Map.of();

    /**
     * @param followers pour un déplacement, les blocs que d'autres plugins font suivre
     * @param whole     pour un déplacement, les blocs à contenu qui partent
     */
    private record Means(Island island, Area area, List<BoundingBox> bodies, Stock stock, int limit, Followers followers, Whole whole) {
    }

    /**
     * @param batch  les cases qui changent, null s'il n'y en a pas
     * @param filled celles où l'on ne pourrait plus se tenir
     * @param blocks combien de blocs se posent ou se déplacent
     * @param wet    l'eau et la lave que cela réveille ({@link Fluids})
     */
    private record Plan(Means means, Throwable failure, BlockBatch batch, Report report, LongSet filled, int blocks, Map<ItemStack, Integer> price, Map<ItemStack, Integer> drops,
                        Map<Material, Integer> counts, long[] chunks, Done done, long[] keys, Followers.Trip trip, long[] wet) {
        static Plan nothing(Means means, Throwable failure, Report report) {
            return new Plan(means, failure, null, report, null, 0, null, null, null, null, null, null, null, null);
        }
    }

    Paste(ZoneManager zones, Player player, World world, Model model, Turn turn, int[] corner, Copier.From from, int most, boolean more) {
        this.zones = zones;
        this.player = player;
        this.world = world;
        this.model = model;
        this.turn = turn;
        this.corner = corner.clone();
        this.from = from;
        this.most = most;
        this.more = more;
    }

    /** À lire une fois finie. */
    public Report report() {
        return report;
    }

    /** Ce qu'il faut faire avancer pour qu'elle se fasse : un déplacement enlève aussi ce qui ne tenait qu'aux blocs partis ({@link Falls}). */
    public ZoneEditor.Edit whole() {
        return from == null ? this : new Falls(zones, player, world, ZoneEditor.Action.SET, from.taken().cells(), this, false);
    }

    @Override
    public void prepare() {
        zones.requireMainThread();
        Island island = asked || done ? null : zones.island(player);
        if (island != null && zones.refusal(player, world, island) == null) {
            ask(island, null);
        }
    }

    @Override
    public boolean waits() {
        return !done && asked && plan == null;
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
        Component refusal = zones.refusal(player, world, island);
        if (refusal != null) {
            return refused(refusal);
        }
        Plan p = plan;
        if (p == null) {
            if (!asked) {
                ask(island, null);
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

    private void ask(Island island, Stock.Pages pages) {
        // personne ne se retrouve dans un mur, lui compris
        List<BoundingBox> bodies = zones.bodies(world, island, player);
        BoundingBox own = ZoneManager.body(player);
        if (own != null) {
            bodies.add(own);
        }
        asked = true;
        if (from == null) {
            prepare(new Means(island, Area.of(island), bodies, Stock.of(player, pages), most, Followers.NONE, Whole.NONE));
            return;
        }
        Followers followers = Followers.of(zones, player, world, ZoneManager.box(from.first(), from.last()));
        zones.whole(world, from.tiles(), zones::tied, whole -> prepare(new Means(island, Area.of(island), bodies, null, most, followers, whole)));
    }

    private void prepare(Means means) {
        if (!zones.aside(() -> {
            try {
                plan = from == null ? copy(means) : move(means);
            } catch (RuntimeException | LinkageError e) {
                plan = Plan.nothing(means, e, Report.NONE);
            }
        })) {
            done = true;
        }
    }

    // ------------------------------------------------------------------ sur l'autre fil

    /** Ce qu'il faut pour poser les blocs d'une copie, un par un, tant qu'il a de quoi. */
    private final class Bill {
        final Means m;
        final BlockBatch batch = BlockBatch.of(world);
        final Copier.Look look = Copier.look(batch);
        final Set<Material> banned = zones.config().getBannedCut();
        final Map<Material, int[]> purse = new EnumMap<>(Material.class);
        final Map<Material, Integer> missing = new EnumMap<>(Material.class);
        final Positions before = new Positions(256), now = new Positions(256);
        /** Les cases qui viennent de se remplir. */
        final LongSet filled;
        final Map<Long, Kind> halves = new HashMap<>();
        final Positions blocks;
        /** Ce qui se copiait quand il l'a pris ne se copie peut-être plus : les réglages ont pu changer. */
        final Map<Kind, Boolean> allowed = new IdentityHashMap<>();
        int here, blocked, outside, taken;
        /** Quelqu'un se tient dans la case qu'on vient de regarder. */
        boolean crowded;
        boolean worn;

        Bill(Means m) {
            this.m = m;
            blocks = model.turned(turn).blocks;
            filled = new LongSet(blocks.size + 1);
            for (int i = 0; i < blocks.size; i++) {
                if (blocks.kind[i].twoPart) {
                    halves.put(blocks.key(i), blocks.kind[i]);
                }
            }
        }

        /** Rend faux si le bloc n'a pas encore de quoi tenir. {@code last} : on ne l'attend plus. */
        boolean put(int i, boolean last) {
            Kind put = blocks.kind[i];
            int x = corner[0] + blocks.x[i], y = corner[1] + blocks.y[i], z = corner[2] + blocks.z[i];
            crowded = false;
            Room room = room(x, y, z, put);
            Kind half = null;
            int hx = x + put.partnerDx, hy = y + put.partnerDy, hz = z + put.partnerDz;
            if (put.twoPart) {
                half = halves.get(Positions.pack(blocks.x[i] + put.partnerDx, blocks.y[i] + put.partnerDy, blocks.z[i] + put.partnerDz));
                Room other = half == null ? Room.BLOCKED : room(hx, hy, hz, half);
                room = room == Room.HERE && other == Room.HERE ? Room.HERE : room == Room.FREE && other == Room.FREE ? Room.FREE : room == Room.OUT || other == Room.OUT ? Room.OUT : Room.BLOCKED;
            }
            if (room != Room.FREE) {
                switch (room) {
                    case HERE -> here++;
                    case OUT -> outside++;
                    default -> {
                        blocked++;
                        taken += crowded ? 1 : 0;
                    }
                }
                return true;
            }
            if (!ZoneManager.holds(world, x, y, z, put) && !beside(x, y, z)) {
                if (last) {
                    blocked++;
                }
                return last;
            }
            if (before.size + (half == null ? 1 : 2) > m.limit) {
                worn = true;
                return true;
            }
            Kind there = look.at(x, y, z);
            List<Material> items = Blocks.paidWith(put);
            int price = put.cost(there);
            List<Material> lacks = items.stream().filter(item -> purse(item)[0] < price).toList();
            if (!lacks.isEmpty()) {
                lacks.forEach(item -> missing.merge(item, price, Integer::sum));
                return true;
            }
            items.forEach(item -> purse(item)[0] -= price);
            add(x, y, z, there, put);
            if (half != null) {
                add(hx, hy, hz, look.at(hx, hy, hz), half);
            }
            return true;
        }

        /** Combien il lui en reste. */
        private int[] purse(Material item) {
            return purse.computeIfAbsent(item, k -> new int[] {m.stock.owned(new ItemStack(k))});
        }

        private Room room(int x, int y, int z, Kind put) {
            Room room = zones.copier().room(look, world, m.area, banned, x, y, z, put, false);
            if (room != Room.FREE) {
                return room;
            }
            crowded = put.tall() > 0 && ZoneManager.occupied(m.bodies, x, y, z);
            return crowded || !allowed.computeIfAbsent(put, zones.blocks::copyable) ? Room.BLOCKED : Room.FREE;
        }

        private void add(int x, int y, int z, Kind there, Kind put) {
            before.add(x, y, z, there);
            now.add(x, y, z, put);
            filled.add(ZoneEditor.pack(x, y, z));
        }

        private boolean beside(int x, int y, int z) {
            return Paste.beside(filled, x, y, z);
        }
    }

    /** Un bloc qui arrive à côté le tiendra. */
    private static boolean beside(LongSet coming, int x, int y, int z) {
        for (int[] d : AROUND) {
            if (coming.contains(ZoneEditor.pack(x + d[0], y + d[1], z + d[2]))) {
                return true;
            }
        }
        return false;
    }

    private Plan copy(Means m) {
        Bill bill = new Bill(m);
        List<Integer> waiting = new ArrayList<>();
        for (int i = 0; i < bill.blocks.size && !bill.worn; i++) {
            Kind put = bill.blocks.kind[i];
            // la moitié haute d'une porte vient avec la basse
            if (!(put.twoPart && put.cutItems == 0) && !bill.put(i, false)) {
                waiting.add(i);
            }
        }
        // torches, tapis, échelles : ce qui les porte est peut-être là maintenant
        for (int size = -1; size != waiting.size() && !bill.worn; ) {
            size = waiting.size();
            waiting.removeIf(i -> bill.put(i, false));
        }
        for (int i : waiting) {
            if (!bill.worn) {
                bill.put(i, true);
            }
        }
        Report report = new Report(bill.here, bill.blocked, bill.outside, Model.sorted(bill.missing), bill.worn, false, model.size(), bill.taken);
        return ready(m, bill.batch, report, bill.before, bill.now, bill.before.size, null, null, Map.of(), Followers.Trip.none(bill.before, bill.now));
    }

    private Plan move(Means m) {
        BlockBatch batch = BlockBatch.of(world);
        Copier.Look look = Copier.look(batch);
        Set<Material> banned = zones.config().getBannedCut();
        Copier.Read read = zones.copier().read(look, world, m.area, from.first(), from.last(), true, Integer.MAX_VALUE, m.followers, m.whole.states().keySet());
        Positions source = read.blocks();
        int n = source.size, blocked = 0, outside = 0;
        int[] at = from.taken().at();
        LongSet leaving = new LongSet(n), coming = new LongSet(n);
        for (int i = 0; i < n; i++) {
            leaving.add(source.key(i));
        }
        Positions to = new Positions(n);
        Kind[] there = new Kind[n];
        Map<Kind, Kind> turned = new IdentityHashMap<>();
        boolean still = true;
        for (int i = 0; i < n; i++) {
            int rx = source.x[i] - at[0], rz = source.z[i] - at[2];
            int x = corner[0] + turn.x(rx, rz, model.sx, model.sz), y = corner[1] + source.y[i] - at[1], z = corner[2] + turn.z(rx, rz, model.sx, model.sz);
            Kind put = turned.computeIfAbsent(source.kind[i], turn::of);
            boolean freed = leaving.contains(ZoneEditor.pack(x, y, z));
            Room room = freed ? Room.FREE : zones.copier().room(look, world, m.area, banned, x, y, z, put, true);
            if (room == Room.OUT) {
                outside++;
            } else if (room != Room.FREE || put.tall() > 0 && ZoneManager.occupied(m.bodies, x, y, z)) {
                blocked++;
            }
            still &= x == source.x[i] && y == source.y[i] && z == source.z[i] && put == source.kind[i];
            there[i] = room == Room.OUT ? null : look.at(x, y, z);
            to.add(x, y, z, put);
            coming.add(to.key(i));
        }
        // une torche seule, partie sans son mur : rien ne la tiendrait
        for (int i = 0; !still && blocked + outside == 0 && i < n; i++) {
            if (!ZoneManager.holds(world, to.x[i], to.y[i], to.z[i], to.kind[i]) && !beside(coming, to.x[i], to.y[i], to.z[i])) {
                blocked++;
            }
        }
        Report report = new Report(still ? n : 0, blocked, outside, Map.of(), n > m.limit, read.apart(), n, 0);
        if (n == 0 || still || blocked + outside > 0 || n > m.limit || read.apart()) {
            return Plan.nothing(m, null, report);
        }
        Kind air = Kind.of(Material.AIR);
        Positions before = new Positions(2 * n), now = new Positions(2 * n), prior = new Positions(n);
        Map<Long, BlockState> whole = new HashMap<>();
        for (int i = 0; i < n; i++) {
            if (!coming.contains(source.key(i))) {
                before.add(source.x[i], source.y[i], source.z[i], source.kind[i]);
                now.add(source.x[i], source.y[i], source.z[i], air);
            }
        }
        for (int i = 0; i < n; i++) {
            before.add(to.x[i], to.y[i], to.z[i], there[i]);
            now.add(to.x[i], to.y[i], to.z[i], to.kind[i]);
            prior.add(to.x[i], to.y[i], to.z[i], !leaving.contains(to.key(i)) && there[i].replaceable ? there[i] : air);
            if (source.kind[i].tile) {
                whole.put(to.key(i), m.whole.states().get(source.key(i)));
            }
        }
        Done done = new Done(ZoneEditor.Action.SET, m.island, prior, to.kind, source, turn, m.followers.among(source));
        return ready(m, batch, report, before, now, n, done, leaving, whole, m.followers.trip(source, to, m.whole.rare(), before, now));
    }

    /**
     * Change ces cases dans le lot et compte tout ce que cela fait.
     *
     * @param leaving celles dont le bloc s'en va plus loin, null pour une copie
     * @param whole   par case où il arrive, un bloc à contenu avec tout ce qu'il a
     */
    private Plan ready(Means m, BlockBatch batch, Report report, Positions before, Positions now, int blocks, Done move, LongSet leaving, Map<Long, BlockState> whole, Followers.Trip trip) {
        int n = before.size;
        if (n == 0) {
            return Plan.nothing(m, null, report);
        }
        LongSet filled = new LongSet(n);
        Map<Material, Integer> counts = new EnumMap<>(Material.class), price = new EnumMap<>(Material.class);
        Map<ItemStack, Integer> drops = Blocks.items();
        for (int i = 0; i < n; i++) {
            Kind old = before.kind[i], put = now.kind[i];
            Copier.change(batch, before.x[i], before.y[i], before.z[i], old, put, put.tile ? whole.get(now.key(i)) : null);
            boolean leaves = leaving != null && leaving.contains(before.key(i));
            if (put.tall() > 0) {
                filled.add(before.key(i));
            }
            if (!old.replaceable) {
                counts.merge(old.material, -old.islandAmount, Integer::sum);
                // de l'herbe, de la neige : elles se rendent comme à la main
                if (!leaves && !put.addsTo(old) && old.cutItems > 0) {
                    zones.blocks.dropsOf(old.material).forEach(drop -> drops.merge(drop.asOne(), drop.getAmount() * old.cutItems, Integer::sum));
                }
            }
            if (!put.replaceable) {
                counts.merge(put.material, put.islandAmount, Integer::sum);
                if (move == null && put.cutItems > 0) {
                    Blocks.paidWith(put).forEach(item -> price.merge(item, put.cost(old), Integer::sum));
                }
            }
        }
        Joints.connect(batch, now, n, i -> now.kind[i].joins);
        batch.prepare();
        counts.values().removeIf(amount -> amount == 0);
        Map<ItemStack, Integer> items = new LinkedHashMap<>();
        price.forEach((item, amount) -> items.put(new ItemStack(item), amount));
        Done done = move != null ? move : new Done(ZoneEditor.Action.SET, m.island, before, now.kind, null, null, new BitSet());
        return new Plan(m, null, batch, report, filled, blocks, items, drops, counts, now.chunks(), done, done.cells.keys(), trip, Fluids.around(Copier.look(batch), before, now));
    }

    // ------------------------------------------------------------------ d'un coup

    private ZoneEditor.Result apply(Plan p, Island island) {
        if (p.failure != null) {
            zones.plugin().getLogger().log(Level.SEVERE, "BuildStick : un modèle n'a pas pu se préparer", p.failure);
            done = true;
            return nothing(ZoneEditor.Stop.ERROR);
        }
        if (from == null && !p.report.missing.isEmpty() && p.means.stock.pages() == null && PagesHook.present()) {
            // ce qu'il porte ne suffit pas : ses autres pages, peut-être. Elles se comptent pour tout ce qu'il faut, il a pu en ranger entre-temps
            Set<Material> needed = EnumSet.noneOf(Material.class);
            needed.addAll(p.report.missing.keySet());
            if (p.price != null) {
                p.price.keySet().forEach(item -> needed.add(item.getType()));
            }
            ask(island, pages(needed.stream().map(ItemStack::new).toList()));
            return nothing(ZoneEditor.Stop.NONE);
        }
        report = p.report;
        ZoneEditor.Stop stop = !p.report.missing.isEmpty() ? ZoneEditor.Stop.BLOCKS : p.report.worn ? ZoneEditor.Stop.LIMIT : ZoneEditor.Stop.NONE;
        if (p.batch == null) {
            done = true;
            return nothing(stop);
        }
        if (p.means.island != island || zones.standing(p.filled, world, island, player) || !p.batch.commit(() -> zones.same(world, p.means.whole, zones::tied) && pay(p))) {
            if (++refused >= TRIES) {
                return refused(zones.text("blocks-moving"));
            }
            ask(island, from == null && p.means.stock.pages() != null ? pages(p.means.stock.pages().asked()) : null);
            return nothing(ZoneEditor.Stop.NONE);
        }
        // Blocs et objets sont justes : une panne d'ici à la fin n'enlèverait rien au joueur
        done = true;
        changed = p.blocks;
        paid = p.price;
        p.trip.done(zones, player, world);
        zones.pockets.give(player, p.drops);
        zones.tally(island).add(p.counts);
        zones.occupied(island, world, p.chunks);
        zones.new Memory(player, world, more).add(p.done, p.keys);
        zones.tell(player, world, p.trip);
        zones.fluids.wake(world, p.wet);
        return new ZoneEditor.Result(ZoneEditor.Action.SET, p.blocks, 0, p.keys, stop, null);
    }

    /** Ce que toutes ses pages ont de ces objets. */
    private Stock.Pages pages(List<ItemStack> asked) {
        return zones.pockets.pages(player, asked, List.of());
    }

    /** Ses objets sortent de chez lui, juste avant que les blocs ne changent. S'il en manque, rien n'est pris. */
    private boolean pay(Plan p) {
        Map<ItemStack, Integer> out = new HashMap<>();
        for (Map.Entry<ItemStack, Integer> e : p.price.entrySet()) {
            int got = zones.pockets.take(player, e.getKey(), e.getValue());
            out.put(e.getKey(), got);
            if (got < e.getValue()) {
                zones.pockets.give(player, out);
                return false;
            }
        }
        return true;
    }

    @Override
    public void settle() {
        zones.settle();
    }

    @Override
    public void end() {
        settle();
        zones.logPaste(player, from == null ? null : from.taken().at(), corner, changed, paid);
    }
}

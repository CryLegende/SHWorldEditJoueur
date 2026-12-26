package org.Cry_Legende.sHWorldEditJoueur.managers;

import com.bgsoftware.superiorskyblock.api.island.Island;
import net.kyori.adventure.text.Component;
import org.Cry_Legende.sHWorldEditJoueur.SHWorldEditJoueur;
import org.Cry_Legende.sHWorldEditJoueur.api.PlayerCutBlocksEvent;
import org.Cry_Legende.sHWorldEditJoueur.api.PlayerPlaceBlocksEvent;
import org.Cry_Legende.sHWorldEditJoueur.config.ConfigManager;
import org.Cry_Legende.sHWorldEditJoueur.hooks.PagesHook;
import org.Cry_Legende.sHWorldEditJoueur.hooks.PrismHook;
import org.Cry_Legende.sHWorldEditJoueur.hooks.SuperiorSkyblockHook;
import org.Cry_Legende.sHWorldEditJoueur.utils.Kind;
import org.Cry_Legende.sHWorldEditJoueur.utils.LongSet;
import org.Cry_Legende.sHWorldEditJoueur.utils.Message;
import org.Cry_Legende.sHWorldEditJoueur.utils.Reader;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import java.util.logging.Level;
import java.util.stream.IntStream;

/**
 * {@link ZoneEditor} : lire une zone, en changer les blocs, défaire.
 *
 * <p>Tout ce qui peut se faire à côté du serveur s'y fait : lire une zone, écrire les journaux. Changer un bloc, non : le serveur le refuse à un autre fil,
 * et c'est ce qui rend une tranche sûre. Elle tient dans un seul appel, sur le fil principal : chaque case est relue, les objets sont pris, les blocs
 * changés, puis relus, et ce qui n'a pas changé est rendu. Rien ne peut se glisser entre deux de ces étapes, ni bloc, ni inventaire.
 *
 * <p>Un bloc se change comme le serveur le fait pour un joueur : lui et ses voisins ne reçoivent que ce bloc. Un outil qui réécrit des chunks entiers à
 * côté refait leur lumière, les renvoie tous à chaque joueur proche, et laisse le temps à un objet ou à un bloc de bouger entre la lecture et l'écriture.
 */
public final class ZoneManager implements ZoneEditor {

    private static final long[] NO_CELLS = {};
    private static final Scan EMPTY = new Scan(NO_CELLS, new BitSet());

    private final SHWorldEditJoueur plugin;
    private final ConfigManager config;
    private final SuperiorSkyblockHook islands;
    private final Blocks blocks;
    private final Pockets pockets = new Pockets();
    /** La dernière action de chaque joueur, tant qu'elle peut se défaire. */
    private final UndoLedger<Done> undoable = new UndoLedger<>();
    /** Ce que coûte un bloc dans cet état, 0 s'il ne se pose pas : demandé pour chaque bloc visé, il ne change qu'avec la config. */
    private final Map<BlockData, Integer> costs = new ConcurrentHashMap<>();
    /** Ce que les actions de tous les joueurs ont changé sur chaque île depuis la dernière fois que son compte a suivi. Fil principal. */
    private final Map<UUID, Blocks.Tally> tallies = new HashMap<>();
    /** Lit les zones. Deux fils : une très grande ne fait pas attendre les autres. */
    private final ExecutorService readers = Executors.newFixedThreadPool(2, named("SHWorldEditJoueur lecture"));
    private final Queue<Runnable> read = new ConcurrentLinkedQueue<>();
    /** Écrit les journaux, dans l'ordre. */
    private final ExecutorService clerk = Executors.newSingleThreadExecutor(named("SHWorldEditJoueur journaux"));
    /** Le fil principal : celui qui active les plugins. */
    private final Thread main = Thread.currentThread();

    /**
     * Ce qu'il faut pour défaire une action. Elle grandit à chaque tranche.
     *
     * @param cells    blocs changés, avec ce que chaque position avait avant
     * @param template un exemplaire du bloc posé, null si rien n'a été posé
     * @param placed   ce qui a été laissé à la place de chaque bloc d'avant : un bloc remplacé peut donner son sens au nouveau
     * @param perBlock objets pris pour chaque bloc posé
     * @param returned objets qu'un bloc enlevé a rendus, par matériau ({@link Kind#cutItems} fois)
     * @param lost     numéro des blocs dont un autre plugin a remplacé les objets : ils ne se reposent pas
     */
    private record Done(Action action, Island island, Positions cells, ItemStack template, Map<Kind, Kind> placed, int perBlock,
                        Map<Material, List<ItemStack>> returned, BitSet lost) {

        /** La suite de la même action. */
        void add(Done more) {
            int before = cells.size;
            cells.addAll(more.cells);
            placed.putAll(more.placed);
            returned.putAll(more.returned);
            more.lost.stream().forEach(i -> lost.set(before + i));
        }

        /** Ses dernières cases, à partir de celle-ci. */
        Done from(int first) {
            return new Done(action, island, cells.only(IntStream.range(first, cells.size).toArray()), template, placed, perBlock, returned, lost.get(first, Math.max(first, lost.length())));
        }

        /** Elle ne va plus que jusqu'à cette case. */
        void cut(int size) {
            cells.size = size;
            lost.clear(size, Math.max(size, lost.length()));
        }
    }

    /** Un joueur, son île et le monde où il travaille. */
    private record Job(Player player, Island island, World world) {
    }

    /** Bords de l'île d'un joueur, compris dedans. */
    private record Area(int minX, int minZ, int maxX, int maxZ) {
        static Area of(Island island) {
            Location min = island.getMinimumProtected();
            Location max = island.getMaximumProtected();
            return new Area(min.getBlockX(), min.getBlockZ(), max.getBlockX(), max.getBlockZ());
        }

        boolean contains(int x, int z) {
            return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
        }
    }

    public ZoneManager(SHWorldEditJoueur plugin) {
        this.plugin = plugin;
        this.config = plugin.getConfigManager();
        this.islands = plugin.getSsbHook();
        this.blocks = new Blocks(plugin);
        // La fiche de chaque bloc se calcule à sa première lecture : autant le faire avant le premier clic
        readers.execute(() -> Arrays.stream(Material.values()).filter(m -> !m.isLegacy() && m.isBlock()).forEach(Kind::of));
    }

    private static ThreadFactory named(String name) {
        return task -> {
            Thread thread = new Thread(task, name);
            thread.setDaemon(true);
            return thread;
        };
    }

    /** Arrêt du plugin : une lecture interrompue n'a rien coûté, les journaux finissent de s'écrire. */
    public void shutdown() {
        readers.shutdownNow();
        clerk.shutdown();
        try {
            if (!clerk.awaitTermination(5, TimeUnit.SECONDS)) {
                plugin.getLogger().warning("Les derniers changements faits au BuildStick n'ont pas tous été écrits dans les journaux.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Règles
    // ------------------------------------------------------------------------------------------------------------

    @Override
    public int limit(Player player) {
        return config.getPlayerGroup(player).limit();
    }

    @Override
    public Component refusal(Player player, World world) {
        return refusal(player, world, islands.getIsland(player));
    }

    private Component refusal(Player player, World world, Island island) {
        if (!plugin.isEnabled() || !isLive(player)) {
            return Component.empty();
        }
        // Depuis un parcours ou un duel, les objets sortiraient d'un inventaire prêté ou y entreraient
        if (player.getWorld() != world || !islands.isIslandsWorld(world)) {
            return text("other-world");
        }
        if (island == null || !island.isInside(player.getLocation())) {
            return text("no-island");
        }
        return islands.hasPermission(player, island) ? null : text("no-island-perm");
    }

    /**
     * Le joueur est toujours connecté avec cette même session, et vivant (l'inventaire d'un mort est vidé à sa réapparition). Après une déconnexion,
     * isOnline() reste vrai sur l'ancien objet dès que le joueur est revenu, mais son inventaire n'est plus celui du jeu.
     */
    private static boolean isLive(Player player) {
        return player.isConnected() && !player.isDead() && Bukkit.getPlayer(player.getUniqueId()) == player;
    }

    @Override
    public int[] area(Player player, World world) {
        Island island = islands.getIsland(player);
        if (island == null || !islands.isIslandsWorld(world)) {
            return null;
        }
        Area area = Area.of(island);
        return new int[] {area.minX, area.minZ, area.maxX, area.maxZ};
    }

    @Override
    public boolean placeable(ItemStack item) {
        return blocks.placeRefusal(item) == null;
    }

    @Override
    public boolean placeable(Material block) {
        return placeRefusal(block) == null;
    }

    /** Pourquoi ce bloc ne peut pas être posé (clé de message), ou null. Il coûte son propre objet : il doit en être un. */
    private String placeRefusal(Material block) {
        return block.isItem() ? blocks.placeRefusal(new ItemStack(block)) : "invalid-block";
    }

    @Override
    public boolean removable(Block block) {
        Kind kind = Kind.of(block);
        return Blocks.removable(kind, config.getBannedCut()) && !config.isProtected(block.getWorld(), block.getX(), block.getY(), block.getZ())
            && isEmpty(block.getWorld(), kind, block.getX(), block.getY(), block.getZ());
    }

    @Override
    public int itemsPerBlock(BlockData block) {
        return costs.computeIfAbsent(block, b -> {
            Kind placed = placeable(b.getMaterial()) ? Kind.of(b).placed() : null;
            return placed == null ? 0 : placed.cutItems;
        });
    }

    /** Nouveaux réglages : ce qui se pose a pu changer. */
    public void reload() {
        costs.clear();
    }

    @Override
    public int owned(Player player, Material item) {
        return item.isItem() && !item.isAir() ? pockets.count(player, new ItemStack(item)) : 0;
    }

    @Override
    public boolean owns(Player player, Material item, int amount) {
        // Le plus souvent, ce qu'il porte suffit : ses autres pages ne s'ouvrent pas
        return item.isItem() && !item.isAir() && (PagesHook.countWorn(player, new ItemStack(item)) >= amount || owned(player, item) >= amount);
    }

    /**
     * Ce bloc peut-il changer ? D'après son état seul, voir {@link #isEmpty} et la config pour le reste. Tout fil.
     *
     * @param item objet du bloc à poser, null pour enlever
     */
    private static boolean matches(Action action, Kind kind, Material item, Set<Material> banned) {
        return kind != null && switch (action) {
            case REMOVE -> Blocks.removable(kind, banned);
            case SET -> kind.replaceable || kind.item != item && !kind.twoPart && Blocks.removable(kind, banned);
        };
    }

    /** L'action enlève-t-elle un bloc de cette case, en rendant ses objets ? Une case libre qu'elle remplit n'en a pas. */
    private static boolean takesDown(Action action, Kind before) {
        return action == Action.REMOVE || !before.replaceable;
    }

    /** Numéro des cases où l'action enlève un bloc. */
    private static int[] takenDown(Action action, Positions cells) {
        return IntStream.range(0, cells.size).filter(i -> takesDown(action, cells.kind[i])).toArray();
    }

    /** Le bloc de cette case ne garde rien. Fil principal. */
    private static boolean isEmpty(World world, Kind kind, int x, int y, int z) {
        return !kind.tile || !Blocks.holdsSomething(world, x, y, z);
    }

    /** Les joueurs qui se tiennent entre ces deux coins : on ne les emmure pas. Fil principal. */
    private static List<BoundingBox> bodies(World world, int[] a, int[] b) {
        BoundingBox zone = new BoundingBox(Math.min(a[0], b[0]), Math.min(a[1], b[1]), Math.min(a[2], b[2]), Math.max(a[0], b[0]) + 1, Math.max(a[1], b[1]) + 1,
            Math.max(a[2], b[2]) + 1);
        return world.getPlayers().stream().filter(p -> p.getGameMode() != GameMode.SPECTATOR).map(Player::getBoundingBox).filter(zone::overlaps).toList();
    }

    private static boolean occupied(List<BoundingBox> bodies, int x, int y, int z) {
        for (BoundingBox body : bodies) {
            if (body.overlaps(new BoundingBox(x, y, z, x + 1, y + 1, z + 1))) {
                return true;
            }
        }
        return false;
    }

    /** Objet d'un bloc, donné comme bloc (torche murale) ou comme objet (torche). */
    private static Material itemOf(Material block) {
        if (block == null) {
            return null;
        }
        Material item = Kind.itemOf(block);
        return item != null ? item : block.isItem() ? block : null;
    }

    // ------------------------------------------------------------------------------------------------------------
    // Lire une zone
    // ------------------------------------------------------------------------------------------------------------

    @Override
    public boolean changes(Player player, Action action, Block block, Material material) {
        requireMainThread();
        World world = block.getWorld();
        int x = block.getX(), y = block.getY(), z = block.getZ();
        Island island = islands.getIsland(player);
        if (island == null || !islands.isIslandsWorld(world) || !Area.of(island).contains(x, z)) {
            return false;
        }
        Kind kind = Kind.of(block);
        int[] here = {x, y, z};
        return matches(action, kind, itemOf(material), config.getBannedCut()) && !config.isProtected(world, x, y, z) && isEmpty(world, kind, x, y, z)
            && (takesDown(action, kind) || !occupied(bodies(world, here, here), x, y, z));
    }

    @Override
    public void scan(Player player, Action action, World world, int[] first, int[] last, Material material, int cap, Consumer<Scan> then) {
        Island island = islands.getIsland(player);
        if (island == null || !islands.isIslandsWorld(world)) {
            read.add(() -> then.accept(EMPTY));
            return;
        }
        Area area = Area.of(island);
        Set<Material> banned = config.getBannedCut();
        Material item = itemOf(material);
        try {
            readers.execute(() -> {
                try {
                    Found found = find(action, world, first, last, area, item, banned, cap);
                    read.add(() -> then.accept(found.checked(first, last)));
                } catch (RuntimeException | LinkageError e) {
                    plugin.getLogger().log(Level.SEVERE, "Une zone n'a pas pu être lue", e);
                }
            });
        } catch (RejectedExecutionException ignored) {
            // le plugin s'arrête
        }
    }

    @Override
    public void deliver() {
        for (Runnable r; (r = read.poll()) != null; ) {
            try {
                r.run();
            } catch (RuntimeException | LinkageError e) {
                plugin.getLogger().log(Level.SEVERE, "BuildStick : une zone lue n'a pas pu se montrer", e);
            }
        }
    }

    /** Ce qu'un fil de lecture a trouvé. Ce que gardent les coffres et les autres blocs à contenu ne se lit que sur le fil principal. */
    private final class Found {
        private final World world;
        private final long[] cells;
        private final BitSet over = new BitSet(), tiles = new BitSet();
        private int count;

        private Found(World world, int most) {
            this.world = world;
            cells = new long[most];
        }

        private void add(int x, int y, int z, Kind kind) {
            over.set(count, !kind.replaceable);
            tiles.set(count, kind.tile);
            cells[count++] = ZoneEditor.pack(x, y, z);
        }

        private Scan checked(int[] first, int[] last) {
            List<BoundingBox> bodies = over.cardinality() == count ? List.of() : bodies(world, first, last);
            if (tiles.isEmpty() && bodies.isEmpty()) {
                return new Scan(Arrays.copyOf(cells, count), over);
            }
            long[] kept = new long[count];
            BitSet keptOver = new BitSet();
            int n = 0;
            for (int i = 0; i < count; i++) {
                long c = cells[i];
                int x = ZoneEditor.x(c), y = ZoneEditor.y(c), z = ZoneEditor.z(c);
                if (over.get(i) ? tiles.get(i) && Blocks.holdsSomething(world, x, y, z) : occupied(bodies, x, y, z)) {
                    continue;
                }
                keptOver.set(n, over.get(i));
                kept[n++] = c;
            }
            return new Scan(Arrays.copyOf(kept, n), keptOver);
        }
    }

    /** Hors du fil principal. */
    private Found find(Action action, World world, int[] a, int[] b, Area area, Material item, Set<Material> banned, int cap) {
        // La zone ramenée dans l'île et dans les hauteurs du monde
        int minX = Math.max(Math.min(a[0], b[0]), area.minX), maxX = Math.min(Math.max(a[0], b[0]), area.maxX);
        int minY = Math.max(Math.min(a[1], b[1]), world.getMinHeight()), maxY = Math.min(Math.max(a[1], b[1]), world.getMaxHeight() - 1);
        int minZ = Math.max(Math.min(a[2], b[2]), area.minZ), maxZ = Math.min(Math.max(a[2], b[2]), area.maxZ);
        if (cap <= 0 || minX > maxX || minY > maxY || minZ > maxZ) {
            return new Found(world, 0);
        }
        int stepX = a[0] <= b[0] ? 1 : -1, stepY = a[1] <= b[1] ? 1 : -1, stepZ = a[2] <= b[2] ? 1 : -1;
        Found found = new Found(world, (int) Math.min(cap, (long) (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1)));
        Reader reader = new Reader(world);
        for (int y = stepY > 0 ? minY : maxY; y >= minY && y <= maxY; y += stepY) {
            for (int z = stepZ > 0 ? minZ : maxZ; z >= minZ && z <= maxZ; z += stepZ) {
                for (int x = stepX > 0 ? minX : maxX; x >= minX && x <= maxX; x += stepX) {
                    Kind kind = reader.at(x, y, z);
                    if (matches(action, kind, item, banned) && !config.isProtected(world, x, y, z)) {
                        found.add(x, y, z, kind);
                        if (found.count == found.cells.length) {
                            return found;
                        }
                    }
                }
            }
        }
        return found;
    }

    // ------------------------------------------------------------------------------------------------------------
    // Changer les blocs
    // ------------------------------------------------------------------------------------------------------------

    @Override
    public Edit edit(Player player, Action action, World world, long[] cells, BlockData block, int most) {
        return new Change(player, action, world, cells, block, Math.min(most, limit(player)));
    }

    /**
     * Ce que des tranches laissent à faire une fois par tick : le compte des îles, et les blocs changés à écrire dans Prism, que le fil des journaux prend.
     */
    private final class Aftermath {
        private final Player player;
        private final World world;
        private final List<Trace> traces = new ArrayList<>();

        private Aftermath(Player player, World world) {
            this.player = player;
            this.world = world;
        }

        /** Les mêmes cases, avec ce qu'elles avaient et ce qu'elles ont maintenant. */
        private void changed(Positions before, Positions after) {
            if (PrismHook.present()) {
                traces.add(new Trace(before.size, before.x, before.y, before.z, before.kind, after.kind));
            }
        }

        private void settle() {
            List<Blocks.Tally> counted = List.copyOf(tallies.values());
            tallies.clear();
            counted.forEach(Blocks.Tally::settle);
            if (!traces.isEmpty()) {
                List<Trace> written = List.copyOf(traces);
                traces.clear();
                write(() -> written.forEach(trace -> {
                    // Ces traces attendent leur tour ici plutôt que de se perdre là-bas ; à l'arrêt du serveur, elles partent toutes d'un coup
                    while (PrismHook.late() && !clerk.isShutdown()) {
                        LockSupport.parkNanos(50_000_000L);
                    }
                    PrismHook.record(player, world, trace);
                }));
            }
        }
    }

    private Blocks.Tally tally(Island island) {
        return tallies.computeIfAbsent(island.getUniqueId(), id -> blocks.new Tally(island));
    }

    /** Des blocs changés, tels que Prism les lit. L'action qui grandit ensuite n'écrit que plus loin dans ces tableaux. */
    private record Trace(int size, int[] xs, int[] ys, int[] zs, Kind[] befores, Kind[] afters) implements PrismHook.Changes {
        @Override
        public int x(int i) {
            return xs[i];
        }

        @Override
        public int y(int i) {
            return ys[i];
        }

        @Override
        public int z(int i) {
            return zs[i];
        }

        @Override
        public Kind before(int i) {
            return befores[i];
        }

        @Override
        public Kind after(int i) {
            return afters[i];
        }
    }

    /** Sur le fil des journaux. */
    private void write(Runnable journal) {
        try {
            clerk.execute(() -> {
                try {
                    journal.run();
                } catch (RuntimeException | LinkageError e) {
                    plugin.getLogger().log(Level.WARNING, "Une action au BuildStick n'a pas pu s'écrire dans un journal", e);
                }
            });
        } catch (RejectedExecutionException e) {
            plugin.getLogger().warning("Une action au BuildStick n'a pas été écrite dans un journal : le plugin s'arrête");
        }
    }

    /** Une action en cours. */
    private final class Change implements Edit {
        private final Player player;
        private final Action action;
        private final World world;
        private final long[] cells;
        private final Material type;
        private final Kind placed;
        private final Component invalid;
        private final Aftermath aftermath;
        /** Ce que les tranches ont fait, pour pouvoir les défaire ensemble. */
        private UndoLedger.Pose<Done> pose;
        private final Map<ItemStack, Integer> returned = Blocks.items();
        /** Le bloc posé, tourné comme celui qu'il remplace, pour chaque bloc d'avant : le même revient des centaines de fois. */
        private final Map<Kind, Kind> after = new IdentityHashMap<>();
        private int next, left, changed, replaced;
        private boolean done;

        private Change(Player player, Action action, World world, long[] cells, BlockData block, int most) {
            this.player = player;
            this.action = action;
            this.world = world;
            this.cells = cells;
            left = most;
            aftermath = new Aftermath(player, world);
            type = action == Action.REMOVE ? null : block.getMaterial();
            String key = type == null ? null : placeRefusal(type);
            placed = type == null || key != null ? null : Kind.of(block).placed();
            if (type != null && key == null && placed == null) {
                key = "invalid-block";
            }
            invalid = key == null ? null : Message.chat(config, key).block("type", type).text();
        }

        /** Ce qui vient à la place de ce bloc : rien, le bloc posé, ou le bloc posé tourné comme celui de sa famille qu'il remplace. */
        private Kind after(Kind before) {
            return after.computeIfAbsent(before, b -> placed == null ? Kind.of(Material.AIR) : placed.sameFamily(b) ? placed.placedOver(b) : placed);
        }

        @Override
        public boolean done() {
            return done;
        }

        @Override
        public Result step(int count) {
            requireMainThread();
            if (done) {
                return nothing(action, Stop.NONE);
            }
            Island island = islands.getIsland(player);
            Component refusal = invalid != null ? invalid : refusal(player, world, island);
            if (refusal != null) {
                done = true;
                return new Result(action, 0, 0, NO_CELLS, Stop.REFUSED, refusal);
            }
            int end = Math.min(cells.length, next + Math.max(1, count));
            Result r;
            try {
                r = change(this, new Job(player, island, world), next, end);
            } catch (RuntimeException e) {
                r = failed(player, world, action, e);
            }
            next = end;
            left -= r.changed();
            changed += r.changed();
            replaced += r.replaced();
            done = r.stop() != Stop.NONE || next >= cells.length || left <= 0;
            return done && r.stop() == Stop.NONE && next < cells.length ? new Result(action, r.changed(), r.replaced(), r.cells(), Stop.LIMIT, null) : r;
        }

        @Override
        public void settle() {
            aftermath.settle();
        }

        @Override
        public void end() {
            settle();
            if (changed > 0) {
                write(() -> plugin.getLogManager().logChange(player, action, changed, replaced, type, Blocks.describe(returned)));
            }
        }
    }

    /** Une tranche : relecture, calcul de ce que le joueur peut faire, objets pris, blocs changés, contrôle, objets rendus. */
    private Result change(Change work, Job job, int from, int to) {
        Action action = work.action;
        Kind placed = work.placed;
        BitSet withNext = new BitSet();
        Positions targets = select(job, action, work.cells, from, to, itemOf(work.type), withNext, work.left);
        ItemStack template = placed == null ? null : new ItemStack(placed.material);
        int perBlock = placed == null ? 0 : placed.cutItems;

        ZonePlan plan = plan(job, action, targets, withNext, template, perBlock, work.left);
        int amount = plan.count();
        Stop stop = plan.stop();
        if (amount > 0 && template != null) {
            int taken = pockets.take(job.player, template, amount * perBlock);
            if (taken < amount * perBlock) {
                // Pages d'inventaire occupées entre-temps : seuls les objets vraiment pris sont posés
                amount = taken / perBlock;
                stop = Stop.BLOCKS;
                pockets.give(job.player, template, taken - amount * perBlock);
            }
        }
        if (amount == 0) {
            return nothing(action, stop);
        }

        Throwable error = write(job.world, targets, amount, work::after);
        Positions done = changed(job, targets, amount, placed == null ? Material.AIR : placed.material);
        int missed = amount - done.size;
        if (missed > 0 && template != null) {
            pockets.give(job.player, template, missed * perBlock);
        }
        if (missed > 0 || error != null) {
            stop = Stop.ERROR;
            plugin.getLogger().log(Level.SEVERE, "Erreur pendant une action au BuildStick de " + job.player.getName()
                + " (" + done.size + "/" + amount + " blocs changés, le reste lui est rendu)", error);
        }
        if (done.size == 0) {
            return nothing(action, stop);
        }
        Positions now = done.with(work.after::get);
        work.aftermath.changed(done, now);

        // Les blocs que l'action a enlevés rendent leurs objets
        BitSet lost = new BitSet();
        Map<Material, List<ItemStack>> returned = new EnumMap<>(Material.class);
        int[] old = takenDown(action, done);
        if (old.length > 0) {
            Positions gone = old.length == done.size ? done : done.only(old);
            BitSet others = new BitSet();
            Map<ItemStack, Integer> drops = takeDown(job, gone, others, returned);
            others.stream().forEach(i -> lost.set(old[i]));
            pockets.give(job.player, drops);
            drops.forEach((item, n) -> work.returned.merge(item, n, Integer::sum));
        }
        // Blocs et objets sont justes : une panne d'ici à la fin n'enlèverait rien au joueur
        if (placed != null) {
            appeared(job, now);
        }
        remember(work, job, new Done(action, job.island, done, template, new IdentityHashMap<>(work.after), perBlock, returned, lost));
        return new Result(action, done.size, placed == null ? 0 : old.length, done.keys(), stop, null);
    }

    /**
     * Met à chacune des {@code count} premières positions le bloc que {@code block} donne pour celui d'avant, sans mettre à jour ses voisins : un bloc à la
     * fois, comme une pose à la main.
     *
     * @return l'erreur éventuelle : les blocs d'avant sont posés, pas les suivants
     */
    private static Throwable write(World world, Positions positions, int count, UnaryOperator<Kind> block) {
        try {
            Kind before = null, now = null;
            for (int i = 0; i < count; i++) {
                if (positions.kind[i] != before) {
                    before = positions.kind[i];
                    now = block.apply(before);
                }
                world.getBlockAt(positions.x[i], positions.y[i], positions.z[i]).setBlockData(now.data, false);
            }
            return null;
        } catch (RuntimeException e) {
            return e;
        }
    }

    /** Parmi les {@code count} premières positions, celles qui portent maintenant ce bloc, avec ce que chacune avait avant. */
    private static Positions changed(Job job, Positions positions, int count, Material type) {
        Reader reader = new Reader(job.world);
        int same = 0;
        while (same < count && reader.material(positions.x[same], positions.y[same], positions.z[same]) == type) {
            same++;
        }
        if (same == count) {
            positions.size = count;
            return positions;
        }
        Positions changed = new Positions(count);
        for (int i = 0; i < count; i++) {
            if (reader.material(positions.x[i], positions.y[i], positions.z[i]) == type) {
                changed.add(positions.x[i], positions.y[i], positions.z[i], positions.kind[i]);
            }
        }
        return changed;
    }

    /**
     * Les cases données qui peuvent changer, de {@code from} à {@code to}, dans leur ordre, chacune une seule fois : une case donnée deux fois rendrait
     * deux fois ses objets. S'arrête un peu après la limite.
     *
     * @param item     voir {@link #matches}
     * @param withNext reçoit le numéro des moitiés (porte, lit, grande plante) dont l'autre suit
     */
    private Positions select(Job job, Action action, long[] cells, int from, int to, Material item, BitSet withNext, int limit) {
        Area area = Area.of(job.island);
        Reader reader = new Reader(job.world);
        Set<Material> banned = config.getBannedCut();
        int most = Math.min(to - from, limit) + 1;
        LongSet seen = new LongSet(2 * (to - from));
        List<BoundingBox> bodies = action == Action.REMOVE ? List.of() : bodies(job.world, corner(cells, from, to, false), corner(cells, from, to, true));
        Positions targets = new Positions(most);
        for (int c = from; c < to; c++) {
            if (targets.size > limit) {
                break;
            }
            long cell = cells[c];
            int x = ZoneEditor.x(cell), y = ZoneEditor.y(cell), z = ZoneEditor.z(cell);
            Kind kind = area.contains(x, z) ? reader.at(x, y, z) : null;
            if (!matches(action, kind, item, banned) || !seen.add(cell) || config.isProtected(job.world, x, y, z)
                || !isEmpty(job.world, kind, x, y, z) || !bodies.isEmpty() && !takesDown(action, kind) && occupied(bodies, x, y, z)) {
                continue;
            }
            targets.add(x, y, z, kind);
            if (!kind.twoPart) {
                continue;
            }
            // Comme quand on casse à la main : l'autre moitié part avec, même hors de la zone
            int px = x + kind.partnerDx, py = y + kind.partnerDy, pz = z + kind.partnerDz;
            Kind other = area.contains(px, pz) ? reader.at(px, py, pz) : null;
            if (other != null && kind.twins(other) && !config.isProtected(job.world, px, py, pz) && seen.add(ZoneEditor.pack(px, py, pz))) {
                withNext.set(targets.size - 1);
                targets.add(px, py, pz, other);
            }
        }
        return targets;
    }

    /** Le plus petit coin de ces cases, ou le plus grand. */
    private static int[] corner(long[] cells, int from, int to, boolean high) {
        int[] c = {ZoneEditor.x(cells[from]), ZoneEditor.y(cells[from]), ZoneEditor.z(cells[from])};
        for (int i = from; i < to; i++) {
            int x = ZoneEditor.x(cells[i]), y = ZoneEditor.y(cells[i]), z = ZoneEditor.z(cells[i]);
            c[0] = high ? Math.max(c[0], x) : Math.min(c[0], x);
            c[1] = high ? Math.max(c[1], y) : Math.min(c[1], y);
            c[2] = high ? Math.max(c[2], z) : Math.min(c[2], z);
        }
        return c;
    }

    /** Combien de ces blocs le joueur peut changer avec sa limite, ses objets et sa place. */
    private ZonePlan plan(Job job, Action action, Positions targets, BitSet withNext, ItemStack template, int perBlock, int limit) {
        List<ItemStack> kinds = new ArrayList<>();
        Map<Kind, ZonePlan.Drop[]> drops = new IdentityHashMap<>();
        for (int i = 0; i < targets.size; i++) {
            Kind kind = targets.kind[i];
            if (takesDown(action, kind) && !drops.containsKey(kind)) {
                drops.put(kind, dropsOf(kind, kinds));
            }
        }
        // Ce qu'il porte suffit le plus souvent. Ses autres pages ne s'ouvrent que s'il en faut plus
        PagesHook.Worn worn = PagesHook.Worn.of(job.player);
        ZonePlan plan = plan(job.player, worn, targets, withNext, template, perBlock, limit, kinds, drops, false);
        return plan.stop() == Stop.BLOCKS || plan.stop() == Stop.ROOM ? plan(job.player, worn, targets, withNext, template, perBlock, limit, kinds, drops, true) : plan;
    }

    private ZonePlan plan(Player player, PagesHook.Worn worn, Positions targets, BitSet withNext, ItemStack template, int perBlock, int limit, List<ItemStack> kinds,
                          Map<Kind, ZonePlan.Drop[]> drops, boolean pages) {
        ZonePlan.Room room = ZonePlan.Room.NONE;
        if (!kinds.isEmpty()) {
            int empty = pages ? pockets.pages.emptySlots(player) : worn.empty();
            int[] stack = kinds.stream().mapToInt(ItemStack::getMaxStackSize).toArray();
            // Plusieurs objets : seules les piles entamées de l'inventaire porté sont sûres d'être remplies avant qu'une case
            // vide serve. Un seul : celles des autres pages finissent toujours par servir aussi.
            int[] partial = pages && kinds.size() == 1
                ? new int[]{Math.max(0, pockets.pages.freeSpace(player, kinds.getFirst()) - empty * stack[0])}
                : kinds.stream().mapToInt(worn::partial).toArray();
            room = new ZonePlan.Room(empty, partial, stack);
        }
        ZonePlan.Supply supply = ZonePlan.Supply.NONE;
        if (template != null) {
            int[] piles = worn.piles(template);
            supply = new ZonePlan.Supply(perBlock, pages ? pockets.count(player, template) : IntStream.of(piles).sum(), piles, template.getMaxStackSize(), kinds.indexOf(template));
        }
        ZonePlan.Drop[] nothing = {};
        return ZonePlan.of(targets.size, withNext, limit, supply, i -> drops.getOrDefault(targets.kind[i], nothing), room);
    }

    /** Objets rendus par ce bloc ; une sorte pas encore vue s'ajoute à {@code kinds}. */
    private ZonePlan.Drop[] dropsOf(Kind block, List<ItemStack> kinds) {
        int units = block.cutItems;
        if (units == 0) {
            return new ZonePlan.Drop[0];
        }
        return blocks.dropsOf(block.material).stream().map(drop -> {
            ItemStack kind = drop.asOne();
            if (!kinds.contains(kind)) {
                kinds.add(kind);
            }
            return new ZonePlan.Drop(kinds.indexOf(kind), drop.getAmount() * units);
        }).toArray(ZonePlan.Drop[]::new);
    }

    /**
     * Juste après le retrait de ces blocs ({@code removed} dit ce qu'ils étaient) : les sort du compte de l'île.
     *
     * @param replaced reçoit le numéro des blocs dont un autre plugin a remplacé les objets
     * @param returned reçoit les objets que chaque sorte de bloc rend
     * @return les objets à rendre au joueur, sans les donner
     */
    private Map<ItemStack, Integer> takeDown(Job job, Positions removed, BitSet replaced, Map<Material, List<ItemStack>> returned) {
        PlayerCutBlocksEvent event = blocks.announceCut(job.player, job.world, removed);
        Map<ItemStack, Integer> drops = Blocks.items();
        Map<Kind, int[]> amounts = new IdentityHashMap<>();
        for (int i = 0; i < removed.size; i++) {
            List<ItemStack> others = event == null ? null : event.getDrops(i);
            if (others == null) {
                amounts.computeIfAbsent(removed.kind[i], k -> new int[1])[0]++;
            } else {
                Blocks.addItems(drops, others);
                replaced.set(i);
            }
        }
        for (int i = 0; i < removed.size; i++) {
            Kind kind = removed.kind[i];
            List<ItemStack> items = returned.computeIfAbsent(kind.material, blocks::dropsOf);
            // Chaque sorte une fois, dans l'ordre où elles étaient
            int[] amount = amounts.remove(kind);
            for (ItemStack drop : amount == null || kind.cutItems == 0 ? List.<ItemStack>of() : items) {
                drops.merge(drop.asOne(), drop.getAmount() * kind.cutItems * amount[0], Integer::sum);
            }
        }
        tally(job.island).add(removed, -1);
        return drops;
    }

    // ------------------------------------------------------------------------------------------------------------
    // Défaire
    // ------------------------------------------------------------------------------------------------------------

    /** Retient cette tranche avec celles d'avant : l'action se défait en entier, à la place de la précédente du joueur, le temps réglé dans la config. */
    private void remember(Change work, Job job, Done done) {
        int seconds = config.getUndoTime();
        if (seconds <= 0) {
            return;
        }
        UUID playerId = job.player.getUniqueId();
        long[] keys = done.cells().keys();
        if (work.pose != null && undoable.find(playerId, work.pose.id) == work.pose) {
            work.pose.data.add(done);
            undoable.extend(work.pose, keys);
            return;
        }
        work.pose = undoable.record(playerId, job.world.getUID(), keys, done);
        // Seulement le numéro : la tâche ne garde pas en mémoire une action déjà défaite ou remplacée
        int id = work.pose.id;
        Bukkit.getScheduler().runTaskLater(plugin, () -> undoable.forget(playerId, id), seconds * 20L);
    }

    @Override
    public boolean canUndo(Player player) {
        return undoable.find(player.getUniqueId(), 0) != null;
    }

    /** Le joueur est parti : sa dernière action ne se défait plus. */
    public void forgetUndo(Player player) {
        undoable.forget(player.getUniqueId(), 0);
    }

    /** Vrai si au moins une action peut être défaite : sinon les événements de blocs n'ont rien à signaler. */
    public boolean hasUndoable() {
        return !undoable.isEmpty();
    }

    /** Un bloc vient d'être cassé, posé ou déplacé : il ne fera plus partie d'une action à défaire. Tout fil. */
    public void blockChanged(Block block) {
        undoable.touch(block.getWorld().getUID(), Positions.pack(block.getX(), block.getY(), block.getZ()));
    }

    @Override
    public Edit undo(Player player) {
        return new Undo(player, undoable.find(player.getUniqueId(), 0));
    }

    /** Une action qui se défait, de sa dernière case à la première. */
    private final class Undo implements Edit {
        private final Player player;
        private final UndoLedger.Pose<Done> pose;
        private final Action action;
        private final int all;
        private final Aftermath aftermath;
        private final Map<ItemStack, Integer> taken = Blocks.items(), given = Blocks.items();
        private int changed;
        private boolean done;

        private Undo(Player player, UndoLedger.Pose<Done> pose) {
            this.player = player;
            this.pose = pose;
            action = pose == null ? Action.SET : pose.data.action();
            all = pose == null ? 0 : undoable.size(pose);
            aftermath = new Aftermath(player, pose == null ? player.getWorld() : Bukkit.getWorld(pose.world));
        }

        @Override
        public boolean done() {
            return done;
        }

        @Override
        public Result step(int count) {
            requireMainThread();
            if (done) {
                return nothing(action, Stop.NONE);
            }
            if (pose == null || undoable.find(player.getUniqueId(), pose.id) != pose) {
                done = true;
                return new Result(action, 0, 0, NO_CELLS, Stop.REFUSED, text("undo-none"));
            }
            Island island = islands.getIsland(player);
            World world = aftermath.world;
            Component refusal = refusal(player, world, island);
            if (refusal == null && !island.getUniqueId().equals(pose.data.island().getUniqueId())) {
                refusal = text("no-island");
            }
            Positions cells = pose.data.cells();
            int from = Math.max(0, cells.size - Math.max(1, count));
            // les deux moitiés d'une porte reviennent ensemble
            if (from > 0 && action == Action.REMOVE && isPair(cells, from - 1)) {
                from--;
            }
            // Lire un chunk absent figerait le serveur le temps de le charger
            if (refusal == null && !isLoaded(world, cells, from)) {
                refusal = text("undo-too-far");
            }
            if (refusal != null) {
                done = true;
                return new Result(action, 0, 0, NO_CELLS, Stop.REFUSED, refusal);
            }
            Result r;
            try {
                r = undo(this, new Job(player, island, world), from);
            } catch (RuntimeException e) {
                r = failed(player, world, action, e);
            }
            changed += r.changed();
            done = r.stop() != Stop.NONE || undoable.size(pose) == 0;
            return r;
        }

        @Override
        public void settle() {
            aftermath.settle();
        }

        @Override
        public void end() {
            settle();
            if (changed > 0) {
                write(() -> plugin.getLogManager().logUndo(player, action, changed, all, Blocks.describe(taken), Blocks.describe(given)));
            }
        }
    }

    /** Une tranche : relecture, objets repris, blocs remis comme avant, contrôle, objets rendus. {@code from} : sa première case dans l'action. */
    private Result undo(Undo work, Job job, int from) {
        Player player = job.player;
        Done done = work.pose.data.from(from);
        List<int[]> groups = intact(job, done, undoable.still(work.pose, from));

        // Ce que le joueur a encore des objets rendus par les blocs à remettre. S'il en manque, on s'arrête là : le reste attend qu'il aille les chercher
        Map<ItemStack, Integer> purse = needed(done, groups);
        purse.replaceAll((item, amount) -> pockets.count(player, item));
        int first = affordable(done, groups, purse);
        if (first == groups.size() && !groups.isEmpty()) {
            return nothing(done.action(), Stop.BLOCKS);
        }
        Stop stop = first > 0 ? Stop.BLOCKS : Stop.NONE;
        int start = 0;
        if (first > 0) {
            int[] before = groups.get(first - 1);
            start = before[before.length - 1] + 1;
            groups = groups.subList(first, groups.size());
        }

        // À partir d'ici ces cases sont prises : elles ne se déferont pas une seconde fois
        if (!undoable.claim(work.pose, from + start)) {
            return new Result(done.action(), 0, 0, NO_CELLS, Stop.REFUSED, text("undo-none"));
        }
        work.pose.data.cut(from + start);
        if (groups.isEmpty()) {
            return nothing(done.action(), stop);
        }
        Map<ItemStack, Integer> taken = needed(done, groups);
        taken.replaceAll((item, amount) -> pockets.take(player, item, amount));
        // Pages d'inventaire occupées entre-temps : seuls les blocs dont on a vraiment repris les objets reviennent
        Map<ItemStack, Integer> change = new HashMap<>(taken);
        List<int[]> back = groups.subList(affordable(done, groups, change), groups.size());
        Positions cells = done.cells();
        Positions wanted = cells.only(back.stream().flatMapToInt(Arrays::stream).toArray());

        Throwable error = write(job.world, wanted, wanted.size, UnaryOperator.identity());
        Reader reader = new Reader(job.world);
        Positions returned = new Positions(wanted.size);
        for (int i = 0; i < wanted.size; i++) {
            Kind kind = wanted.kind[i];
            if (reader.material(wanted.x[i], wanted.y[i], wanted.z[i]) == kind.material) {
                returned.add(wanted.x[i], wanted.y[i], wanted.z[i], kind);
            } else {
                // Pas remis : ses objets reviennent au joueur
                forEachReturned(done, kind, (item, amount) -> change.merge(item, amount, Integer::sum));
            }
        }
        if (returned.size < wanted.size || error != null) {
            stop = Stop.ERROR;
            plugin.getLogger().log(Level.SEVERE, "Erreur en défaisant une action au BuildStick de " + player.getName()
                + " (" + returned.size + "/" + wanted.size + " blocs remis comme avant, le reste lui est rendu)", error);
        }
        change.values().removeIf(amount -> amount <= 0);
        taken.forEach((item, amount) -> work.taken.merge(item, amount - change.getOrDefault(item, 0), Integer::sum));
        work.taken.values().removeIf(amount -> amount <= 0);

        // Les blocs que l'action avait posés s'en vont
        Map<ItemStack, Integer> given = done.template() == null || returned.size == 0 ? Map.of() : pickUp(job, done, returned);
        given.forEach((item, amount) -> work.given.merge(item, amount, Integer::sum));
        // Ensemble : ce qui revient et ce qui est rendu se rangent mieux en une fois
        given.forEach((item, amount) -> change.merge(item, amount, Integer::sum));
        pockets.give(player, change);
        if (returned.size == 0) {
            return nothing(done.action(), stop);
        }
        int[] old = takenDown(done.action(), returned);
        if (old.length > 0) {
            appeared(job, old.length == returned.size ? returned : returned.only(old));
        }
        work.aftermath.changed(returned.with(done.placed()::get), returned);
        return new Result(done.action(), returned.size, done.template() == null ? 0 : old.length, returned.keys(), stop, null);
    }

    /**
     * Les cases restées comme l'action les a laissées, par groupes à remettre ensemble : une case, ou les deux moitiés d'une
     * porte. Encore libres si l'action les avait vidées, sinon le bloc posé là, dans son sens, ni doublé, ni entamé, ni rempli ;
     * raccordé ou non à ses voisins ({@link Kind#stillAsPlaced}).
     *
     * @param still numéro des cases que rien n'a touchées depuis
     */
    private List<int[]> intact(Job job, Done done, int[] still) {
        Positions cells = done.cells();
        Area area = Area.of(job.island);
        Reader reader = new Reader(job.world);
        BitSet intact = new BitSet(cells.size);
        for (int i : still) {
            int x = cells.x[i], y = cells.y[i], z = cells.z[i];
            Kind now = area.contains(x, z) ? reader.at(x, y, z) : null;
            boolean same = now != null && (done.action() == Action.REMOVE ? now.replaceable
                : now.stillAsPlaced(done.placed().get(cells.kind[i])) && !(now.tile && Blocks.wasUsed(job.world, x, y, z)));
            if (same && !done.lost().get(i) && !config.isProtected(job.world, x, y, z) && isEmpty(job.world, now, x, y, z)) {
                intact.set(i);
            }
        }
        List<int[]> groups = new ArrayList<>(intact.cardinality());
        for (int i = 0; i < cells.size; i++) {
            if (i + 1 < cells.size && done.action() == Action.REMOVE && isPair(cells, i)) {
                if (intact.get(i) && intact.get(i + 1)) {
                    groups.add(new int[]{i, i + 1});
                }
                i++;
            } else if (intact.get(i)) {
                groups.add(new int[]{i});
            }
        }
        return groups;
    }

    /** Ce bloc enlevé et le suivant étaient les deux moitiés d'une porte, d'un lit ou d'une grande plante. */
    private static boolean isPair(Positions cells, int i) {
        Kind half = cells.kind[i];
        return half.twins(cells.kind[i + 1])
            && cells.x[i + 1] == cells.x[i] + half.partnerDx
            && cells.y[i + 1] == cells.y[i] + half.partnerDy
            && cells.z[i + 1] == cells.z[i] + half.partnerDz;
    }

    /** Les objets qu'il faut reprendre au joueur pour remettre tous ces groupes. */
    private static Map<ItemStack, Integer> needed(Done done, List<int[]> groups) {
        Map<Kind, int[]> amounts = new IdentityHashMap<>();
        for (int[] group : groups) {
            for (int i : group) {
                amounts.computeIfAbsent(done.cells().kind[i], k -> new int[1])[0]++;
            }
        }
        Map<ItemStack, Integer> needed = Blocks.items();
        amounts.forEach((kind, n) -> forEachReturned(done, kind, (item, amount) -> needed.merge(item, amount * n[0], Integer::sum)));
        return needed;
    }

    /** À partir de quel groupe ces objets suffisent, en partant du dernier. {@code purse} garde ce qui n'a pas servi. */
    private static int affordable(Done done, List<int[]> groups, Map<ItemStack, Integer> purse) {
        // Le plus souvent, il a de quoi tout remettre
        Map<ItemStack, Integer> all = needed(done, groups);
        if (all.entrySet().stream().allMatch(e -> purse.getOrDefault(e.getKey(), 0) >= e.getValue())) {
            all.forEach((item, amount) -> purse.merge(item, -amount, Integer::sum));
            return 0;
        }
        for (int g = groups.size() - 1; g >= 0; g--) {
            Map<ItemStack, Integer> cost = new HashMap<>();
            forEachReturned(done, groups.get(g), (item, amount) -> cost.merge(item, amount, Integer::sum));
            if (cost.entrySet().stream().anyMatch(e -> purse.getOrDefault(e.getKey(), 0) < e.getValue())) {
                return g + 1;
            }
            cost.forEach((item, amount) -> purse.merge(item, -amount, Integer::sum));
        }
        return 0;
    }

    /** Objets que l'action avait rendus pour ce groupe de blocs. Une porte en rend un pour ses deux moitiés. */
    private static void forEachReturned(Done done, int[] group, BiConsumer<ItemStack, Integer> visitor) {
        for (int i : group) {
            forEachReturned(done, done.cells().kind[i], visitor);
        }
    }

    private static void forEachReturned(Done done, Kind block, BiConsumer<ItemStack, Integer> visitor) {
        int units = takesDown(done.action(), block) ? block.cutItems : 0;
        if (units == 0) {
            return;
        }
        for (ItemStack item : done.returned().getOrDefault(block.material, List.of())) {
            visitor.accept(item.asOne(), item.getAmount() * units);
        }
    }

    /** Les blocs posés par l'action viennent de laisser ces cases : sortis du compte de l'île. Rend leurs objets, sans les donner. */
    private Map<ItemStack, Integer> pickUp(Job job, Done done, Positions back) {
        Positions left = back.with(done.placed()::get);
        // Un plugin qui garde des données sur un de ces blocs peut remplacer l'objet rendu pour lui
        PlayerCutBlocksEvent event = blocks.announceCut(job.player, job.world, left);
        Map<ItemStack, Integer> items = Blocks.items();
        int same = 0;
        for (int i = 0; i < left.size; i++) {
            List<ItemStack> others = event == null ? null : event.getDrops(i);
            if (others == null) {
                same++;
            } else {
                Blocks.addItems(items, others);
            }
        }
        if (same > 0) {
            items.merge(done.template(), same * done.perBlock(), Integer::sum);
        }
        tally(job.island).add(left, -1);
        return items;
    }

    private static boolean isLoaded(World world, Positions cells, int from) {
        for (int i = from; i < cells.size; i++) {
            if (!world.isChunkLoaded(cells.x[i] >> 4, cells.z[i] >> 4)) {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------------------------------------------------
    // Commun
    // ------------------------------------------------------------------------------------------------------------

    /**
     * Des blocs viennent d'apparaître, chacun dans l'état donné : ils entrent dans le compte de l'île (niveau et valeur) et sont annoncés aux autres
     * plugins si la config le demande.
     */
    private void appeared(Job job, Positions now) {
        tally(job.island).add(now, 1);
        Blocks.markChunksDirty(job.island, job.world, now);
        if (config.isAnnouncePlaced() && PlayerPlaceBlocksEvent.hasListeners()) {
            Bukkit.getPluginManager().callEvent(new PlayerPlaceBlocksEvent(job.player, job.world, now.placed(i -> now.kind[i].material)));
        }
    }

    private Component text(String key) {
        return Message.chat(config, key).text();
    }

    private static Result nothing(Action action, Stop stop) {
        return new Result(action, 0, 0, NO_CELLS, stop, null);
    }

    /** Panne imprévue au milieu d'une tranche : l'état exact est inconnu, tout est journalisé pour une vérification à la main. */
    private Result failed(Player player, World world, Action action, RuntimeException e) {
        plugin.getLogger().log(Level.SEVERE, "Action au BuildStick (" + action + ") de " + player.getName() + " interrompue dans "
            + world.getName() + ". À vérifier et rendre à la main si besoin.", e);
        return nothing(action, Stop.ERROR);
    }

    /**
     * Toute la sûreté d'une tranche vient de ce que rien d'autre ne bouge pendant elle. Ce n'est vrai que sur le fil principal, hors des fils des mondes, où
     * {@code Bukkit.isPrimaryThread()} répond pourtant vrai.
     */
    private void requireMainThread() {
        if (Thread.currentThread() != main) {
            throw new IllegalStateException("ZoneEditor s'appelle depuis une tâche du planificateur, sur le fil principal du serveur");
        }
    }
}

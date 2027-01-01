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
import org.Cry_Legende.sHWorldEditJoueur.utils.Batches;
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
import org.bukkit.block.BlockState;
import org.bukkit.block.Sign;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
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
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.logging.Level;
import java.util.stream.IntStream;

/**
 * {@link ZoneEditor} : lire une zone, en changer les blocs, défaire.
 *
 * <p>Le fil principal est celui de tous les joueurs : il ne parcourt pas les blocs d'une zone. Avec les lots de notre serveur ({@link Batches}), une action se
 * prépare en entier sur un autre fil et change d'un coup ({@link SwapEdit}, {@link SwapUndo}), en quelques dizaines de microsecondes, quelle que soit sa taille.
 *
 * <p>Les blocs qui gardent quelque chose (coffres, panneaux, têtes...) ne se lisent que sur le fil principal : ceux-là changent un par un, par petites tranches
 * ({@link Change}, {@link Undo}). Tout change ainsi sur un Paper ordinaire. Une tranche tient dans un seul appel : chaque case est relue, les objets sont pris,
 * les blocs changés, puis relus, et ce qui n'a pas changé est rendu. Rien ne peut se glisser entre deux de ces étapes, ni bloc, ni inventaire.
 *
 * <p>Dans les deux cas, un bloc change comme si un joueur le posait : lui et ses voisins ne reçoivent que ce bloc. Un outil qui réécrit des chunks entiers à
 * côté refait leur lumière, les renvoie tous à chaque joueur proche, et laisse le temps à un objet ou à un bloc de bouger entre la lecture et l'écriture.
 */
public final class ZoneManager implements ZoneEditor {

    static final long[] NO_CELLS = {};
    private static final Scan EMPTY = new Scan(NO_CELLS, new BitSet(), 0, 0, false, 0, false, Map.of());
    /** Une action plus petite se fait tout de suite, bloc par bloc : la préparer à côté la ferait attendre un tick pour rien. */
    static final int SWAP = Integer.getInteger("shworldeditjoueur.swap", 32);
    /** Le temps, par tick, passé à regarder ce que gardent les blocs à contenu (ns). */
    private static final long LOOKING = 100_000;

    private final SHWorldEditJoueur plugin;
    private final ConfigManager config;
    private final SuperiorSkyblockHook islands;
    final Blocks blocks;
    final Pockets pockets = new Pockets();
    private final Joints joints;
    final Fluids fluids = new Fluids();
    private final Copier copier = new Copier(this);
    /** Suit, dans l'ordre, les blocs qui viennent de changer : à qui ils sont pour {@link #undoable}, et ce qu'en apprennent les autres plugins. */
    private final ExecutorService follower = Executors.newSingleThreadExecutor(named("SHWorldEditJoueur suivi"));
    /** La dernière action de chaque joueur, tant qu'elle peut se défaire. */
    final UndoLedger<Done> undoable = new UndoLedger<>(this::follow);
    /** Ce que coûte un bloc dans cet état, 0 s'il ne se pose pas : demandé pour chaque bloc visé, il ne change qu'avec la config. */
    private final Map<BlockData, Integer> costs = new ConcurrentHashMap<>();
    /** Ce que les actions de tous les joueurs ont changé sur chaque île depuis la dernière fois que son compte a suivi. Fil principal. */
    private final Map<UUID, Blocks.Tally> tallies = new HashMap<>();
    /** Lit les zones et prépare ce qui y change. Deux fils : une très grande ne fait pas attendre les autres. */
    private final ExecutorService readers = Executors.newFixedThreadPool(2, named("SHWorldEditJoueur lecture"));
    private final Queue<Runnable> read = new ConcurrentLinkedQueue<>();
    /** Ce qui ne se lit que sur le fil principal, quelques blocs par tick. */
    private final Queue<Slow> looking = new ArrayDeque<>();
    /** Écrit les journaux, dans l'ordre. */
    private final ExecutorService clerk = Executors.newSingleThreadExecutor(named("SHWorldEditJoueur journaux"));
    /** Le fil principal : celui qui active les plugins. */
    private final Thread main = Thread.currentThread();

    /** Un joueur, son île et le monde où il travaille. */
    private record Job(Player player, Island island, World world) {
    }

    /** Bords de l'île d'un joueur, compris dedans. */
    record Area(int minX, int minZ, int maxX, int maxZ) {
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
        this.joints = new Joints(plugin.getLogger());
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
        follower.shutdown();
        clerk.shutdown();
        try {
            follower.awaitTermination(5, TimeUnit.SECONDS);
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
    public Component refusal(Player player, World world) {
        return refusal(player, world, islands.getIsland(player));
    }

    Component refusal(Player player, World world, Island island) {
        if (!plugin.isEnabled() || !isLive(player)) {
            return Component.empty();
        }
        // Depuis un parcours ou un duel, les objets sortiraient d'un inventaire prêté ou y entreraient
        if (player.getWorld() != world || !islands.isIslandsWorld(world)) {
            return text("other-world");
        }
        if (island == null || !island.isInside(player.getLocation())) {
            return text(islands.couldBypass(player) ? "no-island-bypass" : "no-island");
        }
        if (!islands.hasPermission(player, island)) {
            return text("no-island-perm");
        }
        // SuperiorSkyblock2 remplace son compte par celui qu'il a commencé : ce qui change entre-temps y manquerait. À la main non plus, rien ne se pose alors
        return island.isBeingRecalculated() ? text("island-counting") : null;
    }

    /**
     * Le joueur est toujours connecté avec cette même session, et vivant (l'inventaire d'un mort est vidé à sa réapparition). Après une déconnexion,
     * isOnline() reste vrai sur l'ancien objet dès que le joueur est revenu, mais son inventaire n'est plus celui du jeu.
     */
    private static boolean isLive(Player player) {
        return player.isConnected() && !player.isDead() && Bukkit.getPlayer(player.getUniqueId()) == player;
    }

    Island island(Player player) {
        return islands.getIsland(player);
    }

    /** Pour copier ou déplacer un morceau d'île ({@link Copier#PRESENT}). */
    public Copier copier() {
        return copier;
    }

    ConfigManager config() {
        return config;
    }

    SHWorldEditJoueur plugin() {
        return plugin;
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
        return itemRefusal(block) == null;
    }

    /** Pourquoi ce bloc ne peut pas être posé (clé de message), ou null. Une torche murale coûte une torche. */
    private String placeRefusal(Material block) {
        Material item = itemOf(block);
        return item != null ? blocks.placeRefusal(new ItemStack(item)) : "invalid-block";
    }

    /** Pareil pour l'objet lui-même : il doit être un bloc. */
    private String itemRefusal(Material item) {
        return item.isItem() ? blocks.placeRefusal(new ItemStack(item)) : "invalid-block";
    }

    @Override
    public boolean removable(Block block) {
        Kind kind = Kind.of(block);
        return Blocks.removable(kind, config.getBannedCut()) && !config.isProtected(block.getWorld(), block.getX(), block.getY(), block.getZ())
            && isEmpty(block.getWorld(), kind, block.getX(), block.getY(), block.getZ());
    }

    @Override
    public boolean full(Block block) {
        return !isEmpty(block.getWorld(), Kind.of(block), block.getX(), block.getY(), block.getZ());
    }

    @Override
    public int itemsPerBlock(BlockData block) {
        return costs.computeIfAbsent(block, b -> {
            Kind placed = placeRefusal(b.getMaterial()) == null ? Kind.of(b).placed() : null;
            return placed == null ? 0 : placed.cutItems;
        });
    }

    @Override
    public int price(BlockData block, Block at) {
        Kind placed = itemsPerBlock(block) == 0 ? null : placed(block);
        return placed == null ? 0 : placed.cost(Kind.of(at));
    }

    /** Nouveaux réglages : ce qui se pose, et combien à la fois, a pu changer. */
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
     * Ce bloc peut-il changer ? D'après son état seul, voir {@link #isEmpty}, {@link #holds} et la config pour le reste. Tout fil.
     *
     * @param placed le bloc à poser, null pour enlever
     */
    static boolean matches(Action action, Kind kind, Kind placed, Set<Material> banned) {
        // sans bloc à poser, il n'y a rien à changer : il ne tient dans aucun état
        return kind != null && (placed != null || action == Action.REMOVE) && switch (action) {
            case REMOVE -> Blocks.removable(kind, banned);
            // comme à la main : dans le vide, à la place de l'herbe ou de la neige, ou avec le même bloc s'il s'y ajoute
            case SET -> kind.replaceable || placed.addsTo(kind) || kind.open && kind.item != placed.item && !kind.twoPart && Blocks.removable(kind, banned);
            case REPLACE -> !kind.replaceable && kind.item != placed.item && !kind.twoPart && Blocks.removable(kind, banned);
        };
    }

    /**
     * L'action enlève-t-elle un bloc de cette case, en rendant ses objets ? Ni une case libre qu'elle remplit, ni un bloc auquel elle ajoute.
     *
     * @param after ce qui vient à sa place
     */
    static boolean takesDown(Action action, Kind before, Kind after) {
        return action == Action.REMOVE || !before.replaceable && !after.addsTo(before);
    }

    /** Ce qui vient à la place de ce bloc : rien, le bloc posé, ou le bloc posé tourné comme celui de sa famille qu'il remplace. */
    static Kind after(Kind placed, Kind before) {
        return placed == null ? Kind.of(Material.AIR) : placed.addsTo(before) || !placed.sameFamily(before) ? placed : placed.placedOver(before);
    }

    /** Ce bloc tiendrait-il là ? Une torche sans mur, un tapis au-dessus du vide tomberaient au premier voisin qui change. Tout fil. */
    static boolean holds(World world, int x, int y, int z, Kind placed) {
        return placed == null || world.getBlockAt(x, y, z).canPlace(placed.data);
    }

    /** Le bloc posé pour ce bloc demandé, null pour enlever. */
    private static Kind placed(BlockData block) {
        return block == null ? null : Kind.of(block).placed();
    }

    /** Il n'a que son état : ni contenu, ni donnée d'un autre plugin. Un lot peut le changer. Tout fil. */
    boolean isPlain(Kind kind) {
        return kind.plain && !kind.tile && !config.getDataBlocks().contains(kind.material);
    }

    /** Numéro des cases dont le bloc est de cette sorte. */
    private static int[] only(Positions cells, Predicate<Kind> which) {
        return IntStream.range(0, cells.size).filter(i -> which.test(cells.kind[i])).toArray();
    }

    /** Le bloc de cette case ne garde rien. Fil principal. */
    private boolean isEmpty(World world, Kind kind, int x, int y, int z) {
        return !kind.tile || !full(world.getBlockAt(x, y, z).getState(false));
    }

    /** L'enlever ferait disparaître quelque chose. Fil principal. */
    boolean full(BlockState state) {
        return Contents.holds(state, config.getWorthlessData());
    }

    /** Il ne quitte pas sa place : il garde des objets ou une créature, ou SuperiorSkyblock2 le retrouve par là où il est. Fil principal. */
    boolean tied(BlockState state) {
        return Contents.keeps(state, config.getWorthlessData()) || state instanceof Sign && islands.isMarker(state.getLocation());
    }

    /** Les joueurs qui se tiennent entre ces deux coins : on ne les emmure pas. Fil principal. */
    private static List<BoundingBox> bodies(World world, int[] a, int[] b) {
        BoundingBox zone = box(a, b);
        return world.getPlayers().stream().filter(p -> p.getGameMode() != GameMode.SPECTATOR).map(Player::getBoundingBox).filter(zone::overlaps).toList();
    }

    static BoundingBox box(int[] a, int[] b) {
        return new BoundingBox(Math.min(a[0], b[0]), Math.min(a[1], b[1]), Math.min(a[2], b[2]), Math.max(a[0], b[0]) + 1, Math.max(a[1], b[1]) + 1, Math.max(a[2], b[2]) + 1);
    }

    /** Pareil pour toute son île, sans lui-même : voir {@link #body}. */
    List<BoundingBox> bodies(World world, Island island, Player self) {
        Area area = Area.of(island);
        List<BoundingBox> bodies = new ArrayList<>();
        for (Player p : world.getPlayers()) {
            if (p != self && p.getGameMode() != GameMode.SPECTATOR && area.contains((int) Math.floor(p.getX()), (int) Math.floor(p.getZ()))) {
                bodies.add(p.getBoundingBox());
            }
        }
        return bodies;
    }

    /** Quelqu'un se tient dans une de ces cases, lui compris. */
    boolean standing(LongSet filled, World world, Island island, Player self) {
        List<BoundingBox> bodies = bodies(world, island, self);
        BoundingBox own = body(self);
        if (own != null) {
            bodies.add(own);
        }
        for (BoundingBox body : bodies) {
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

    /** Celui qui pose, s'il peut se trouver sur le chemin de ses propres blocs ; null sinon. */
    static BoundingBox body(Player self) {
        return self.getGameMode() == GameMode.SPECTATOR ? null : self.getBoundingBox();
    }

    /**
     * La hauteur où seraient ses pieds si ce bloc apparaissait dans ces cases : voir {@link Lift#feet}. NaN aussi s'il ne peut pas être déplacé. Fil principal.
     */
    static double feet(Player self, World world, Kind placed, Lift.Cells filled) {
        BoundingBox body = body(self);
        return body == null ? self.getY() : !Lift.free(self) ? Double.NaN
            : Lift.feet(body, placed.tall(), filled, (x, y, z) -> y < world.getMaxHeight() && y >= world.getMinHeight() && !world.getBlockAt(x, y, z).isPassable());
    }

    /** Ses blocs viennent d'apparaître là où il se tient : il monte dessus. */
    static void lift(Player self, World world, Kind placed, Lift.Cells filled) {
        double feet = feet(self, world, placed, filled);
        if (feet > self.getY() + 1e-3) {
            Lift.raise(self, feet);
        }
    }

    static boolean occupied(List<BoundingBox> bodies, int x, int y, int z) {
        for (BoundingBox body : bodies) {
            if (body.getMinX() < x + 1 && body.getMaxX() > x && body.getMinY() < y + 1 && body.getMaxY() > y && body.getMinZ() < z + 1 && body.getMaxZ() > z) {
                return true;
            }
        }
        return false;
    }

    /** Objet d'un bloc, donné comme bloc (torche murale) ou comme objet (torche). */
    static Material itemOf(Material block) {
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
    public boolean changes(Player player, Action action, Block block, BlockData wanted) {
        requireMainThread();
        World world = block.getWorld();
        int x = block.getX(), y = block.getY(), z = block.getZ();
        Island island = islands.getIsland(player);
        if (island == null || !islands.isIslandsWorld(world) || !Area.of(island).contains(x, z)) {
            return false;
        }
        Kind kind = Kind.of(block), placed = placed(wanted);
        int[] here = {x, y, z};
        return matches(action, kind, placed, config.getBannedCut()) && !config.isProtected(world, x, y, z) && isEmpty(world, kind, x, y, z) && holds(world, x, y, z, placed)
            && (takesDown(action, kind, after(placed, kind)) || placed.tall() == 0 || !occupied(bodies(world, here, here), x, y, z));
    }

    @Override
    public Guess preview(Player player, int[] area, Action action, Block block, BlockData wanted) {
        int x = block.getX(), y = block.getY(), z = block.getZ();
        World world = block.getWorld();
        if (area == null || x < area[0] || z < area[1] || x > area[2] || z > area[3] || y < world.getMinHeight() || y >= world.getMaxHeight() || !world.isChunkLoaded(x >> 4, z >> 4)) {
            return Guess.NO;
        }
        Kind kind = Kind.of(block), placed = placed(wanted);
        if (!matches(action, kind, placed, config.getBannedCut()) || config.isProtected(world, x, y, z) || !holds(world, x, y, z, placed)
            || !takesDown(action, kind, after(placed, kind)) && placed.tall() > 0 && occupied(List.of(player.getBoundingBox()), x, y, z)) {
            return Guess.NO;
        }
        return kind.tile ? Guess.UNSURE : Guess.YES;
    }

    @Override
    public void scan(Player player, Action action, World world, int[] first, int[] last, BlockData wanted, int cap, Consumer<Scan> then) {
        Island island = islands.getIsland(player);
        if (island == null || !islands.isIslandsWorld(world)) {
            read.add(() -> then.accept(EMPTY));
            return;
        }
        Area area = Area.of(island);
        Set<Material> banned = config.getBannedCut();
        Fate fate = new Fate(action, placed(wanted));
        boolean blocks = fate.placed != null && fate.placed.tall() > 0;
        List<BoundingBox> bodies = blocks ? bodies(world, island, player) : List.of();
        BoundingBox own = blocks ? body(player) : null, zone = box(first, last);
        // sa case à lui en fait partie s'il peut monter sur le bloc qui y viendra
        if (own != null && zone.overlaps(own)
            && Double.isNaN(feet(player, world, fate.placed, (x, y, z) -> zone.contains(x + 0.5, y + 0.5, z + 0.5) && matches(action, Kind.of(world.getBlockAt(x, y, z)), fate.placed, banned)))) {
            bodies.add(own);
        }
        aside(() -> {
            try {
                Found found = find(fate, world, first, last, area, banned, bodies, cap, then);
                read.add(found.tiles.isEmpty() ? found::seen : () -> looking.add(found));
            } catch (RuntimeException | LinkageError e) {
                plugin.getLogger().log(Level.SEVERE, "Une zone n'a pas pu être lue", e);
            }
        });
    }

    /** Ce qu'un fil de lecture a trouvé : sur le fil principal, à la prochaine {@link #deliver}. */
    void later(Runnable found) {
        read.add(found);
    }

    /** Lit cela sur un fil de lecture. {@code failed} : ce qu'on en dit s'il échoue. */
    <T> CompletableFuture<T> aside(Supplier<T> reading, T failed) {
        return CompletableFuture.supplyAsync(reading, readers).exceptionally(e -> {
            plugin.getLogger().log(Level.SEVERE, "BuildStick : une lecture a échoué", e);
            return failed;
        });
    }

    /** Fait cela sur un fil de lecture. Rend faux si le plugin s'arrête. */
    boolean aside(Runnable work) {
        try {
            readers.execute(work);
            return true;
        } catch (RejectedExecutionException e) {
            return false;
        }
    }

    @Override
    public void deliver() {
        for (Runnable r; (r = read.poll()) != null; ) {
            guarded(r);
        }
        try {
            fluids.flow();
        } catch (RuntimeException | LinkageError e) {
            plugin.getLogger().log(Level.SEVERE, "BuildStick : de l'eau ou de la lave n'a pas pu se remettre à couler", e);
        }
        long until = System.nanoTime() + LOOKING;
        for (Slow next; (next = looking.peek()) != null; ) {
            Slow slow = next;
            boolean[] waits = {false};
            guarded(() -> waits[0] = !slow.look(until));
            if (waits[0]) {
                break;
            }
            looking.poll();
        }
    }

    private void guarded(Runnable r) {
        try {
            r.run();
        } catch (RuntimeException | LinkageError e) {
            plugin.getLogger().log(Level.SEVERE, "BuildStick : une zone lue n'a pas pu se montrer", e);
        }
    }

    /** Des blocs à contenu : ce qu'ils gardent ne se lit que sur le fil principal, quelques-uns par tick. */
    private interface Slow {
        /** Regarde les suivants, et le dit à qui l'attend une fois tous vus : rend vrai alors. */
        boolean look(long until);
    }

    /**
     * Regarde ces blocs, tout de suite s'ils sont peu nombreux. Fil principal.
     *
     * @param keep ce qu'il faut retenir d'un bloc, null s'il ne convient pas
     * @param then reçoit par case ce qui a été retenu ; ni les autres, ni celles dont le morceau de monde n'est plus là
     */
    <T> void look(World world, long[] cells, Function<BlockState, T> keep, Consumer<Map<Long, T>> then) {
        requireMainThread();
        Map<Long, T> kept = new HashMap<>(cells.length * 2);
        int[] looked = {0};
        Slow slow = until -> {
            for (; looked[0] < cells.length; looked[0]++) {
                if (System.nanoTime() > until) {
                    return false;
                }
                long cell = cells[looked[0]];
                // une panne sur l'un d'eux le laisse où il est
                guarded(() -> {
                    T what = world.isChunkLoaded(ZoneEditor.x(cell) >> 4, ZoneEditor.z(cell) >> 4) ? keep.apply(at(world, cell)) : null;
                    if (what != null) {
                        kept.put(cell, what);
                    }
                });
            }
            then.accept(kept);
            return true;
        };
        if (!looking.isEmpty() || !slow.look(System.nanoTime() + LOOKING)) {
            looking.add(slow);
        }
    }

    /**
     * Des blocs à contenu qui peuvent quitter leur place.
     *
     * @param states tout ce que chacun a, par case
     * @param rare   les cases de ceux qui gardent quelque chose : un bloc neuf ne les remplacerait pas
     */
    record Whole(Map<Long, BlockState> states, Set<Long> rare) {
        static final Whole NONE = new Whole(Map.of(), Set.of());
    }

    /** Regarde ces blocs, et laisse ceux que {@code stays} retient. Fil principal. */
    void whole(World world, long[] cells, Predicate<BlockState> stays, Consumer<Whole> then) {
        Set<Long> rare = new HashSet<>();
        look(world, cells, s -> {
            if (stays.test(s)) {
                return null;
            }
            if (full(s)) {
                rare.add(ZoneEditor.pack(s.getX(), s.getY(), s.getZ()));
            }
            return s.copy();
        }, states -> then.accept(new Whole(states, rare)));
    }

    /** Ces blocs-là gardent encore ce qu'ils gardaient quand on les a regardés, et rien ne les retient. Fil principal. */
    boolean same(World world, Whole looked, Predicate<BlockState> stays) {
        return looked.states.entrySet().stream().allMatch(e -> {
            BlockState now = at(world, e.getKey());
            return !stays.test(now) && Contents.look(now).equals(Contents.look(e.getValue()));
        });
    }

    private static BlockState at(World world, long cell) {
        return world.getBlockAt(ZoneEditor.x(cell), ZoneEditor.y(cell), ZoneEditor.z(cell)).getState(false);
    }

    /** Ce qu'un fil de lecture a trouvé. */
    private final class Found implements Slow {
        private final World world;
        private final Consumer<Scan> then;
        private final long[] cells;
        /** Ce que coûte chacune, et ce qu'elles coûtent ensemble. */
        private final byte[] costs;
        private final BitSet over = new BitSet(), tiles = new BitSet(), full = new BitSet();
        private final Map<Material, Integer> lost = new EnumMap<>(Material.class);
        private int count, looked, price, total, taken;
        private boolean apart, clear;
        /** Le dernier bloc enlevé, et s'il ne rend rien, ou pas sa récolte : le suivant est presque toujours le même. */
        private Kind last;
        private boolean breaks;

        private Found(World world, int most, Consumer<Scan> then) {
            this.world = world;
            this.then = then;
            cells = new long[most];
            costs = new byte[most];
        }

        /** Il y a assez de cases pour bien des clics : les suivantes se comptent seulement. */
        private boolean enough() {
            return count == cells.length;
        }

        /** Ce bloc s'en ira : le joueur en aura-t-il quelque chose ? */
        private void takes(Kind kind) {
            if (kind != last) {
                last = kind;
                breaks = kind.ripe || !kind.tile && blocks.dropsOf(kind.material).isEmpty();
            }
            if (breaks) {
                lost.merge(kind.material, 1, Integer::sum);
            }
        }

        private void add(int x, int y, int z, Kind kind, int cost) {
            total++;
            over.set(count, !kind.replaceable);
            tiles.set(count, kind.tile);
            costs[count] = (byte) cost;
            price += cost;
            cells[count++] = ZoneEditor.pack(x, y, z);
        }

        @Override
        public boolean look(long until) {
            for (int i; (i = tiles.nextSetBit(looked)) >= 0; looked = i + 1) {
                if (System.nanoTime() > until) {
                    return false;
                }
                if (full(world.getBlockAt(ZoneEditor.x(cells[i]), ZoneEditor.y(cells[i]), ZoneEditor.z(cells[i])).getState(false))) {
                    full.set(i);
                    price -= costs[i];
                }
            }
            seen();
            return true;
        }

        private void seen() {
            then.accept(scan());
        }

        /** Toutes, sauf celles dont le bloc garde quelque chose. */
        private Scan scan() {
            if (full.isEmpty()) {
                return new Scan(count == cells.length ? cells : Arrays.copyOf(cells, count), over, total, price, apart, taken, clear, Model.sorted(lost));
            }
            long[] kept = new long[count - full.cardinality()];
            BitSet keptOver = new BitSet();
            int n = 0;
            for (int i = full.nextClearBit(0); i < count; i = full.nextClearBit(i + 1)) {
                keptOver.set(n, over.get(i));
                kept[n++] = cells[i];
            }
            return new Scan(kept, keptOver, total - full.cardinality(), price, apart, taken, clear, Model.sorted(lost));
        }
    }

    /** Hors du fil principal. */
    private Found find(Fate fate, World world, int[] a, int[] b, Area area, Set<Material> banned, List<BoundingBox> bodies, int cap, Consumer<Scan> then) {
        // La zone ramenée dans l'île et dans les hauteurs du monde
        int minX = Math.max(Math.min(a[0], b[0]), area.minX), maxX = Math.min(Math.max(a[0], b[0]), area.maxX);
        int minY = Math.max(Math.min(a[1], b[1]), world.getMinHeight()), maxY = Math.min(Math.max(a[1], b[1]), world.getMaxHeight() - 1);
        int minZ = Math.max(Math.min(a[2], b[2]), area.minZ), maxZ = Math.min(Math.max(a[2], b[2]), area.maxZ);
        if (cap <= 0 || minX > maxX || minY > maxY || minZ > maxZ) {
            return new Found(world, 0, then);
        }
        int stepX = a[0] <= b[0] ? 1 : -1, stepY = a[1] <= b[1] ? 1 : -1, stepZ = a[2] <= b[2] ? 1 : -1;
        Found found = new Found(world, (int) Math.min(cap, (long) (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1)), then);
        for (int cx = minX >> 4; cx <= maxX >> 4 && !found.apart; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4 && !found.apart; cz++) {
                found.apart = !world.isChunkLoaded(cx, cz);
            }
        }
        Reader reader = Reader.of(world);
        for (int y = stepY > 0 ? minY : maxY; y >= minY && y <= maxY; y += stepY) {
            for (int z = stepZ > 0 ? minZ : maxZ; z >= minZ && z <= maxZ; z += stepZ) {
                for (int x = stepX > 0 ? minX : maxX; x >= minX && x <= maxX; x += stepX) {
                    Kind kind = reader.at(x, y, z);
                    found.clear |= kind != null && kind.clear;
                    if (!matches(fate.action, kind, fate.placed, banned)) {
                        continue;
                    }
                    boolean down = fate.takesDown(kind);
                    if (found.enough()) {
                        // à peu près : elles se liront vraiment quand leur tour viendra
                        found.total++;
                        found.price += fate.cost(kind);
                    } else if (config.isProtected(world, x, y, z) || !holds(world, x, y, z, fate.placed)) {
                        continue;
                    } else if (down || !occupied(bodies, x, y, z)) {
                        found.add(x, y, z, kind, fate.cost(kind));
                    } else {
                        found.taken++;
                    }
                    if (down) {
                        found.takes(kind);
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
    public Edit edit(Player player, Action action, World world, long[] cells, BlockData block, int most, boolean more) {
        Material type = action == Action.REMOVE ? null : block.getMaterial();
        String key = type == null ? null : placeRefusal(type);
        Kind placed = type == null || key != null ? null : placed(block);
        if (type != null && key == null && placed == null) {
            key = "invalid-block";
        }
        Component invalid = key == null ? null : Message.chat(config, key).block("type", type).text();
        Edit edit = only(player, action, world, cells, type, placed, invalid, most, new Memory(player, world, more));
        return action == Action.SET || invalid != null ? edit : new Falls(this, player, world, action, cells, edit, false);
    }

    /** Ces cases seulement, sans ce qui ne tenait qu'à elles. */
    Edit only(Player player, Action action, World world, long[] cells, Material type, Kind placed, Component invalid, int most, Memory memory) {
        return Batches.PRESENT && cells.length >= SWAP && (placed == null || isPlain(placed)) ? new SwapEdit(this, player, action, world, cells, type, placed, invalid, most, memory)
            : new Change(player, action, world, cells, type, placed, invalid, most, memory);
    }

    /** Ces cases, une par une : ce qu'un {@link SwapEdit} ne peut pas faire d'un coup. */
    Change slices(Player player, Action action, World world, long[] cells, Material type, Kind placed, int most, Memory memory) {
        return new Change(player, action, world, cells, type, placed, null, most, memory);
    }

    /**
     * Ces blocs viennent de changer d'un coup. Prism les note, et les plugins qui suivent les blocs des joueurs l'apprennent, sans retenir le serveur : ces
     * évènements-là arrivent hors du fil principal, et personne n'y remplace les objets rendus, aucun de ces blocs ne garde rien.
     */
    void tell(Player player, World world, Positions before, Positions now) {
        tell(player, world, Followers.Trip.none(before, now));
    }

    /** Pareil, après un déplacement. */
    void tell(Player player, World world, Followers.Trip trip) {
        if (PrismHook.present()) {
            Positions before = trip.noted().before();
            journal(player, world, List.of(new Trace(System.currentTimeMillis(), before.size, before.x, before.y, before.z, before.kind, trip.noted().now().kind)));
        }
        tellFollowers(player, world, trip.told().before(), trip.told().now());
    }

    private void tellFollowers(Player player, World world, Positions before, Positions now) {
        boolean cut = PlayerCutBlocksEvent.hasListeners(), placed = config.isAnnouncePlaced() && PlayerPlaceBlocksEvent.hasListeners();
        int size = before.size;
        if (!cut && !placed) {
            return;
        }
        follow(() -> {
            if (cut) {
                List<PlayerCutBlocksEvent.CutBlock> gone = new ArrayList<>(size);
                for (int i = 0; i < size; i++) {
                    if (!before.kind[i].material.isAir()) {
                        gone.add(new PlayerCutBlocksEvent.CutBlock(before.x[i], before.y[i], before.z[i], before.kind[i].material));
                    }
                }
                announce(gone.isEmpty() ? null : new PlayerCutBlocksEvent(player, world, gone, true));
            }
            if (placed) {
                List<PlayerPlaceBlocksEvent.PlacedBlock> come = new ArrayList<>(size);
                for (int i = 0; i < size; i++) {
                    if (!now.kind[i].replaceable) {
                        come.add(new PlayerPlaceBlocksEvent.PlacedBlock(now.x[i], now.y[i], now.z[i], now.kind[i].material));
                    }
                }
                announce(come.isEmpty() ? null : new PlayerPlaceBlocksEvent(player, world, come, true));
            }
        });
    }

    private static void announce(Event event) {
        if (event != null) {
            Bukkit.getPluginManager().callEvent(event);
        }
    }

    /** Sur le fil du suivi, après ce qu'on lui a déjà confié. */
    private void follow(Runnable work) {
        try {
            follower.execute(() -> {
                try {
                    work.run();
                } catch (RuntimeException | LinkageError e) {
                    plugin.getLogger().log(Level.WARNING, "Des blocs changés au BuildStick n'ont pas pu être suivis", e);
                }
            });
        } catch (RejectedExecutionException e) {
            // le plugin s'arrête : plus rien ne se défera, et le serveur sauve ses blocs sans nous
        }
    }

    /** Les blocs changés s'écrivent dans Prism, sur le fil des journaux. */
    private void journal(Player player, World world, List<Trace> traces) {
        write(() -> traces.forEach(trace -> {
            // Ces traces attendent leur tour ici plutôt que de se perdre là-bas ; à l'arrêt du serveur, elles partent toutes d'un coup
            while (PrismHook.late() && !clerk.isShutdown()) {
                LockSupport.parkNanos(50_000_000L);
            }
            PrismHook.record(player, world, trace);
        }));
    }

    /** À la fin d'un tick où des blocs ont changé : le compte de chaque île suit, en une fois et dans l'ordre. Il s'enregistre sur le fil du suivi. */
    void settle() {
        if (!tallies.isEmpty()) {
            List<Runnable> rest = tallies.values().stream().map(Blocks.Tally::settle).filter(Objects::nonNull).toList();
            tallies.clear();
            rest.forEach(this::follow);
        }
    }

    void log(Player player, Action action, int changed, int replaced, Material type, Map<ItemStack, Integer> returned) {
        if (changed > 0) {
            write(() -> plugin.getLogManager().logChange(player, action, changed, replaced, type, Blocks.describe(returned)));
        }
    }

    void logUndo(Player player, Action action, int changed, int all, Map<ItemStack, Integer> taken, Map<ItemStack, Integer> given) {
        logUndo(player, action == Action.REMOVE ? "enlevé" : "posé", changed, all, taken, given);
    }

    void logUndo(Player player, String did, int changed, int all, Map<ItemStack, Integer> taken, Map<ItemStack, Integer> given) {
        if (changed > 0) {
            write(() -> plugin.getLogManager().logUndo(player, did, changed, all, Blocks.describe(taken), Blocks.describe(given)));
        }
    }

    void logPaste(Player player, int[] from, int[] to, int changed, Map<ItemStack, Integer> paid) {
        if (changed > 0) {
            write(() -> plugin.getLogManager().logPaste(player, from, to, changed, Blocks.describe(paid)));
        }
    }

    /** Des blocs viennent d'apparaître dans ces chunks : le calcul du niveau de l'île devra les lire. */
    void occupied(Island island, World world, long[] chunks) {
        if (chunks.length > 0) {
            Blocks.markChunksDirty(island, world, chunks);
        }
    }

    Blocks.Tally tally(Island island) {
        return tallies.computeIfAbsent(island.getUniqueId(), id -> blocks.new Tally(island));
    }

    /** Des blocs changés, tels que Prism les lit. L'action qui grandit ensuite n'écrit que plus loin dans ces tableaux. */
    private record Trace(long at, int size, int[] xs, int[] ys, int[] zs, Kind[] befores, Kind[] afters) implements PrismHook.Changes {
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

    /** Une action qui change ses blocs un par un, par tranches. */
    final class Change implements Edit {
        private final Player player;
        private final Action action;
        private final World world;
        private long[] cells;
        private final Material type;
        private final Fate fate;
        private final Component invalid;
        private final Memory memory;
        private final List<Trace> traces = new ArrayList<>();
        private final Map<ItemStack, Integer> returned = Blocks.items();
        private int next, left, changed, replaced;
        private boolean done;

        private Change(Player player, Action action, World world, long[] cells, Material type, Kind placed, Component invalid, int most, Memory memory) {
            this.player = player;
            this.action = action;
            this.world = world;
            this.cells = cells;
            this.type = type;
            this.fate = new Fate(action, placed);
            this.invalid = invalid;
            this.memory = memory;
            left = most;
        }

        /** Elle finit ce qu'un {@link SwapEdit} a commencé : ces blocs-là sont déjà changés. */
        void after(int changed, int replaced, Map<ItemStack, Integer> returned) {
            this.changed = changed;
            this.replaced = replaced;
            this.returned.putAll(returned);
        }

        /** Et ces cases-là ensuite, comme si elles étaient venues avec les premières. */
        void then(long[] cells) {
            this.cells = cells;
            next = 0;
            done = false;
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
            ZoneManager.this.settle();
            written(player, world, traces);
        }

        @Override
        public void end() {
            settle();
            log(player, action, changed, replaced, type, returned);
        }
    }

    /** Ces traces-là partent aux journaux. */
    private void written(Player player, World world, List<Trace> traces) {
        if (!traces.isEmpty()) {
            journal(player, world, List.copyOf(traces));
            traces.clear();
        }
    }

    private static void trace(List<Trace> traces, Positions before, Positions now) {
        if (PrismHook.present()) {
            traces.add(new Trace(System.currentTimeMillis(), before.size, before.x, before.y, before.z, before.kind, now.kind));
        }
    }

    /** Une tranche : relecture, calcul de ce que le joueur peut faire, objets pris, blocs changés, contrôle, objets rendus. */
    private Result change(Change work, Job job, int from, int to) {
        Action action = work.action;
        Fate fate = work.fate;
        Kind placed = fate.placed;
        BitSet withNext = new BitSet();
        Positions targets = select(job, fate, work.cells, from, to, withNext, work.left);
        ItemStack template = placed == null ? null : new ItemStack(placed.item);

        ZonePlan plan = plan(job, fate, targets, withNext, template, work.left);
        int amount = plan.count(), price = fate.price(targets, amount);
        Stop stop = plan.stop();
        if (amount > 0 && template != null) {
            int taken = pockets.take(job.player, template, price);
            if (taken < price) {
                // Pages d'inventaire occupées entre-temps : seuls les objets vraiment pris sont posés
                while (price > taken) {
                    price -= fate.cost(targets.kind[--amount]);
                }
                stop = Stop.BLOCKS;
                pockets.give(job.player, template, taken - price);
            }
        }
        if (amount == 0) {
            return nothing(action, stop);
        }

        Throwable error = write(job.world, targets, amount, fate::of);
        Positions done = changed(job, targets, amount, placed == null ? Material.AIR : placed.material);
        int missed = amount - done.size;
        if (missed > 0 && template != null) {
            pockets.give(job.player, template, price - fate.price(done, done.size));
        }
        if (missed > 0 || error != null) {
            stop = Stop.ERROR;
            plugin.getLogger().log(Level.SEVERE, "Erreur pendant une action au BuildStick de " + job.player.getName()
                + " (" + done.size + "/" + amount + " blocs changés, le reste lui est rendu)", error);
        }
        if (done.size == 0) {
            return nothing(action, stop);
        }
        Positions now = done.with(fate::of);
        trace(work.traces, done, now);

        // Des blocs ordinaires : personne ne remplace leurs objets, et ceux qui les suivent l'apprennent sans retenir le serveur
        boolean plain = done.kinds().keySet().stream().allMatch(k -> (k.replaceable || isPlain(k)) && (placed == null || isPlain(fate.of(k))));
        // Les blocs que l'action a enlevés rendent leurs objets
        BitSet lost = new BitSet();
        Map<Material, List<ItemStack>> returned = new EnumMap<>(Material.class);
        int[] old = only(done, fate::takesDown);
        if (old.length > 0) {
            Positions gone = old.length == done.size ? done : done.only(old);
            BitSet others = new BitSet();
            Map<ItemStack, Integer> drops = takeDown(job, gone, plain ? null : blocks.announceCut(job.player, job.world, gone), others, returned);
            others.stream().forEach(i -> lost.set(old[i]));
            pockets.give(job.player, drops);
            drops.forEach((item, n) -> work.returned.merge(item, n, Integer::sum));
        }
        // Une dalle complétée : l'île en avait une, elle en a deux
        int[] added = only(done, k -> fate.had(k) && !fate.takesDown(k));
        if (added.length > 0) {
            tally(job.island).add(done.only(added), -1);
        }
        // Blocs et objets sont justes : une panne d'ici à la fin n'enlèverait rien au joueur
        if (placed != null) {
            appeared(job, now, !plain);
        }
        if (plain) {
            tellFollowers(job.player, job.world, done, now);
        }
        long[] keys = done.keys();
        work.memory.add(new Done(action, job.island, done, template, fate.all(), returned, lost, plain), keys);
        joints.connect(job.world, now, placed != null && placed.joins);
        fluids.wake(job.world, Fluids.around(new Reader(job.world)::at, done, now));
        if (placed != null && placed.tall() > 0) {
            lift(job.player, job.world, placed, among(keys));
        }
        return new Result(action, done.size, placed == null ? 0 : old.length, keys, stop, null);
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
     * deux fois ses objets. S'arrête un peu après {@code limit}, ce qui reste à son outil.
     *
     * @param withNext reçoit le numéro des moitiés (porte, lit, grande plante) dont l'autre suit
     */
    private Positions select(Job job, Fate fate, long[] cells, int from, int to, BitSet withNext, int limit) {
        Area area = Area.of(job.island);
        Reader reader = new Reader(job.world);
        Set<Material> banned = config.getBannedCut();
        int most = Math.min(to - from, limit) + 1;
        LongSet seen = new LongSet(2 * (to - from));
        List<BoundingBox> bodies = fate.placed == null || fate.placed.tall() == 0 ? List.of() : obstacles(job, fate, cells, from, to);
        Positions targets = new Positions(most);
        for (int c = from; c < to; c++) {
            if (targets.size > limit) {
                break;
            }
            long cell = cells[c];
            int x = ZoneEditor.x(cell), y = ZoneEditor.y(cell), z = ZoneEditor.z(cell);
            Kind kind = area.contains(x, z) ? reader.at(x, y, z) : null;
            if (!matches(fate.action, kind, fate.placed, banned) || !seen.add(cell) || config.isProtected(job.world, x, y, z)
                || !isEmpty(job.world, kind, x, y, z) || !holds(job.world, x, y, z, fate.placed) || !bodies.isEmpty() && !fate.takesDown(kind) && occupied(bodies, x, y, z)) {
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

    /** Les joueurs que ces cases emmureraient. Lui n'en est pas s'il peut monter sur ses blocs. */
    private List<BoundingBox> obstacles(Job job, Fate fate, long[] cells, int from, int to) {
        List<BoundingBox> bodies = bodies(job.world, corner(cells, from, to, false), corner(cells, from, to, true));
        BoundingBox own = bodies.isEmpty() ? null : body(job.player);
        if (own == null || !bodies.contains(own)) {
            return bodies;
        }
        Lift.Cells asked = among(Arrays.copyOfRange(cells, from, to));
        Set<Material> banned = config.getBannedCut();
        double feet = feet(job.player, job.world, fate.placed, (x, y, z) -> asked.at(x, y, z) && matches(fate.action, Kind.of(job.world.getBlockAt(x, y, z)), fate.placed, banned));
        return Double.isNaN(feet) ? bodies : bodies.stream().filter(b -> !b.equals(own)).toList();
    }

    private static Lift.Cells among(long[] cells) {
        LongSet all = new LongSet(cells.length);
        for (long cell : cells) {
            all.add(cell);
        }
        return (x, y, z) -> all.contains(ZoneEditor.pack(x, y, z));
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

    /**
     * Combien de ces blocs il peut changer, d'après ce qu'il porte. Tout fil.
     *
     * @param kinds reçoit les objets que les blocs enlevés rendent
     */
    ZonePlan plan(Fate fate, Positions targets, BitSet withNext, int limit, Stock stock, ItemStack template, List<ItemStack> kinds) {
        Map<Kind, ZonePlan.Drop[]> drops = drops(fate, targets, kinds);
        ZonePlan.Drop[] nothing = {};
        return ZonePlan.of(targets.size, withNext, limit, template == null ? ZonePlan.Supply.NONE : stock.supply(template, kinds), i -> fate.cost(targets.kind[i]),
            i -> drops.getOrDefault(targets.kind[i], nothing), stock.room(kinds));
    }

    /** Ce que rend chacun des blocs que l'action enlève. */
    private Map<Kind, ZonePlan.Drop[]> drops(Fate fate, Positions targets, List<ItemStack> kinds) {
        Map<Kind, ZonePlan.Drop[]> drops = new IdentityHashMap<>();
        Kind last = null;
        for (int i = 0; i < targets.size; i++) {
            Kind kind = targets.kind[i];
            if (kind != last && fate.takesDown(kind) && !drops.containsKey(kind)) {
                drops.put(kind, dropsOf(kind, kinds));
            }
            last = kind;
        }
        return drops;
    }

    /** Combien de ces blocs le joueur peut changer avec ce qui reste à son outil, ses objets et sa place. */
    private ZonePlan plan(Job job, Fate fate, Positions targets, BitSet withNext, ItemStack template, int limit) {
        List<ItemStack> kinds = new ArrayList<>();
        Map<Kind, ZonePlan.Drop[]> drops = drops(fate, targets, kinds);
        // Ce qu'il porte suffit le plus souvent. Ses autres pages ne s'ouvrent que s'il en faut plus
        PagesHook.Worn worn = PagesHook.Worn.of(job.player);
        ZonePlan plan = plan(job.player, worn, fate, targets, withNext, template, limit, kinds, drops, false);
        return plan.stop() == Stop.BLOCKS || plan.stop() == Stop.ROOM ? plan(job.player, worn, fate, targets, withNext, template, limit, kinds, drops, true) : plan;
    }

    private ZonePlan plan(Player player, PagesHook.Worn worn, Fate fate, Positions targets, BitSet withNext, ItemStack template, int limit, List<ItemStack> kinds,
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
            supply = new ZonePlan.Supply(pages ? pockets.count(player, template) : IntStream.of(piles).sum(), piles, template.getMaxStackSize(), kinds.indexOf(template));
        }
        ZonePlan.Drop[] nothing = {};
        return ZonePlan.of(targets.size, withNext, limit, supply, i -> fate.cost(targets.kind[i]), i -> drops.getOrDefault(targets.kind[i], nothing), room);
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
     * @param event    ce que les autres plugins en ont dit, null : rien
     * @param replaced reçoit le numéro des blocs dont un autre plugin a remplacé les objets
     * @param returned reçoit les objets que chaque sorte de bloc rend
     * @return les objets à rendre au joueur, sans les donner
     */
    private Map<ItemStack, Integer> takeDown(Job job, Positions removed, PlayerCutBlocksEvent event, BitSet replaced, Map<Material, List<ItemStack>> returned) {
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

    /** Retient ce que fait une action, morceau après morceau : elle se défait en entier, le temps réglé dans la config. */
    final class Memory {
        private final Player player;
        private final World world;
        /** Elle continue la dernière action de ce joueur, et toutes deux se défont ensemble ; sinon elle la remplace. */
        private final boolean more;
        /** Elle enlève ce qui ne tenait qu'aux blocs d'une autre ({@link Falls}), qui est encore sa dernière : ils reviendront juste après eux. */
        private final boolean falls;
        /** Faux : rien ne s'en retient, elle ne se défera pas. */
        private final boolean kept;
        private UndoLedger.Pose<Done> pose;

        Memory(Player player, World world, boolean more) {
            this(player, world, more, false, true);
        }

        private Memory(Player player, World world, boolean more, boolean falls, boolean kept) {
            this.player = player;
            this.world = world;
            this.more = more;
            this.falls = falls;
            this.kept = kept;
        }

        void add(Done done, long[] keys) {
            int seconds = config.getUndoTime();
            if (seconds <= 0 || !kept) {
                return;
            }
            if (pose != null && undoable.extend(pose, keys)) {
                pose.data.add(done);
                return;
            }
            UUID playerId = player.getUniqueId();
            UndoLedger.Pose<Done> last = falls ? undoable.find(playerId, 0) : null;
            done.falls = falls;
            pose = !falls ? undoable.record(playerId, world.getUID(), keys, done, more) : last == null ? null : undoable.join(last, keys, done);
            if (pose != null) {
                // Seulement le numéro : la tâche ne garde pas en mémoire une action déjà défaite ou remplacée
                int id = pose.id;
                Bukkit.getScheduler().runTaskLater(plugin, () -> undoable.forget(playerId, id), seconds * 20L);
            }
        }
    }

    /** Pour ce qui tombe avec les blocs de la dernière action de ce joueur : voir {@link Done#falls}. {@code kept} faux : elle est en train de se défaire. */
    Memory falling(Player player, World world, boolean kept) {
        return new Memory(player, world, true, true, kept);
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

    /** Pareil, et s'il s'est accroché à un bloc d'une de ces actions, il s'en ira avec lui ({@link Falls}). Tout fil. */
    public void blockPlaced(Block block) {
        blockChanged(block);
        if (Falls.leans(Kind.of(block.getBlockData()))) {
            undoable.hang(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
        }
    }

    @Override
    public Edit undo(Player player) {
        UndoLedger.Pose<Done> last = undoable.find(player.getUniqueId(), 0);
        World world = last == null ? null : Bukkit.getWorld(last.world);
        Edit all = new UndoAll(player, last);
        long[] hung = world == null ? NO_CELLS : undoable.hung(last);
        return hung.length == 0 ? all : new Falls(this, player, world, last.data.action, hung, all, true);
    }

    private Edit undo(Player player, UndoLedger.Pose<Done> pose) {
        World world = pose == null ? null : Bukkit.getWorld(pose.world);
        if (world != null && pose.data.after != null) {
            return new PasteUndo(this, player, pose, world);
        }
        return Batches.PRESENT && world != null && pose.data.plain && undoable.size(pose) >= SWAP ? new SwapUndo(this, player, pose, world) : new Undo(player, pose);
    }

    /**
     * Une zone remplie en plusieurs fois se défait en entier, de la dernière fois à la première, tant que ce qu'elles rendent tient chez le joueur : une tour de
     * cinquante mille blocs ne tombe pas à ses pieds. Le reste se défait la fois d'après. Ce qui était tombé avec des blocs ({@link Falls}) revient dans le même
     * instant, quand ils sont tous là, et sans se compter ; une torche dont il s'est servi depuis ne retient pas ce qui vient encore ensuite.
     */
    private final class UndoAll implements Edit {
        private final Player player;
        private UndoLedger.Pose<Done> pose;
        private Edit now;

        private UndoAll(Player player, UndoLedger.Pose<Done> last) {
            this.player = player;
            pose = last;
            now = undo(player, pose);
        }

        @Override
        public void prepare() {
            now.prepare();
        }

        @Override
        public boolean waits() {
            return now.waits();
        }

        @Override
        public Result step(int count) {
            Result done = null;
            while (true) {
                boolean falls = pose != null && pose.data.falls;
                Result r = now.step(count);
                if (!falls) {
                    done = r;
                } else {
                    Result counted = done == null ? nothing(r.action(), Stop.NONE) : done;
                    done = new Result(counted.action(), counted.changed(), counted.replaced(), counted.cells(), r.stop(), r.refusal());
                }
                if (!now.done() || !next(r.stop(), falls) || !pose.data.falls) {
                    return done;
                }
            }
        }

        /** Passe à celle que celle-ci continuait. Rend faux s'il n'y en a pas, ou s'il reste de celle-ci à défaire. */
        private boolean next(Stop stop, boolean falls) {
            UndoLedger.Pose<Done> before = pose == null ? null : pose.before;
            if (before == null || stop != Stop.NONE && !(falls && stop == Stop.BLOCKS && undoable.claim(pose, 0)) || undoable.find(player.getUniqueId(), before.id) != before) {
                return false;
            }
            now.end();
            pose = before;
            now = undo(player, pose);
            return true;
        }

        @Override
        public boolean done() {
            return now.done();
        }

        @Override
        public void settle() {
            now.settle();
        }

        @Override
        public void end() {
            now.end();
        }
    }

    Undo undoSlices(Player player, UndoLedger.Pose<Done> pose) {
        return new Undo(player, pose);
    }

    /** Pourquoi il ne peut pas défaire cette action maintenant, null s'il le peut. */
    Component undoRefusal(Player player, World world, Island island, UndoLedger.Pose<Done> pose) {
        if (pose == null || undoable.find(player.getUniqueId(), pose.id) != pose) {
            return text("undo-none");
        }
        Component refusal = refusal(player, world, island);
        return refusal == null && !island.getUniqueId().equals(pose.data.island.getUniqueId()) ? text("no-island") : refusal;
    }

    /** Une action qui se défait bloc par bloc, de sa dernière case à la première. */
    final class Undo implements Edit {
        private final Player player;
        private final UndoLedger.Pose<Done> pose;
        private final Action action;
        private final int all;
        private final World world;
        private final List<Trace> traces = new ArrayList<>();
        private final Map<ItemStack, Integer> taken = Blocks.items(), given = Blocks.items();
        private int changed;
        private boolean done;

        private Undo(Player player, UndoLedger.Pose<Done> pose) {
            this.player = player;
            this.pose = pose;
            action = pose == null ? Action.SET : pose.data.action;
            all = pose == null ? 0 : undoable.size(pose);
            world = pose == null ? player.getWorld() : Bukkit.getWorld(pose.world);
        }

        @Override
        public boolean waits() {
            return !done && pose != null && !undoable.followed(pose);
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
            Component refusal = undoRefusal(player, world, island, pose);
            if (refusal != null) {
                done = true;
                return new Result(action, 0, 0, NO_CELLS, Stop.REFUSED, refusal);
            }
            if (!undoable.followed(pose)) {
                return nothing(action, Stop.NONE);
            }
            Positions cells = pose.data.cells;
            int from = Math.max(0, cells.size - Math.max(1, count));
            // les deux moitiés d'une porte reviennent ensemble
            if (from > 0 && action == Action.REMOVE && isPair(cells, from - 1)) {
                from--;
            }
            // Lire un chunk absent figerait le serveur le temps de le charger
            if (!isLoaded(world, cells, from)) {
                done = true;
                return new Result(action, 0, 0, NO_CELLS, Stop.REFUSED, text("undo-too-far"));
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
            ZoneManager.this.settle();
            written(player, world, traces);
        }

        @Override
        public void end() {
            settle();
            logUndo(player, action, changed, all, taken, given);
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
            return nothing(done.action, Stop.BLOCKS);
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
            return new Result(done.action, 0, 0, NO_CELLS, Stop.REFUSED, text("undo-none"));
        }
        work.pose.data.cut(from + start);
        if (groups.isEmpty()) {
            return nothing(done.action, stop);
        }
        Map<ItemStack, Integer> taken = needed(done, groups);
        taken.replaceAll((item, amount) -> pockets.take(player, item, amount));
        // Pages d'inventaire occupées entre-temps : seuls les blocs dont on a vraiment repris les objets reviennent
        Map<ItemStack, Integer> change = new HashMap<>(taken);
        List<int[]> back = groups.subList(affordable(done, groups, change), groups.size());
        Positions cells = done.cells;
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
        Map<ItemStack, Integer> given = done.template == null || returned.size == 0 ? Map.of() : pickUp(job, done, returned, !done.plain);
        given.forEach((item, amount) -> work.given.merge(item, amount, Integer::sum));
        // Ensemble : ce qui revient et ce qui est rendu se rangent mieux en une fois
        given.forEach((item, amount) -> change.merge(item, amount, Integer::sum));
        pockets.give(player, change);
        if (returned.size == 0) {
            return nothing(done.action, stop);
        }
        int[] old = only(returned, done::tookDown), added = only(returned, done::addedTo);
        if (old.length > 0) {
            appeared(job, old.length == returned.size ? returned : returned.only(old), !done.plain);
        }
        if (added.length > 0) {
            tally(job.island).add(returned.only(added), 1);
        }
        Positions gone = returned.with(done.placed::get);
        if (done.plain) {
            tellFollowers(player, job.world, gone, returned);
        }
        trace(work.traces, gone, returned);
        joints.connect(job.world, returned, true);
        fluids.wake(job.world, Fluids.around(reader::at, gone, returned));
        return new Result(done.action, returned.size, done.template == null ? 0 : old.length, returned.keys(), stop, null);
    }

    /**
     * Les cases restées comme l'action les a laissées, par groupes à remettre ensemble : une case, ou les deux moitiés d'une
     * porte. Encore libres si l'action les avait vidées, sinon le bloc posé là, dans son sens, ni doublé, ni entamé, ni rempli ;
     * raccordé ou non à ses voisins ({@link Kind#stillAsPlaced}).
     *
     * @param still numéro des cases que rien n'a touchées depuis
     */
    private List<int[]> intact(Job job, Done done, int[] still) {
        Positions cells = done.cells;
        Area area = Area.of(job.island);
        Reader reader = new Reader(job.world);
        BitSet intact = new BitSet(cells.size);
        for (int i : still) {
            int x = cells.x[i], y = cells.y[i], z = cells.z[i];
            Kind now = area.contains(x, z) ? reader.at(x, y, z) : null;
            boolean same = now != null && (done.action == Action.REMOVE ? now.replaceable
                : now.stillAsPlaced(done.placed.get(cells.kind[i])) && !(now.tile && Contents.used(job.world.getBlockAt(x, y, z).getState(false))));
            if (same && !done.lost.get(i) && !config.isProtected(job.world, x, y, z) && isEmpty(job.world, now, x, y, z)) {
                intact.set(i);
            }
        }
        return groups(done, intact);
    }

    /** Ces cases-là, par groupes à remettre ensemble. */
    static List<int[]> groups(Done done, BitSet intact) {
        Positions cells = done.cells;
        List<int[]> groups = new ArrayList<>(intact.cardinality());
        for (int i = 0; i < cells.size; i++) {
            if (i + 1 < cells.size && done.action == Action.REMOVE && isPair(cells, i)) {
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
    static Map<ItemStack, Integer> needed(Done done, List<int[]> groups) {
        Map<Kind, int[]> amounts = new IdentityHashMap<>();
        for (int[] group : groups) {
            for (int i : group) {
                amounts.computeIfAbsent(done.cells.kind[i], k -> new int[1])[0]++;
            }
        }
        Map<ItemStack, Integer> needed = Blocks.items();
        amounts.forEach((kind, n) -> forEachReturned(done, kind, (item, amount) -> needed.merge(item, amount * n[0], Integer::sum)));
        return needed;
    }

    /** À partir de quel groupe ces objets suffisent, en partant du dernier. {@code purse} garde ce qui n'a pas servi. */
    static int affordable(Done done, List<int[]> groups, Map<ItemStack, Integer> purse) {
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

    /**
     * À partir de quel groupe ce que l'action reprendrait à l'île tient chez le joueur, de la fin vers le début.
     *
     * @param room combien il peut encore recevoir du bloc posé
     */
    static int fitting(Done done, List<int[]> groups, int room) {
        int left = room;
        for (int g = groups.size() - 1; g >= 0; g--) {
            for (int i : groups.get(g)) {
                left -= done.placed.get(done.cells.kind[i]).cost(done.cells.kind[i]);
            }
            if (left < 0) {
                return g + 1;
            }
        }
        return 0;
    }

    /** Objets que l'action avait rendus pour ce groupe de blocs. Une porte en rend un pour ses deux moitiés. */
    private static void forEachReturned(Done done, int[] group, BiConsumer<ItemStack, Integer> visitor) {
        for (int i : group) {
            forEachReturned(done, done.cells.kind[i], visitor);
        }
    }

    private static void forEachReturned(Done done, Kind block, BiConsumer<ItemStack, Integer> visitor) {
        int units = done.tookDown(block) ? block.cutItems : 0;
        if (units == 0) {
            return;
        }
        for (ItemStack item : done.returned.getOrDefault(block.material, List.of())) {
            visitor.accept(item.asOne(), item.getAmount() * units);
        }
    }

    /** Les blocs posés par l'action viennent de laisser ces cases : sortis du compte de l'île. Rend leurs objets, sans les donner. */
    private Map<ItemStack, Integer> pickUp(Job job, Done done, Positions back, boolean announce) {
        Positions left = back.with(done.placed::get);
        // Un plugin qui garde des données sur un de ces blocs peut remplacer l'objet rendu pour lui
        PlayerCutBlocksEvent event = announce ? blocks.announceCut(job.player, job.world, left) : null;
        Map<ItemStack, Integer> items = Blocks.items();
        int own = 0;
        for (int i = 0; i < left.size; i++) {
            List<ItemStack> others = event == null ? null : event.getDrops(i);
            if (others == null) {
                own += left.kind[i].cost(back.kind[i]);
            } else {
                Blocks.addItems(items, others);
            }
        }
        if (own > 0) {
            items.merge(done.template, own, Integer::sum);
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
     * plugins, tout de suite si {@code announce} et si la config le demande.
     */
    private void appeared(Job job, Positions now, boolean announce) {
        tally(job.island).add(now, 1);
        occupied(job.island, job.world, now.chunks());
        if (announce && config.isAnnouncePlaced() && PlayerPlaceBlocksEvent.hasListeners()) {
            Bukkit.getPluginManager().callEvent(new PlayerPlaceBlocksEvent(job.player, job.world, now.placed(i -> now.kind[i].material), false));
        }
    }

    Component text(String key) {
        return Message.chat(config, key).text();
    }

    static Result nothing(Action action, Stop stop) {
        return new Result(action, 0, 0, NO_CELLS, stop, null);
    }

    /** Panne imprévue au milieu d'une tranche : l'état exact est inconnu, tout est journalisé pour une vérification à la main. */
    Result failed(Player player, World world, Action action, RuntimeException e) {
        plugin.getLogger().log(Level.SEVERE, "Action au BuildStick (" + action + ") de " + player.getName() + " interrompue dans "
            + world.getName() + ". À vérifier et rendre à la main si besoin.", e);
        return nothing(action, Stop.ERROR);
    }

    /**
     * Toute la sûreté d'une tranche vient de ce que rien d'autre ne bouge pendant elle. Ce n'est vrai que sur le fil principal, hors des fils des mondes, où
     * {@code Bukkit.isPrimaryThread()} répond pourtant vrai.
     */
    void requireMainThread() {
        if (Thread.currentThread() != main) {
            throw new IllegalStateException("ZoneEditor s'appelle depuis une tâche du planificateur, sur le fil principal du serveur");
        }
    }
}

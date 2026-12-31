package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import net.milkbowl.vault.economy.Economy;
import org.Cry_Legende.sHWorldEditJoueur.SHWorldEditJoueur;
import org.Cry_Legende.sHWorldEditJoueur.api.BuildSticks;
import org.Cry_Legende.sHWorldEditJoueur.config.ConfigManager;
import org.Cry_Legende.sHWorldEditJoueur.managers.Copier;
import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneEditor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Fence;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.ToDoubleFunction;
import java.util.logging.Level;

/**
 * Les BuildSticks : qui en a un en main, et ce que ses clics demandent. Les mondes tournent sur plusieurs fils : un évènement ne fait que noter, le tick du
 * serveur s'en occupe ({@link StickSession}).
 */
public final class StickManager implements Listener, BuildSticks {

    public static final String PERMISSION = "shworldeditjoueur.buildstick";
    /** Copier et déplacer, quand ce n'est pas ouvert à tous (buildsticks.yml, advanced). */
    static final String ADVANCED = "shworldeditjoueur.advanced";
    /** Le staff : il voit les zones de tout le monde. */
    private static final String ZONES = "shworldeditjoueur.zones";
    /** Un jeu qui vient de tout effacer retrouve son monde avant qu'on ne lui montre une zone (ms). */
    private static final long BLIND = 1000;

    /** Le jeu les dit « utilisables », mais ils ne font que s'allumer. */
    private static final Set<Material> ONLY_GLOW = EnumSet.of(Material.REDSTONE_ORE, Material.DEEPSLATE_REDSTONE_ORE);

    private final SHWorldEditJoueur plugin;
    private final ZoneEditor editor;
    private final StickItems items;
    private final BlockShapes shapes;

    private final Map<UUID, StickSession> sessions = new ConcurrentHashMap<>();
    /** Les zones des joueurs partis, et jusqu'à quand. */
    private final Map<UUID, Kept> kept = new ConcurrentHashMap<>();
    private final Set<UUID> toCheck = ConcurrentHashMap.newKeySet();
    private final FarChunks chunks;
    private final PlayerFiles files;
    private final Models models;
    private final SiteStore store;
    /** Ceux dont les chantiers de la dernière fois se lisent encore. */
    private final Set<UUID> loading = ConcurrentHashMap.newKeySet();
    private NameDialog names;
    /** Ceux dont le jeu vient de tout effacer, et jusqu'à quand attendre. */
    private final Map<UUID, Long> blind = new ConcurrentHashMap<>();
    /** Écrit sur un joueur qui ne veut pas voir les zones des autres. */
    private final NamespacedKey unseen;
    private final boolean vault = Bukkit.getPluginManager().getPlugin("Vault") != null;
    private final StickPackets packets = new StickPackets(this);
    private BukkitTask task;
    /** Le fil des aperçus ({@link StickSight}). */
    private final ScheduledExecutorService sights = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "SHWorldEditJoueur aperçu");
        thread.setDaemon(true);
        return thread;
    });
    /** Les étiquettes des autres que chacun a sous les yeux. À ce fil seulement. */
    private final Map<UUID, List<ZoneDisplay>> theirs = new HashMap<>();
    /** Ce que le tick en cours demande à {@link #sights}. Fil principal, celui qui active les plugins. */
    private final List<Runnable> shown = new ArrayList<>();
    private final Thread main = Thread.currentThread();
    private volatile boolean ticking;
    private long spent, ticks;
    /** Ceux dont une grande zone n'est pas finie : chacun son tour, une tranche à la fois. */
    private final Deque<StickSession> working = new ArrayDeque<>();

    private record Kept(StickSession.Plan plan, long until) {
    }

    public StickManager(SHWorldEditJoueur plugin, ZoneEditor editor) {
        this.plugin = plugin;
        this.editor = editor;
        this.items = new StickItems(plugin, this);
        this.shapes = new BlockShapes(plugin.getLogger());
        this.unseen = new NamespacedKey(plugin, "others_zones_off");
        this.chunks = new FarChunks(plugin);
        this.files = new PlayerFiles(plugin);
        this.models = new Models(files);
        this.store = new SiteStore(files);
    }

    public void start() {
        names = new NameDialog(plugin);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.getServer().getPluginManager().registerEvents(items, plugin);
        plugin.getServer().getPluginManager().registerEvents(new StickMenu.Clicks(this), plugin);
        PacketEvents.getAPI().getEventManager().registerListener(packets);
        items.convert();
        store.clean(config().getSticks().sites.kept());
        for (Player player : Bukkit.getOnlinePlayers()) {
            toCheck.add(player.getUniqueId());
            load(player.getUniqueId());
        }
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 1, 1);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
        }
        try {
            PacketEvents.getAPI().getEventManager().unregisterListener(packets);
        } catch (RuntimeException | LinkageError ignored) {
            // PacketEvents s'est arrêté avant nous
        }
        items.stop();
        for (StickSession session : sessions.values()) {
            try {
                session.close();
            } catch (RuntimeException | LinkageError e) {
                // une panne chez l'un ne perd pas les chantiers des autres
                plugin.getLogger().log(Level.SEVERE, "BuildStick : la séance de " + session.player().getName() + " s'est mal fermée", e);
            }
        }
        sessions.clear();
        files.stop();
        if (names != null) {
            names.stop();
        }
        sights.shutdown();
        try {
            // ce qui était montré s'efface chez eux avant que le plugin ne disparaisse
            sights.awaitTermination(1, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (StickMenu.ours(player.getOpenInventory().getTopInventory())) {
                player.closeInventory();
            }
        }
    }

    /** Nouveaux réglages : les BuildSticks qui circulent se refont, ceux en main tout de suite. */
    public void reload() {
        items.convert();
        sessions.values().forEach(StickSession::dirty);
        // une recharge ouverte montrerait les anciens prix
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (StickMenu.ours(player.getOpenInventory().getTopInventory())) {
                player.closeInventory();
            }
        }
    }

    SHWorldEditJoueur plugin() {
        return plugin;
    }

    ConfigManager config() {
        return plugin.getConfigManager();
    }

    /** Ce son, chez ce joueur seul. */
    void play(Player player, Cue cue) {
        config().getSticks().play(player, cue, 1, 1);
    }

    ZoneEditor editor() {
        return editor;
    }

    /** Les SHCoins des joueurs, null sans Vault ou sans plugin d'argent : la recharge n'est alors pas proposée. */
    Economy money() {
        if (!vault) {
            return null;
        }
        RegisteredServiceProvider<Economy> found = plugin.getServer().getServicesManager().getRegistration(Economy.class);
        return found == null ? null : found.getProvider();
    }

    StickItems items() {
        return items;
    }

    BlockShapes shapes() {
        return shapes;
    }

    FarChunks chunks() {
        return chunks;
    }

    Copier copier() {
        return plugin.getZoneManager().copier();
    }

    Models models() {
        return models;
    }

    SiteStore store() {
        return store;
    }

    /** Ses chantiers de la dernière fois ne sont pas encore lus. */
    boolean loading(Player player) {
        return loading.contains(player.getUniqueId());
    }

    /** Ses chantiers de la dernière fois lui reviennent, même sans BuildStick en main. */
    private void load(UUID id) {
        if (loading.add(id)) {
            store.load(id, config().getSticks().sites.kept(), copier(), found -> {
                loading.remove(id);
                Player player = Bukkit.getPlayer(id);
                if (player != null && !found.isEmpty()) {
                    session(player).sites().load(found);
                }
            });
        }
    }

    /** Sa séance, qui commence s'il n'en a pas encore. Fil principal. */
    private StickSession session(Player player) {
        return sessions.computeIfAbsent(player.getUniqueId(), id -> {
            Kept zone = kept.remove(id);
            return new StickSession(this, player, zone == null || zone.until < System.currentTimeMillis() ? null : zone.plan);
        });
    }

    /** Il a coupé les effets visuels : les zones des autres, et une partie des siennes. */
    boolean fewer(Player player) {
        return player.getPersistentDataContainer().has(unseen);
    }

    NameDialog names() {
        return names;
    }

    /** Il a le droit de copier et de déplacer. */
    boolean advanced(Player player) {
        return Copier.PRESENT && (config().getSticks().advanced.open() || player.hasPermission(ADVANCED));
    }

    ScheduledExecutorService sights() {
        return sights;
    }

    /** Fait cela sur le fil des aperçus, après ce qu'on lui a déjà demandé. Ce qui vient d'un tick part à sa fin, en une fois : réveiller un fil a un prix. */
    void sight(Runnable work) {
        if (ticking && Thread.currentThread() == main) {
            shown.add(work);
        } else if (!sights.isShutdown()) {
            sights.execute(work);
        }
    }

    private void show() {
        ticking = false;
        if (!shown.isEmpty()) {
            List<Runnable> all = List.copyOf(shown);
            shown.clear();
            sight(() -> all.forEach(Runnable::run));
        }
    }

    // ------------------------------------------------------------------ les zones des autres

    /** Ceux qui voient cette zone avec celui qui la dessine : les membres de son île et le staff, s'ils sont assez près d'elle et le voient lui-même. */
    List<Player> onlookers(Player builder, WorkZone zone) {
        return onlookers(builder, eyes -> zone.distance(WorkZone.eye(eyes)));
    }

    /** {@code distance} : à combien de blocs de leurs yeux est ce qu'ils verraient. */
    List<Player> onlookers(Player builder, ToDoubleFunction<Location> distance) {
        return beside(company(builder), distance);
    }

    /** Ceux qui peuvent voir ce que fait ce joueur, si loin que ce soit de l'endroit où il le fait. */
    List<Player> company(Player builder) {
        List<Player> found = new ArrayList<>();
        // au-delà, rien de ce qu'il fait d'ici ne se verrait de là-bas
        double most = 4 * config().getSticks().visible;
        double x = builder.getX(), z = builder.getZ();
        for (Player p : builder.getWorld().getPlayers()) {
            if (p != builder && Math.abs(p.getX() - x) <= most && Math.abs(p.getZ() - z) <= most && p.canSee(builder) && !blind.containsKey(p.getUniqueId())
                && !p.getPersistentDataContainer().has(unseen) && (p.hasPermission(ZONES) || plugin.getSsbHook().together(builder, p))) {
                found.add(p);
            }
        }
        return found;
    }

    /** Parmi eux, ceux qui en sont assez près. */
    List<Player> beside(List<Player> company, ToDoubleFunction<Location> distance) {
        double most = config().getSticks().visible;
        return company.isEmpty() ? company : company.stream().filter(p -> distance.applyAsDouble(p.getEyeLocation()) <= most).toList();
    }

    /** Il a maintenant cette étiquette d'un autre sous les yeux, ou ne l'a plus. Fil des aperçus. */
    void reads(UUID reader, ZoneDisplay label, boolean seen) {
        if (seen) {
            theirs.computeIfAbsent(reader, id -> new ArrayList<>()).add(label);
        } else {
            theirs.computeIfPresent(reader, (id, all) -> all.remove(label) && all.isEmpty() ? null : all);
        }
    }

    /** Les étiquettes des autres qu'il a sous les yeux. Fil des aperçus. */
    List<ZoneDisplay> theirs(UUID reader) {
        return theirs.getOrDefault(reader, List.of());
    }

    /** Celles qui se recouvrent chez ce joueur : les siennes passent d'abord. Fil des aperçus. */
    void untangle(Player reader, List<PacketWrapper<?>> batch) {
        StickSession session = sessions.get(reader.getUniqueId());
        if (session != null) {
            session.sight().untangle(batch);
        } else {
            Location eyes = reader.getEyeLocation();
            Labels.untangle(eyes, Labels.nearest(eyes, theirs(reader.getUniqueId())), batch);
        }
    }

    /** Il verra les zones des autres, ou non. Son choix reste sur lui. */
    public void others(Player player, boolean seen) {
        if (seen) {
            player.getPersistentDataContainer().remove(unseen);
        } else {
            player.getPersistentDataContainer().set(unseen, PersistentDataType.BYTE, (byte) 1);
        }
        StickSession session = sessions.get(player.getUniqueId());
        if (session != null) {
            session.sites().share();
        }
    }

    /** Le jeu de ce joueur vient de tout effacer. De n'importe quel fil. */
    void wiped(UUID id) {
        blind.put(id, System.currentTimeMillis() + BLIND);
        sessions.forEach((owner, session) -> {
            if (owner.equals(id)) {
                session.wiped();
            } else {
                session.leave(id);
            }
        });
    }

    void later(int ticks, Runnable request) {
        if (plugin.isEnabled()) {
            plugin.getServer().getScheduler().runTaskLater(plugin, request, ticks);
        }
    }

    // ------------------------------------------------------------------ pour les autres plugins

    @Override
    public Stick read(ItemStack item) {
        StickItems.Stick s = items.read(item);
        return s == null ? null : new Stick(s.kind().id(), s.left(), s.most(), s.block());
    }

    @Override
    public Material type() {
        return StickItems.TYPE;
    }

    @Override
    public Work work(Player player) {
        StickSession session = sessions.get(player.getUniqueId());
        return session == null ? null : session.work();
    }

    // ------------------------------------------------------------------ pour les commandes

    public Set<String> kinds() {
        return config().getSticks().kinds.keySet();
    }

    /** Blocs d'un BuildStick neuf de cette sorte ; 0 : elle n'existe pas. */
    public int blocks(String kind) {
        StickSettings.Kind k = config().getSticks().kinds.get(kind);
        return k == null ? 0 : k.blocks();
    }

    public String name(String kind) {
        StickSettings.Kind k = config().getSticks().kinds.get(kind);
        return k == null ? kind : k.name();
    }

    /** Ce que lui coûte un bloc de recharge, comme on l'écrit ; null : elle est fermée. */
    public String refillPrice(Player player) {
        StickSettings.Refill refill = config().getSticks().refill;
        return refill.on() && money() != null ? StickSettings.Refill.text(refill.unit(player::hasPermission)) : null;
    }

    /** Le BuildStick de cette case, lu à l'instant, pose ce bloc à partir de maintenant. S'il l'a en main, ce qu'il montre suit. */
    void choose(Player player, int slot, StickItems.Stick stick, Material block) {
        StickSession session = sessions.get(player.getUniqueId());
        if (session != null && session.stick() != null && player.getInventory().getHeldItemSlot() == slot) {
            session.ask(slot, () -> session.choose(block));
        } else {
            player.getInventory().setItem(slot, items.choosing(stick, block));
            play(player, Cue.BLOCK);
        }
    }

    /** Donne des BuildSticks de cette sorte. */
    public void give(Player player, String kind, int amount, int left) {
        items.give(player, config().getSticks().kinds.get(kind), amount, Math.clamp(left, 1, StickItems.MOST));
    }

    /** Joueurs qui en ont un en main, et ce qu'ils coûtent par tick depuis la dernière demande (µs). */
    public String cost() {
        String s = sessions.values().stream().filter(x -> x.stick() != null).count() + " • " + String.format(java.util.Locale.ROOT, "%.1f", spent / 1000.0 / Math.max(1, ticks)) + " µs";
        spent = ticks = 0;
        return s;
    }

    // ------------------------------------------------------------------ un tick du serveur

    private void tick() {
        long start = System.nanoTime();
        ticking = true;
        try {
            step(Bukkit.getCurrentTick());
        } finally {
            show();
        }
        spent += System.nanoTime() - start;
        ticks++;
    }

    private void step(int tick) {
        editor.deliver();
        for (UUID id : toCheck) {
            toCheck.remove(id);
            StickSession known = sessions.get(id);
            if (known != null) {
                known.dirty();
                continue;
            }
            Player player = Bukkit.getPlayer(id);
            if (player != null && items.read(player.getInventory().getItemInMainHand()) != null) {
                session(player);
            }
        }
        if (!blind.isEmpty()) {
            long now = System.currentTimeMillis();
            blind.values().removeIf(until -> until < now);
        }
        sessions.values().forEach(session -> guarded(session, () -> session.tick(tick)));
        work();
        if (tick % 1200 == 0) {
            long now = System.currentTimeMillis();
            kept.values().removeIf(k -> k.until < now);
        }
    }

    /**
     * Une zone prête change d'un coup. Celles qui changent bloc par bloc avancent ensemble, dans le temps que buildsticks.yml leur donne ; une tranche au moins,
     * pour que rien ne reste en plan.
     */
    private void work() {
        if (working.isEmpty()) {
            return;
        }
        List<StickSession> all = List.copyOf(working);
        long until = System.nanoTime() + config().getSticks().budget;
        List<StickSession> waiting = new ArrayList<>();
        do {
            StickSession session = working.poll();
            guarded(session, () -> {
                if (session.advance()) {
                    (session.waits() ? waiting : working).add(session);
                }
            });
        } while (!working.isEmpty() && System.nanoTime() < until);
        working.addAll(waiting);
        for (StickSession session : all) {
            guarded(session, session::settleWork);
            if (session.idle()) {
                working.remove(session);
            }
        }
    }

    /** Il reste des blocs à changer dans la zone de ce joueur. */
    void working(StickSession session) {
        working.add(session);
    }

    /** Fait quelque chose pour ce joueur : une erreur n'arrête que lui, et la console le dit une fois. Ce que ZoneEditor a changé reste juste. */
    void guarded(StickSession session, Runnable what) {
        try {
            what.run();
        } catch (RuntimeException | LinkageError e) {
            fail(session, e);
        }
    }

    private void fail(StickSession session, Throwable e) {
        working.remove(session);
        if (!session.stop()) {
            return;
        }
        plugin.getLogger().log(Level.SEVERE, "BuildStick : arrêté dix secondes pour " + session.player().getName(), e);
        UUID id = session.player().getUniqueId();
        later(200, () -> {
            if (sessions.remove(id, session)) {
                toCheck.add(id);
                load(id);
            }
        });
    }

    // ------------------------------------------------------------------ qui en a un en main

    private static boolean maybe(ItemStack item) {
        return item != null && item.getType() == StickItems.TYPE;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHeld(PlayerItemHeldEvent event) {
        if (maybe(event.getPlayer().getInventory().getItem(event.getNewSlot()))) {
            toCheck.add(event.getPlayer().getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onSlot(PlayerInventorySlotChangeEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        if (event.getSlot() < 9 && (maybe(event.getNewItemStack()) || maybe(event.getOldItemStack()))) {
            toCheck.add(id);
        }
        StickSession session = sessions.get(id);
        if (session != null) {
            session.pockets();
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        toCheck.add(id);
        load(id);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        toCheck.remove(id);
        StickSession session = sessions.remove(id);
        working.remove(session);
        StickSession.Plan plan = session == null ? null : session.close();
        long time = config().getSticks().kept;
        if (plan != null && time > 0) {
            kept.put(id, new Kept(plan, System.currentTimeMillis() + time));
        }
    }

    // ------------------------------------------------------------------ ses clics

    private boolean holds(PlayerInteractEvent event) {
        ItemStack item = event.getHand() == EquipmentSlot.HAND ? event.getPlayer().getInventory().getItemInMainHand() : null;
        return maybe(item) && items.read(item) != null;
    }

    /** Sa séance, null s'il n'a ni BuildStick ni chantier. */
    StickSession session(UUID id) {
        return sessions.get(id);
    }

    /** Avant tous les autres : un outil automatique qui verrait ce clic sur un bloc sortirait une pioche à la place du BuildStick. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onLeft(PlayerInteractEvent event) {
        if (!event.getAction().isLeftClick() || !holds(event)) {
            return;
        }
        event.setCancelled(true);
        StickSession session = sessions.get(event.getPlayer().getUniqueId());
        // chez les autres, ou dans le vide, ses paquets l'ont déjà dit
        if (session != null && !session.canHold() && event.getClickedBlock() != null) {
            leftClick(session, event.getClickedBlock(), event.getBlockFace());
        }
    }

    /** Le clic gauche d'un jeu qui ne dit pas quand il relâche le bouton, de près ou de loin ; {@code block} null : dans le vide. De n'importe quel fil. */
    void leftClick(StickSession session, Block block, BlockFace face) {
        if (!session.newLeftClick()) {
            return;
        }
        if (session.player().isSneaking()) {
            menu(session, session.hand());
        } else {
            session.tap(block, face);
        }
    }

    /** Ouvre la fenêtre du BuildStick de cette case, ou dresse la zone qu'il dessine. De n'importe quel fil. */
    void menu(StickSession session, int slot) {
        session.ask(slot, session::key);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onSwing(PlayerAnimationEvent event) {
        StickSession session = sessions.get(event.getPlayer().getUniqueId());
        if (session != null) {
            session.swung();
        }
    }

    /** Une porte, un établi, un coffre gardent leur clic. Un escalier ou une clôture, que le jeu dit « utilisables », n'en font rien. */
    static boolean answers(Block block) {
        if (!block.getType().isInteractable()) {
            return false;
        }
        BlockData data = block.getBlockData();
        return !(data instanceof Stairs) && !(data instanceof Fence) && block.getType() != Material.PUMPKIN && block.getType() != Material.TNT && !ONLY_GLOW.contains(block.getType());
    }

    /** Un clic droit de près, sur un bloc. Dans le vide ou de plus loin, le serveur n'en sait rien : voir {@link StickPackets}. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onRight(PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        Location point = event.getInteractionPoint();
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || block == null || point == null || !holds(event)) {
            return;
        }
        Player player = event.getPlayer();
        StickSession session = sessions.get(player.getUniqueId());
        boolean refused = event.useInteractedBlock() == Event.Result.DENY, free = event.useItemInHand() != Event.Result.DENY;
        if (session == null) {
            return;
        }
        if (answers(block) && !player.isSneaking()) {
            if (!session.chose(block)) {
                return;
            }
            // il copie ou déplace une maison en visant sa porte : elle ne s'ouvre pas
            event.setUseInteractedBlock(Event.Result.DENY);
        }
        // relu quand tous l'ont vu : un générateur, un spawner a pu prendre ce clic pour ouvrir son menu
        session.press(player.getInventory().getHeldItemSlot(), block, event.getBlockFace(), point.toVector(), refused, () -> free && event.useItemInHand() == Event.Result.DENY);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent event) {
        StickSession session = sessions.get(event.getPlayer().getUniqueId());
        if (session != null) {
            session.interrupted();
        }
    }
}

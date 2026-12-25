package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import io.papermc.paper.event.player.PlayerPickBlockEvent;
import io.papermc.paper.event.player.PlayerStopUsingItemEvent;
import org.Cry_Legende.sHWorldEditJoueur.SHWorldEditJoueur;
import org.Cry_Legende.sHWorldEditJoueur.api.ZoneEditor;
import org.Cry_Legende.sHWorldEditJoueur.config.ConfigManager;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Fence;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Les BuildSticks : qui en a un en main, et ce que ses clics demandent. Les mondes tournent sur plusieurs fils : un évènement ne fait que noter, le tick du
 * serveur s'en occupe ({@link StickSession}).
 */
public final class StickManager implements Listener {

    public static final String PERMISSION = "shworldeditjoueur.buildstick";

    /** D'aussi loin qu'on touche un bloc sans BuildStick (créatif compris) : plus loin, un coffre ou une porte ne s'ouvrent pas. */
    private static final double TOUCH = 5.2;
    /** Bouton gauche tenu, le jeu redit un coup de bras à chaque tick : deux coups si proches sont le même clic (ns). */
    private static final long SAME_CLICK = 130_000_000L;
    /** Le jeu les dit « utilisables », mais ils ne font que s'allumer. */
    private static final Set<Material> ONLY_GLOW = EnumSet.of(Material.REDSTONE_ORE, Material.DEEPSLATE_REDSTONE_ORE, Material.REDSTONE_WIRE);

    private final SHWorldEditJoueur plugin;
    private final ZoneEditor editor;
    private final StickItems items;
    private final BlockShapes shapes;
    private final Look look;

    private final Map<UUID, StickSession> sessions = new ConcurrentHashMap<>();
    /** Les zones des joueurs partis, et jusqu'à quand. */
    private final Map<UUID, Kept> kept = new ConcurrentHashMap<>();
    private final Set<UUID> toCheck = ConcurrentHashMap.newKeySet();
    /** Ceux chez qui une erreur a tout arrêté, jusqu'à leur prochaine connexion. */
    private final Set<UUID> broken = ConcurrentHashMap.newKeySet();
    /** Le dernier coup de bras de chacun (ns). */
    private final Map<UUID, Long> swings = new ConcurrentHashMap<>();
    private BukkitTask task;
    private long spent, ticks;

    private record Kept(StickSession.Plan plan, long until) {
    }

    public StickManager(SHWorldEditJoueur plugin, ZoneEditor editor) {
        this.plugin = plugin;
        this.editor = editor;
        this.items = new StickItems(plugin);
        this.shapes = new BlockShapes(plugin.getLogger());
        this.look = look();
    }

    /** Avec SH3DItems, le BuildStick se voit en 3D. Ses classes ne se touchent que s'il est là. */
    private Look look() {
        if (plugin.getServer().getPluginManager().isPluginEnabled("SH3DItems")) {
            try {
                Look3D look = new Look3D(plugin, items);
                plugin.getServer().getPluginManager().registerEvents(look, plugin);
                return look;
            } catch (LinkageError e) {
                plugin.getLogger().log(Level.WARNING, "BuildStick : cette version de SH3DItems n'est pas la bonne, il garde son image ordinaire.", e);
            }
        }
        return new Look();
    }

    public void start() {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.getServer().getPluginManager().registerEvents(items, plugin);
        plugin.getServer().getPluginManager().registerEvents(new StickMenu.Clicks(), plugin);
        items.convert();
        for (Player player : Bukkit.getOnlinePlayers()) {
            toCheck.add(player.getUniqueId());
        }
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 1, 1);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
        }
        items.stop();
        sessions.values().forEach(StickSession::close);
        sessions.clear();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getOpenInventory().getTopInventory().getHolder(false) instanceof StickMenu) {
                player.closeInventory();
            }
        }
    }

    /** Nouveaux réglages : les BuildSticks qui circulent se refont, ceux en main tout de suite. */
    public void reload() {
        items.convert();
        look.reload();
        sessions.values().forEach(StickSession::dirty);
    }

    SHWorldEditJoueur plugin() {
        return plugin;
    }

    ConfigManager config() {
        return plugin.getConfigManager();
    }

    ZoneEditor editor() {
        return editor;
    }

    StickItems items() {
        return items;
    }

    BlockShapes shapes() {
        return shapes;
    }

    Look look3D() {
        return look;
    }

    void later(int ticks, Runnable request) {
        if (plugin.isEnabled()) {
            plugin.getServer().getScheduler().runTaskLater(plugin, request, ticks);
        }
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
        int tick = Bukkit.getCurrentTick();
        for (UUID id : toCheck) {
            toCheck.remove(id);
            StickSession known = sessions.get(id);
            if (known != null) {
                known.dirty();
                continue;
            }
            Player player = Bukkit.getPlayer(id);
            if (player == null || broken.contains(id) || items.read(player.getInventory().getItemInMainHand()) == null) {
                continue;
            }
            Kept zone = kept.remove(id);
            sessions.put(id, new StickSession(this, player, zone == null || zone.until < System.currentTimeMillis() ? null : zone.plan));
        }
        sessions.forEach((id, session) -> {
            try {
                session.tick(tick);
            } catch (RuntimeException | LinkageError e) {
                fail(id, session, e);
            }
        });
        if (tick % 1200 == 0) {
            long now = System.currentTimeMillis();
            kept.values().removeIf(k -> k.until < now);
        }
        spent += System.nanoTime() - start;
        ticks++;
    }

    /** Une erreur chez un joueur n'arrête que lui, et la console le dit une fois. Ce que ZoneEditor a changé reste juste. */
    private void fail(UUID id, StickSession session, Throwable e) {
        Player player = Bukkit.getPlayer(id);
        plugin.getLogger().log(Level.SEVERE, "BuildStick : arrêté pour " + (player == null ? id : player.getName()) + " jusqu'à sa prochaine connexion", e);
        broken.add(id);
        sessions.remove(id);
        try {
            session.close();
        } catch (RuntimeException | LinkageError ignored) {
            // rien de plus à en dire
        }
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
        if (event.getSlot() < 9 && (maybe(event.getNewItemStack()) || maybe(event.getOldItemStack()))) {
            toCheck.add(event.getPlayer().getUniqueId());
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        toCheck.add(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        toCheck.remove(id);
        broken.remove(id);
        swings.remove(id);
        StickSession session = sessions.remove(id);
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

    /** Avant tous les autres : un outil automatique qui verrait ce clic sur un bloc sortirait une pioche à la place du BuildStick. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onLeft(PlayerInteractEvent event) {
        if (!event.getAction().isLeftClick() || !holds(event)) {
            return;
        }
        event.setCancelled(true);
        Player player = event.getPlayer();
        StickSession session = sessions.get(player.getUniqueId());
        Long swing = swings.get(player.getUniqueId());
        // bouton gauche tenu, son jeu redit le clic à chaque nouveau bloc visé : seul le premier compte
        if (session == null || session.stick() == null || swing != null && System.nanoTime() - swing < SAME_CLICK) {
            return;
        }
        if (player.isSneaking()) {
            StickMenu.open(this, player, session);
        } else {
            session.left();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onSwing(PlayerAnimationEvent event) {
        if (maybe(event.getPlayer().getInventory().getItemInMainHand())) {
            swings.put(event.getPlayer().getUniqueId(), System.nanoTime());
        }
    }

    /** Une porte, un établi, un coffre gardent leur clic. Un escalier ou une clôture, que le jeu dit « utilisables », n'en font rien. */
    private static boolean answers(Block block) {
        if (!block.getType().isInteractable()) {
            return false;
        }
        BlockData data = block.getBlockData();
        return !(data instanceof Stairs) && !(data instanceof Fence) && block.getType() != Material.PUMPKIN && block.getType() != Material.TNT && !ONLY_GLOW.contains(block.getType());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onRight(PlayerInteractEvent event) {
        if (!event.getAction().isRightClick() || !holds(event)) {
            return;
        }
        Player player = event.getPlayer();
        StickSession session = sessions.get(player.getUniqueId());
        Block block = event.getAction() == Action.RIGHT_CLICK_BLOCK ? event.getClickedBlock() : null;
        if (block == null) {
            if (session != null) {
                session.press(null, null, null);
            }
            return;
        }
        Location point = event.getInteractionPoint();
        boolean refused = event.useInteractedBlock() == Event.Result.DENY;
        if (answers(block)) {
            if (point == null || point.distance(player.getEyeLocation()) > TOUCH) {
                // d'aussi loin, il ne s'ouvre pas : on travaille dessus
                event.setUseInteractedBlock(Event.Result.DENY);
            } else if (!player.isSneaking()) {
                return;
            }
        }
        // on n'annule pas ce clic : son jeu croirait qu'il ne tient plus le bouton, et recliquerait sans fin
        if (session != null && refused) {
            session.denied();
        } else if (session != null && point != null) {
            session.press(block, event.getBlockFace(), point.toVector());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRelease(PlayerStopUsingItemEvent event) {
        StickSession session = maybe(event.getItem()) ? sessions.get(event.getPlayer().getUniqueId()) : null;
        if (session != null) {
            session.release();
        }
    }

    /** Clic molette sur un bloc : c'est celui-là qu'il posera. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPick(PlayerPickBlockEvent event) {
        Player player = event.getPlayer();
        StickSession session = sessions.get(player.getUniqueId());
        if (session != null && session.stick() != null && items.read(player.getInventory().getItemInMainHand()) != null) {
            event.setCancelled(true);
            session.pick(event.getBlock());
        }
    }
}

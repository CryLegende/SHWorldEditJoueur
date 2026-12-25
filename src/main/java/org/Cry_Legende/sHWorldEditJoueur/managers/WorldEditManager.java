package org.Cry_Legende.sHWorldEditJoueur.managers;

import com.bgsoftware.superiorskyblock.api.SuperiorSkyblockAPI;
import com.bgsoftware.superiorskyblock.api.island.Island;
import com.bgsoftware.superiorskyblock.api.key.Key;
import com.fastasyncworldedit.core.configuration.Settings;
import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.function.operation.Operations;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.regions.Region;
import com.sk89q.worldedit.util.Identifiable;
import com.sk89q.worldedit.world.World;
import com.sk89q.worldedit.world.block.BlockState;
import com.sk89q.worldedit.world.block.BlockTypes;
import com.sk89q.worldedit.world.block.BlockTypesCache;
import org.Cry_Legende.sHWorldEditJoueur.SHWorldEditJoueur;
import org.Cry_Legende.sHWorldEditJoueur.api.PlayerCutBlocksEvent;
import org.Cry_Legende.sHWorldEditJoueur.api.PlayerPlaceBlocksEvent;
import org.Cry_Legende.sHWorldEditJoueur.commands.PlaceCommand;
import org.Cry_Legende.sHWorldEditJoueur.config.ConfigManager;
import org.Cry_Legende.sHWorldEditJoueur.config.Group;
import org.Cry_Legende.sHWorldEditJoueur.hooks.PagesHook;
import org.Cry_Legende.sHWorldEditJoueur.menu.PlaceMenu;
import org.Cry_Legende.sHWorldEditJoueur.utils.BlockStates;
import org.Cry_Legende.sHWorldEditJoueur.utils.Common;
import org.Cry_Legende.sHWorldEditJoueur.utils.Message;
import org.Cry_Legende.sHWorldEditJoueur.utils.SectionReader;
import org.Cry_Legende.sHWorldEditJoueur.utils.Shape;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Banner;
import org.bukkit.block.Block;
import org.bukkit.block.BrewingStand;
import org.bukkit.block.Campfire;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.block.DecoratedPot;
import org.bukkit.block.EntityBlockStorage;
import org.bukkit.block.Furnace;
import org.bukkit.block.Skull;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Bed;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.TrapDoor;
import org.bukkit.entity.Player;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.IllegalPluginAccessException;

import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.logging.Level;
import java.util.stream.Collectors;

/**
 * /place (pose, remplacement, bouton [Défaire]) et /cut.
 *
 * <p>Parcourir la sélection est la seule étape longue : elle tourne hors du thread principal ({@link SectionReader}),
 * pour le comptage affiché à la commande comme pour la recherche des blocs à la confirmation. Elle ne modifie rien.
 *
 * <p>Tout le reste se fait ensuite en une seule étape sur le thread principal, donc dans un même tick : chaque bloc
 * retenu est relu, l'argent et les objets sont pris, les blocs sont posés ou retirés par FAWE (appliqué immédiatement
 * sur le thread principal), puis relus. Le joueur paie et reçoit exactement ce qui a changé dans le monde : un bloc
 * cassé, posé ou modifié entre le parcours et la confirmation est simplement laissé de côté, jamais compté deux fois.
 *
 * <p>{@link ZoneManager} fait les mêmes actions sans prix pour l'API, avec les méthodes du bas de cette classe.
 */
public class WorldEditManager {

    private final SHWorldEditJoueur plugin;
    final BlockStates states;
    private final char airState;

    /** Parcours des sélections. Deux threads : un joueur ne bloque pas les autres. */
    private final ExecutorService worker;

    /** Joueurs dont un parcours ou une action est en cours, îles dont une action est en cours. */
    private final Set<UUID> busyPlayers = ConcurrentHashMap.newKeySet();
    private final Set<UUID> busyIslands = ConcurrentHashMap.newKeySet();

    /** Autres pages d'inventaire du joueur. */
    final PagesHook pages = new PagesHook();

    /** Le dernier /place de chaque joueur, tant que son bouton [Défaire] marche. */
    private final UndoLedger<Placement> undoable = new UndoLedger<>();
    /** La dernière action de chaque joueur faite par l'API, tant qu'elle peut se défaire. */
    final UndoLedger<ZoneManager.Done> undoableZones = new UndoLedger<>();

    /**
     * Ce qu'il faut pour défaire une pose.
     *
     * @param block  état posé
     * @param price  prix payé pour chaque bloc
     * @param blocks blocs posés, avec l'état que chaque position avait avant (air, eau, lave)
     * @param resume numéro de la pose incomplète que son bouton [Continuer] reprend, 0 si elle est complète
     */
    private record Placement(Region region, Island island, ItemStack item, char block, double price, Positions blocks, int resume) {
    }

    public WorldEditManager(SHWorldEditJoueur plugin) {
        this.plugin = plugin;
        this.states = new BlockStates(plugin.getLogger());
        this.airState = BlockTypes.AIR.getDefaultState().getOrdinalChar();

        AtomicInteger threadNumber = new AtomicInteger();
        this.worker = Executors.newFixedThreadPool(2, task -> {
            Thread thread = new Thread(task, "SHWorldEditJoueur-" + threadNumber.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
    }

    /**
     * Arrêt du plugin. Rien n'est payé hors du thread principal : un parcours interrompu n'a rien coûté.
     */
    public void shutdown() {
        worker.shutdownNow();
    }

    /**
     * Vrai si le joueur a déjà un parcours ou une action en cours, ou son île une action : un second lancé en même
     * temps lirait la sélection avant que le premier ait fini de la modifier.
     */
    public boolean isBusy(Player player, Island island) {
        return busyPlayers.contains(player.getUniqueId())
            || (island != null && busyIslands.contains(island.getUniqueId()));
    }

    // ------------------------------------------------------------------------------------------------------------
    // /place
    // ------------------------------------------------------------------------------------------------------------

    /**
     * Pourquoi cet objet ne peut pas être posé avec /place (clé de message), ou null s'il peut l'être.
     * Vérifié au clic, avant de consommer l'action en attente : le joueur peut cliquer un autre objet.
     */
    public String placeRefusal(ItemStack item) {
        Material type = item.getType();
        if (!type.isBlock() || type.isAir()) {
            return "invalid-block";
        }
        if (plugin.getConfigManager().isBlockBanned("place", type)) {
            return "banned-block-place";
        }
        // Porte, lit, grande fleur : FAWE ne poserait qu'une moitié
        BlockData data = type.createBlockData();
        if (data instanceof Bed || (data instanceof Bisected && !(data instanceof Stairs) && !(data instanceof TrapDoor))) {
            return "invalid-block";
        }
        // Seuls les blocs ordinaires : un objet nommé, enchanté, rempli (boîte de shulker) ou marqué par un plugin
        // (générateur...) serait retiré de l'inventaire et remplacé par un bloc ordinaire.
        if (!item.isSimilar(new ItemStack(type))) {
            return "plain-blocks-only";
        }
        return null;
    }

    /**
     * /place : compte hors du thread principal les emplacements libres de la sélection pour chaque forme (arrêt à la
     * limite du groupe), puis met l'action en attente du clic sur un bloc et ouvre la fenêtre de /place.
     */
    public void requestPlace(Player player, Island island, Region selection, Group group) {
        ConfigManager config = plugin.getConfigManager();
        if (isBusy(player, island)) {
            Common.sendMessage(player, config.getMessage("action-in-progress"));
            return;
        }
        int cap = group.limit();
        Region region = selection.clone();
        World world = BukkitAdapter.adapt(player.getWorld());
        org.bukkit.World bukkitWorld = player.getWorld();
        UUID playerId = player.getUniqueId();
        busyPlayers.add(playerId);
        async(() -> countFree(world, bukkitWorld, region, cap), (free, error) -> {
            busyPlayers.remove(playerId);
            if (!isLive(player)) {
                return;
            }
            if (error != null) {
                countError(player, error);
                return;
            }
            int count = free[Shape.FULL.ordinal()];
            if (count == 0) {
                Common.sendMessage(player, config.getMessage("no-placeable-blocks-in-selection"));
                // Une zone pleine peut encore se remplacer, depuis la fenêtre
                if (!config.isPlaceMenu()) return;
            }
            ActionData action = plugin.getActionManager().startAction(player, region, ActionData.ActionType.PLACE, island);
            if (count > 0) {
                Message.chat(config, "confirm-place")
                    .with("amount", Common.number(count))
                    .with("price", plugin.getVaultHook().format(group.getPlacePrice()))
                    .with("time", config.getCancelTime())
                    .send(player);
            }
            if (config.isPlaceMenu()) {
                new PlaceMenu(plugin, action, group, free).openShapes(player);
            }
        });
    }

    /** Hors thread principal : emplacements libres de chaque forme, dans l'ordre de {@link Shape}, au plus {@code cap}. */
    private int[] countFree(World world, org.bukkit.World bukkitWorld, Region region, int cap) {
        SectionReader reader = new SectionReader(world);
        int[] free = new int[Shape.values().length];
        for (Shape shape : Shape.values()) {
            // Aucun emplacement libre dans toute la zone : aucun non plus dans ses murs ou son sol
            if (shape == Shape.FULL || free[Shape.FULL.ordinal()] > 0) {
                free[shape.ordinal()] = scanPlace(reader, bukkitWorld, region, shape, cap, null, 0);
            }
        }
        return free;
    }

    /**
     * Action de /place confirmée par le clic sur un bloc de l'inventaire ({@link #placeRefusal} déjà vérifié) : pose dans
     * la forme choisie, ou remplacement.
     *
     * @param chosen copie du bloc cliqué
     */
    public void executePlace(Player player, ActionData action, ItemStack chosen) {
        if (action.isReplacing()) {
            replace(player, action.getRegion(), action.getReplaced(), chosen, action.getIsland(), 0);
        } else {
            place(player, action.getRegion(), action.getShape(), chosen, action.getIsland(), 0);
        }
    }

    /**
     * Bouton [Continuer] : reprend la dernière pose incomplète du joueur avec les blocs qu'il a maintenant.
     *
     * @param id numéro du bouton, 0 pour la dernière
     */
    public void resumePlace(Player player, int id) {
        ActionManager.Resume resume = plugin.getActionManager().getResume(player, id);
        if (resume == null) {
            Message.chat(plugin.getConfigManager(), "continue-gone").send(player);
            return;
        }
        if (resume.replaced() != null) {
            replace(player, resume.region(), resume.replaced(), resume.item().clone(), resume.island(), resume.id());
        } else {
            place(player, resume.region(), resume.shape(), resume.item().clone(), resume.island(), resume.id());
        }
    }

    /**
     * Cherche les emplacements libres de la forme, puis pose.
     *
     * @param template un exemplaire du bloc à poser
     * @param resumed  numéro de la pose reprise, 0 pour une nouvelle
     */
    private void place(Player player, Region region, Shape shape, ItemStack template, Island island, int resumed) {
        // L'état du joueur a pu changer pendant le délai de confirmation (île quittée, droits retirés...)
        if (!isActionStillValid(player, region, island)) {
            return;
        }
        if (isBusy(player, island)) {
            Common.sendMessage(player, plugin.getConfigManager().getMessage("action-in-progress"));
            return;
        }
        int owned = countItems(player, template);
        if (owned == 0) {
            noBlocks(player, template);
            return;
        }

        Group group = plugin.getConfigManager().getPlayerGroup(player);
        int cap = group.limit();
        int budget = Math.min(owned, cap);
        // Le parcours continue après les blocs à poser pour dire ce qu'il restera, au plus une action de plus
        int limit = (int) Math.min(Integer.MAX_VALUE, (long) budget + cap);

        Job job = new Job(player, region, island, group, worldOf(player, region));
        BlockState block = placedState(template.getType());
        Positions found = new Positions(Math.min(budget, 4096));
        lock(job);
        async(() -> scanPlace(new SectionReader(job.world), job.bukkitWorld, region, shape, limit, found, budget),
            (total, error) -> applyPlace(job, shape, found, total, limit, error, template, block, resumed));
    }

    /** État posé pour un bloc de l'inventaire. */
    private static BlockState placedState(Material type) {
        BlockData data = type.createBlockData();
        // Des feuilles posées par un joueur ne tombent pas : sans ce réglage, elles disparaîtraient d'elles-mêmes
        if (data instanceof Leaves leaves) {
            leaves.setPersistent(true);
        }
        return BukkitAdapter.adapt(data);
    }

    /**
     * Hors thread principal : compte les emplacements libres (air, eau, lave) non protégés de la forme, au plus
     * {@code limit}, et garde les {@code keep} premiers dans {@code out}.
     */
    private int scanPlace(SectionReader reader, org.bukkit.World bukkitWorld, Region region, Shape shape, int limit,
                          Positions out, int keep) {
        ConfigManager config = plugin.getConfigManager();
        int[] found = {0};
        shape.forEach(region, (x, y, z) -> {
            char state = reader.state(x, y, z);
            if (!states.replaceable[state] || config.isProtected(bukkitWorld, x, y, z)) {
                return true;
            }
            if (found[0] < keep) {
                out.add(x, y, z, state);
            }
            return ++found[0] < limit;
        });
        return found[0];
    }

    /**
     * Thread principal, en un tick : relecture, paiement, pose, contrôle.
     *
     * @param total emplacements libres vus par le parcours, qui s'arrête à {@code limit}
     */
    private void applyPlace(Job job, Shape shape, Positions found, Integer total, int limit, Throwable scanError,
                            ItemStack template, BlockState block, int resumed) {
        Player player = job.player;
        ConfigManager config = plugin.getConfigManager();
        try {
            if (scanError != null) {
                if (isLive(player)) countError(player, scanError);
                return;
            }
            // Rien n'a encore été payé : un joueur parti (ou reconnecté : nouvel inventaire) ou une île changée
            // entre-temps arrête simplement l'action
            if (!isLive(player) || !isActionStillValid(player, job.region, job.island)) {
                return;
            }
            int available = countItems(player, template);
            if (available == 0) {
                noBlocks(player, template);
                return;
            }

            // Un bloc posé depuis le parcours n'est jamais écrasé
            SectionReader reader = new SectionReader(job.world);
            Positions targets = new Positions(Math.min(found.size, available));
            int gone = 0;
            for (int i = 0; i < found.size; i++) {
                int x = found.x[i], y = found.y[i], z = found.z[i];
                char state = reader.state(x, y, z);
                if (!states.replaceable[state] || config.isProtected(job.bukkitWorld, x, y, z)) {
                    gone++;
                } else if (targets.size < available) {
                    targets.add(x, y, z, state);
                }
            }
            if (targets.size == 0) {
                Common.sendMessage(player, config.getMessage("no-placeable-blocks-in-selection"));
                return;
            }

            double price = job.group.getPlacePrice();
            int amount = targets.size;
            if (!plugin.getVaultHook().has(player, amount * price)) {
                noMoney(player, amount * price);
                return;
            }
            if (!plugin.getVaultHook().withdraw(player, amount * price)) {
                Common.sendMessage(player, config.getMessage("no-money-transaction-failed"));
                return;
            }
            Taken taken = removeItems(player, template, amount);
            if (taken.total() < amount) {
                plugin.getVaultHook().depositPlayer(player, (amount - taken.total()) * price);
                amount = taken.total();
                if (amount == 0) {
                    noBlocks(player, template);
                    return;
                }
            }

            try {
                Throwable setError = setBlocks(job.world, job.player, targets, amount, i -> block);

                // Seuls les blocs réellement posés sont payés. Comparaison par type : FAWE peut raccorder une barrière ou un
                // mur à ses voisins, son état final n'est alors plus celui demandé.
                Material placedType = template.getType();
                Positions placed = changed(job.world, targets, amount, state -> states.material[state] == placedType);
                int notPlaced = amount - placed.size;
                if (notPlaced > 0) {
                    refund(player, template, notPlaced, notPlaced * price);
                }
                if (setError != null) {
                    plugin.getLogger().log(Level.SEVERE, "Erreur WorldEdit pendant /place pour " + player.getName()
                        + " (" + placed.size + "/" + amount + " blocs posés)", setError);
                }
                if (placed.size == 0) {
                    worldEditError(player, setError, "aucun bloc posé");
                    return;
                }

                countPlaced(job, template, placed);

                double charged = placed.size * price;
                Message.chat(config, "placed-success")
                    .with("amount", Common.number(placed.size))
                    .block("type", placedType)
                    .with("price", plugin.getVaultHook().format(charged))
                    .send(player);
                if (taken.stored() > 0) {
                    Message.chat(config, "placed-from-pages").with("amount", Common.number(taken.stored())).send(player);
                }

                // Zone pas finie : dire ce qui manque et proposer de reprendre
                int remaining = total - gone - placed.size;
                int resume = 0;
                if (remaining > 0 && notPlaced == 0) {
                    boolean capped = amount >= job.group.limit();
                    resume = offerResume(job, shape, null, template, remaining, total >= limit, capped ? "stop-limit" : "stop-blocks");
                } else {
                    forgetResume(player, resumed);
                }
                offerUndo(job, new Placement(job.region, job.island, template, block.getOrdinalChar(), price, placed, resume));
                config.playBuildSound(player);
                plugin.getLogManager().logPlace(player, placed.size, template.getType(), charged);
            } catch (RuntimeException e) {
                paidFailure(player, "/place", amount * price, template.getType(), amount, e);
            }
        } finally {
            unlock(job);
        }
    }

    /**
     * Thread principal : les blocs posés entrent dans le compte de l'île (niveau et valeur), et sont annoncés aux autres plugins si
     * la config le demande ({@link PlayerPlaceBlocksEvent}).
     */
    private void countPlaced(Job job, ItemStack template, Positions placed) {
        Key blockKey = SuperiorSkyblockAPI.getKeys().getKey(template);
        if (blockKey != null) {
            job.island.handleBlockPlace(blockKey, placed.size);
        }
        disown(job.bukkitWorld, placed);
        markChunksDirty(job.island, job.bukkitWorld, placed);
        if (plugin.getConfigManager().isAnnouncePlaced() && PlayerPlaceBlocksEvent.hasListeners()) {
            Bukkit.getPluginManager().callEvent(new PlayerPlaceBlocksEvent(job.player, job.bukkitWorld, placed.placed(template.getType())));
        }
    }

    /**
     * Dit ce qu'il reste dans la zone et pourquoi l'action s'est arrêtée, avec le bouton [Continuer].
     *
     * @param more   vrai si {@code remaining} n'est qu'un minimum (le parcours s'est arrêté avant la fin de la zone)
     * @param reason clé du texte qui dit pourquoi
     * @return numéro de la pose à reprendre
     */
    private int offerResume(Job job, Shape shape, Material replaced, ItemStack template, int remaining, boolean more, String reason) {
        ConfigManager config = plugin.getConfigManager();
        int id = plugin.getActionManager().rememberResume(job.player, job.region, shape, replaced, template, job.island);
        String amount = Common.number(remaining);
        Message.chat(config, "incomplete")
            .with("remaining", more ? config.getText("at-least").replace("%amount%", amount) : amount)
            .with("reason", config.getText(reason).replace("%max%", job.group.limitText()))
            .button("continue-button", "/place " + PlaceCommand.RESUME + " " + id)
            .send(job.player);
        return id;
    }

    /** Oublie une pose incomplète reprise jusqu'au bout. Une autre pose incomplète, commencée depuis, reste. */
    private void forgetResume(Player player, int id) {
        if (id != 0 && plugin.getActionManager().getResume(player, id) != null) {
            plugin.getActionManager().forgetResume(player);
        }
    }

    /**
     * Le calcul du niveau (/is level) ne lit que les chunks que SuperiorSkyblock2 sait occupés : un /place dans un
     * chunk encore vide doit l'y ajouter, sinon le prochain calcul ignore ces blocs.
     */
    static void markChunksDirty(Island island, org.bukkit.World world, Positions placed) {
        Set<Long> chunks = new LinkedHashSet<>();
        for (int i = 0; i < placed.size; i++) {
            chunks.add(((long) (placed.x[i] >> 4) << 32) | ((placed.z[i] >> 4) & 0xFFFFFFFFL));
        }
        List<long[]> toMark = new ArrayList<>();
        for (long chunk : chunks) {
            int chunkX = (int) (chunk >> 32);
            int chunkZ = (int) chunk;
            if (!island.isChunkDirty(world, chunkX, chunkZ)) {
                toMark.add(new long[]{chunkX, chunkZ});
            }
        }
        for (int i = 0; i < toMark.size(); i++) {
            long[] chunk = toMark.get(i);
            island.markChunkDirty(world, (int) chunk[0], (int) chunk[1], i == toMark.size() - 1);
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Bouton [Défaire]
    // ------------------------------------------------------------------------------------------------------------

    /** Retient la pose qui vient d'être faite et propose de la défaire, le temps réglé dans la config. */
    private void offerUndo(Job job, Placement placement) {
        ConfigManager config = plugin.getConfigManager();
        int seconds = config.getUndoTime();
        if (seconds <= 0) {
            return;
        }
        int id = undoable.record(job.playerId, job.bukkitWorld.getUID(), placement.blocks().keys(), placement).id;
        // Seulement le numéro : la tâche ne garde pas en mémoire une pose déjà défaite ou remplacée
        UUID playerId = job.playerId;
        Bukkit.getScheduler().runTaskLater(plugin, () -> undoable.forget(playerId, id), seconds * 20L);
        boolean minutes = seconds % 60 == 0;
        Message.chat(config, "undo-offer")
            .with("time", config.getText(minutes ? "time-minutes" : "time-seconds")
                .replace("%amount%", String.valueOf(minutes ? seconds / 60 : seconds)))
            .button("undo-button", "/place " + PlaceCommand.UNDO + " " + id)
            .send(job.player);
    }

    /** Vrai si le dernier /place du joueur peut encore être défait. */
    public boolean canUndo(Player player) {
        return undoable.find(player.getUniqueId(), 0) != null;
    }

    /** Le joueur est parti : son dernier /place et sa dernière action de l'API ne se défont plus. */
    public void forgetUndo(Player player) {
        undoable.forget(player.getUniqueId(), 0);
        undoableZones.forget(player.getUniqueId(), 0);
    }

    /** Vrai si au moins une action peut être défaite : sinon les événements de blocs n'ont rien à signaler. */
    public boolean hasUndoable() {
        return !undoable.isEmpty() || !undoableZones.isEmpty();
    }

    /** Un bloc vient d'être cassé, posé ou déplacé : il ne fera plus partie d'une action à défaire. Tout thread. */
    public void blockChanged(Block block) {
        disown(block.getWorld().getUID(), Positions.pack(block.getX(), block.getY(), block.getZ()));
    }

    /** Ces blocs viennent d'être changés par le plugin : ils ne font plus partie d'une action à défaire. */
    void disown(org.bukkit.World world, Positions changed) {
        if (!hasUndoable()) {
            return;
        }
        UUID worldId = world.getUID();
        for (int i = 0; i < changed.size; i++) {
            disown(worldId, changed.key(i));
        }
    }

    private void disown(UUID world, long position) {
        undoable.touch(world, position);
        undoableZones.touch(world, position);
    }

    /**
     * Bouton [Défaire] : enlève les blocs du dernier /place qui sont encore en place, tels que posés, et les rend avec
     * leur part du prix.
     *
     * @param id numéro du bouton, 0 pour la dernière pose
     */
    public void undoPlace(Player player, int id) {
        ConfigManager config = plugin.getConfigManager();
        UndoLedger.Pose<Placement> pose = undoable.find(player.getUniqueId(), id);
        if (pose == null) {
            Message.chat(config, "undo-gone").send(player);
            return;
        }
        Placement placement = pose.data;
        if (!isActionStillValid(player, placement.region(), placement.island())) {
            return;
        }
        if (isBusy(player, placement.island())) {
            Common.sendMessage(player, config.getMessage("action-in-progress"));
            return;
        }
        Job job = new Job(player, placement.region(), placement.island(), config.getPlayerGroup(player),
            worldOf(player, placement.region()));
        lock(job);
        // Première lecture hors du thread principal : elle charge les chunks de la pose sans bloquer le serveur
        async(() -> {
            SectionReader reader = new SectionReader(job.world);
            Positions blocks = placement.blocks();
            for (int i = 0; i < blocks.size; i++) {
                reader.state(blocks.x[i], blocks.y[i], blocks.z[i]);
            }
            return blocks.size;
        }, (read, error) -> applyUndo(job, pose, error));
    }

    /** Thread principal, en un tick : relecture, retrait, contrôle, puis blocs et argent rendus. */
    private void applyUndo(Job job, UndoLedger.Pose<Placement> pose, Throwable readError) {
        Player player = job.player;
        ConfigManager config = plugin.getConfigManager();
        try {
            if (readError != null) {
                if (isLive(player)) countError(player, readError);
                return;
            }
            // Rien n'a encore changé : la pose reste défaisable
            if (!isLive(player) || !isActionStillValid(player, job.region, job.island)) {
                return;
            }
            // À partir d'ici la pose est prise : un second clic ne trouvera plus rien à défaire
            int[] still = undoable.claim(pose);
            if (still == null) {
                Message.chat(config, "undo-gone").send(player);
                return;
            }
            Placement placement = pose.data;
            Positions blocks = placement.blocks();
            Material type = placement.item().getType();

            // Encore ce bloc, tel que posé : ni doublé, ni entamé, ni rempli, ni pris par un autre plugin
            SectionReader reader = new SectionReader(job.world);
            Map<Character, Boolean> intact = new HashMap<>();
            Positions targets = new Positions(still.length);
            char[] before = new char[still.length];
            for (int i : still) {
                int x = blocks.x[i], y = blocks.y[i], z = blocks.z[i];
                char state = reader.state(x, y, z);
                if (!intact.computeIfAbsent(state, now -> states.sameAsPlaced(now, placement.block()))
                    || config.isProtected(job.bukkitWorld, x, y, z)
                    || (states.tile[state] && (holdsSomething(job.bukkitWorld, x, y, z) || wasUsed(job.bukkitWorld, x, y, z)))) {
                    continue;
                }
                before[targets.size] = blocks.state[i];
                targets.add(x, y, z, state);
            }
            forgetResume(player, placement.resume());
            if (targets.size == 0) {
                Message.chat(config, "undo-nothing").send(player);
                return;
            }

            try {
                // L'eau ou la lave remplie par la pose revient avec le reste
                Throwable setError = setBlocks(job.world, player, targets, targets.size, i -> BlockTypesCache.states[before[i]]);
                Positions removed = changed(job.world, targets, targets.size, state -> states.material[state] != type);
                if (setError != null || removed.size == 0) {
                    plugin.getLogger().log(Level.SEVERE, "Erreur WorldEdit en défaisant le /place de " + player.getName()
                        + " (" + removed.size + "/" + targets.size + " blocs retirés)", setError);
                }
                if (removed.size == 0) {
                    Common.sendMessage(player, config.getMessage("internal-error"));
                    return;
                }

                // Un plugin qui garde des données sur un de ces blocs peut remplacer l'objet rendu pour lui
                PlayerCutBlocksEvent event = PlayerCutBlocksEvent.hasListeners() ? cutEvent(job, removed) : null;
                Map<ItemStack, Integer> items = new LinkedHashMap<>();
                for (int i = 0; i < removed.size; i++) {
                    List<ItemStack> replaced = event == null ? null : event.getDrops(i);
                    if (replaced == null) {
                        items.merge(placement.item(), 1, Integer::sum);
                    } else {
                        addItems(items, replaced);
                    }
                }
                Key blockKey = SuperiorSkyblockAPI.getKeys().getKey(placement.item());
                if (blockKey != null) {
                    job.island.handleBlockBreak(blockKey, removed.size);
                }
                giveItemsToPlayer(player, items);

                double money = removed.size * placement.price();
                if (!plugin.getVaultHook().depositPlayer(player, money)) {
                    plugin.getLogger().severe("/place défait par " + player.getName() + " : " + plugin.getVaultHook().format(money)
                        + " n'ont pas pu être rendus, à rembourser à la main.");
                }

                Message.chat(config, "undo-success")
                    .with("amount", Common.number(removed.size))
                    .block("type", type)
                    .with("price", plugin.getVaultHook().format(money))
                    .send(player);
                int missing = blocks.size - removed.size;
                if (missing > 0) {
                    Message.chat(config, "undo-missing").with("amount", Common.number(missing)).send(player);
                }
                config.playCutSound(player);
                plugin.getLogManager().logUndo(player, removed.size, blocks.size, type, money);
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.SEVERE, "/place de " + player.getName() + " défait en partie : " + targets.size + " "
                    + type + " et " + plugin.getVaultHook().format(targets.size * placement.price())
                    + " à vérifier et rendre à la main si besoin.", e);
                Common.sendMessage(player, config.getMessage("internal-error"));
            }
        } finally {
            unlock(job);
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Remplacer un bloc par un autre (fenêtre de /place)
    // ------------------------------------------------------------------------------------------------------------

    /**
     * Compte hors du thread principal les blocs de la sélection qu'on peut remplacer, rangés par objet (une torche murale
     * est une torche), les plus nombreux d'abord.
     *
     * @param then reçoit la liste sur le thread principal ; pas appelé si le joueur est parti ou si une autre de ses
     *             actions tourne déjà (double clic)
     */
    public void listReplaceable(Player player, ActionData action, Consumer<List<PlaceMenu.Replaceable>> then) {
        if (isBusy(player, action.getIsland())) {
            return;
        }
        Region region = action.getRegion();
        World world = worldOf(player, region);
        org.bukkit.World bukkitWorld = BukkitAdapter.adapt(world);
        UUID playerId = player.getUniqueId();
        busyPlayers.add(playerId);
        Map<Material, Material> blockOf = new EnumMap<>(Material.class);
        async(() -> {
            Map<Material, Integer> counts = new EnumMap<>(Material.class);
            scanReplaceable(world, bukkitWorld, region, null, (state, x, y, z) -> {
                counts.merge(states.item[state], 1, Integer::sum);
                blockOf.putIfAbsent(states.item[state], states.material[state]);
            });
            return counts;
        }, (counts, error) -> {
            busyPlayers.remove(playerId);
            if (!isLive(player)) {
                return;
            }
            if (error != null) {
                countError(player, error);
                return;
            }
            List<PlaceMenu.Replaceable> found = new ArrayList<>();
            counts.forEach((item, amount) ->
                found.add(new PlaceMenu.Replaceable(item, amount, dropsOf(blockOf.get(item)).isEmpty())));
            found.sort(Comparator.comparingInt(PlaceMenu.Replaceable::amount).reversed());
            then.accept(found);
        });
    }

    /**
     * Hors thread principal : donne chaque bloc de la sélection que /cut saurait couper, sauf l'eau, la lave (/place les
     * remplit) et les blocs en deux parties (porte, lit, grande plante : /place n'en pose pas non plus).
     *
     * @param only seulement les blocs que pose cet objet, null pour tous
     */
    private void scanReplaceable(World world, org.bukkit.World bukkitWorld, Region region, Material only, BlockVisitor visitor) {
        SectionReader reader = new SectionReader(world);
        ConfigManager config = plugin.getConfigManager();
        Set<Material> banned = config.getBannedCut();
        for (BlockVector3 pt : region) {
            int x = pt.x();
            int y = pt.y();
            int z = pt.z();
            char state = reader.state(x, y, z);
            Material item = states.item[state];
            if (item == null || (only != null && item != only) || !isCuttable(state, banned) || states.replaceable[state]
                || states.twoPart[state] || config.isProtected(bukkitWorld, x, y, z)) {
                continue;
            }
            visitor.visit(state, x, y, z);
        }
    }

    /**
     * Remplace dans la sélection les blocs que pose l'objet {@code old} : enlevés comme par /cut, le nouveau bloc posé
     * comme par /place, aux deux prix.
     *
     * @param template un exemplaire du bloc à poser
     * @param resumed  numéro du remplacement repris, 0 pour un nouveau
     */
    private void replace(Player player, Region region, Material old, ItemStack template, Island island, int resumed) {
        if (!isActionStillValid(player, region, island)) {
            return;
        }
        if (isBusy(player, island)) {
            Common.sendMessage(player, plugin.getConfigManager().getMessage("action-in-progress"));
            return;
        }
        if (countItems(player, template) == 0) {
            noBlocks(player, template);
            return;
        }
        Group group = plugin.getConfigManager().getPlayerGroup(player);
        int cap = group.limit();
        Job job = new Job(player, region, island, group, worldOf(player, region));
        BlockState block = placedState(template.getType());
        Positions found = new Positions(Math.min(cap, 4096));
        lock(job);
        async(() -> {
            int[] total = {0};
            scanReplaceable(job.world, job.bukkitWorld, region, old, (state, x, y, z) -> {
                if (total[0]++ < cap) {
                    found.add(x, y, z, state);
                }
            });
            return total[0];
        }, (total, error) -> applyReplace(job, old, found, total, error, template, block, resumed));
    }

    /**
     * Thread principal, en un tick : relecture, calcul de ce que le joueur peut faire, paiement, remplacement, contrôle,
     * objets rendus.
     *
     * @param total blocs à remplacer dans toute la sélection ; {@code found} s'arrête à la limite du groupe
     */
    private void applyReplace(Job job, Material old, Positions found, Integer total, Throwable scanError, ItemStack template,
                              BlockState block, int resumed) {
        Player player = job.player;
        ConfigManager config = plugin.getConfigManager();
        try {
            if (scanError != null) {
                if (isLive(player)) countError(player, scanError);
                return;
            }
            if (!isLive(player) || !isActionStillValid(player, job.region, job.island)) {
                return;
            }

            // Comme /cut : seuls les blocs restés identiques depuis le parcours, sans contenu
            SectionReader reader = new SectionReader(job.world);
            Positions targets = new Positions(found.size);
            int keptFull = 0;
            int gone = 0;
            for (int i = 0; i < found.size; i++) {
                int x = found.x[i], y = found.y[i], z = found.z[i];
                char state = reader.state(x, y, z);
                if (state != found.state[i] || config.isProtected(job.bukkitWorld, x, y, z)) {
                    gone++;
                } else if (states.tile[state] && holdsSomething(job.bukkitWorld, x, y, z)) {
                    keptFull++;
                } else {
                    targets.add(x, y, z, state);
                }
            }
            if (targets.size == 0) {
                Common.sendMessage(player, config.getMessage(keptFull > 0 ? "cut-kept-containers-only" : "replace-nothing"));
                return;
            }

            double price = job.group.getCutPrice() + job.group.getPlacePrice();
            ReplacePlan plan = planReplace(player, targets, template, price);
            int amount = plan.count();
            if (amount == 0 && plan.stop() == ReplacePlan.Stop.ROOM) {
                Message.chat(config, "replace-no-room").send(player);
                return;
            }
            if (amount == 0 && plan.stop() == ReplacePlan.Stop.BLOCKS) {
                noBlocks(player, template);
                return;
            }
            if (amount == 0 || !plugin.getVaultHook().has(player, amount * price)) {
                noMoney(player, Math.min(targets.size, countItems(player, template)) * price);
                return;
            }
            if (!plugin.getVaultHook().withdraw(player, amount * price)) {
                Common.sendMessage(player, config.getMessage("no-money-transaction-failed"));
                return;
            }
            Taken taken = removeItems(player, template, amount);
            if (taken.total() < amount) {
                plugin.getVaultHook().depositPlayer(player, (amount - taken.total()) * price);
                amount = taken.total();
                if (amount == 0) {
                    noBlocks(player, template);
                    return;
                }
            }

            try {
                Throwable setError = setBlocks(job.world, player, targets, amount, i -> block);

                // Seuls les blocs réellement remplacés sont payés, pris et rendus
                Material newType = template.getType();
                Positions replaced = changed(job.world, targets, amount, state -> states.material[state] == newType);
                int notReplaced = amount - replaced.size;
                if (notReplaced > 0) {
                    refund(player, template, notReplaced, notReplaced * price);
                }
                if (setError != null) {
                    plugin.getLogger().log(Level.SEVERE, "Erreur WorldEdit pendant un remplacement pour " + player.getName()
                        + " (" + replaced.size + "/" + amount + " blocs remplacés)", setError);
                }
                if (replaced.size == 0) {
                    worldEditError(player, setError, "aucun bloc remplacé");
                    return;
                }

                Map<ItemStack, Integer> drops = takeDown(job, replaced);
                countPlaced(job, template, replaced);
                giveItemsToPlayer(player, drops);

                double charged = replaced.size * price;
                Message.chat(config, "replaced-success")
                    .with("amount", Common.number(replaced.size))
                    .block("old", old)
                    .block("type", newType)
                    .with("price", plugin.getVaultHook().format(charged))
                    .send(player);
                if (keptFull > 0) {
                    Common.sendMessage(player, config.getMessage("cut-kept-containers").replace("%amount%", String.valueOf(keptFull)));
                }
                int remaining = total - gone - keptFull - replaced.size;
                if (remaining > 0 && notReplaced == 0) {
                    offerResume(job, Shape.FULL, old, template, remaining, false, switch (plan.stop()) {
                        case BLOCKS -> "stop-blocks";
                        case MONEY -> "stop-money";
                        case ROOM -> "stop-room";
                        case NONE -> "stop-limit";
                    });
                } else {
                    forgetResume(player, resumed);
                }
                config.playBuildSound(player);
                plugin.getLogManager().logReplace(player, replaced.size, old, newType, charged, describe(drops));
            } catch (RuntimeException e) {
                paidFailure(player, "remplacement", amount * price, template.getType(), amount, e);
            }
        } finally {
            unlock(job);
        }
    }

    /** Combien de ces blocs le joueur peut remplacer avec ses blocs, son argent et sa place. */
    private ReplacePlan planReplace(Player player, Positions targets, ItemStack template, double price) {
        Map<Material, List<ItemStack>> dropsOfBlock = new EnumMap<>(Material.class);
        int[] returned = new int[targets.size];
        for (int i = 0; i < targets.size; i++) {
            char state = targets.state[i];
            for (ItemStack drop : dropsOfBlock.computeIfAbsent(states.material[state], this::dropsOf)) {
                returned[i] += drop.getAmount() * states.cutItems[state];
            }
        }
        // Un bloc peut rendre deux objets (pot garni) : la plus petite des deux places vaut pour les deux
        long room = Long.MAX_VALUE;
        int returnedStack = Integer.MAX_VALUE;
        for (List<ItemStack> drops : dropsOfBlock.values()) {
            for (ItemStack drop : drops) {
                room = Math.min(room, pages.freeSpace(player, drop.asOne()));
                returnedStack = Math.min(returnedStack, drop.getMaxStackSize());
            }
        }
        int[] worn = PagesHook.wornPiles(player, template);
        // Rien n'est rendu (verre, glace...) : la place ne manque jamais
        boolean nothing = room == Long.MAX_VALUE;
        return ReplacePlan.of(returned, countItems(player, template), worn, template.getMaxStackSize(),
            nothing ? 0 : returnedStack, nothing ? 0 : room, plugin.getVaultHook().getBalance(player), price);
    }

    // ------------------------------------------------------------------------------------------------------------
    // /cut
    // ------------------------------------------------------------------------------------------------------------

    /**
     * /cut : compte hors du thread principal les blocs à couper (arrêt dès que la limite du groupe est dépassée),
     * puis met l'action en attente du bouton [Couper] (ou de /cut confirm) et annonce le prix total.
     */
    public void requestCut(Player player, Island island, Region selection, Group group) {
        if (isBusy(player, island)) {
            Common.sendMessage(player, plugin.getConfigManager().getMessage("action-in-progress"));
            return;
        }
        int limit = cutLimit(group);
        Region region = selection.clone();
        World world = BukkitAdapter.adapt(player.getWorld());
        org.bukkit.World bukkitWorld = player.getWorld();
        UUID playerId = player.getUniqueId();
        busyPlayers.add(playerId);
        async(() -> scanCut(world, bukkitWorld, region, limit, null), (count, error) -> {
            busyPlayers.remove(playerId);
            if (!isLive(player)) {
                return;
            }
            if (error != null) {
                countError(player, error);
                return;
            }
            if (count > group.limit()) {
                tooLarge(player, group);
                return;
            }
            if (count == 0) {
                Common.sendMessage(player, plugin.getConfigManager().getMessage("no-cuttable-blocks-in-selection"));
                return;
            }
            plugin.getActionManager().startAction(player, region, ActionData.ActionType.CUT, island);
            ConfigManager config = plugin.getConfigManager();
            Message.chat(config, "cut-question")
                .with("amount", Common.number(count))
                .with("price", plugin.getVaultHook().format(group.getCutPrice()))
                .with("total_price", plugin.getVaultHook().format(count * group.getCutPrice()))
                .with("time", config.getCancelTime())
                .button("cut-button", "/cut " + config.getConfirmWord())
                .button("cancel-button", "/cut " + config.getCancelWord())
                .send(player);
        });
    }

    /**
     * /cut confirm.
     */
    public void executeCut(Player player, Region region, Island island) {
        // L'état du joueur a pu changer pendant le délai de confirmation (île quittée, droits retirés...)
        if (!isActionStillValid(player, region, island)) {
            return;
        }
        if (isBusy(player, island)) {
            Common.sendMessage(player, plugin.getConfigManager().getMessage("action-in-progress"));
            return;
        }
        Group group = plugin.getConfigManager().getPlayerGroup(player);
        int limit = cutLimit(group);
        Job job = new Job(player, region, island, group, worldOf(player, region));
        Positions found = new Positions(Math.min(limit, 4096));
        lock(job);
        async(() -> scanCut(job.world, job.bukkitWorld, region, limit, found),
            (count, error) -> applyCut(job, found, error));
    }

    /** La limite du groupe plus un : trouver un bloc de trop suffit à refuser la sélection. */
    private static int cutLimit(Group group) {
        return group.limit() < Integer.MAX_VALUE ? group.limit() + 1 : Integer.MAX_VALUE;
    }

    /**
     * Hors thread principal : blocs que /cut peut couper (ni air, ni incassable en survie, ni interdit, ni protégé),
     * dans l'ordre de WorldEdit.
     */
    private int scanCut(World world, org.bukkit.World bukkitWorld, Region region, int limit, Positions out) {
        SectionReader reader = new SectionReader(world);
        ConfigManager config = plugin.getConfigManager();
        Set<Material> banned = config.getBannedCut();
        int found = 0;
        for (BlockVector3 pt : region) {
            int x = pt.x();
            int y = pt.y();
            int z = pt.z();
            char state = reader.state(x, y, z);
            if (!isCuttable(state, banned) || config.isProtected(bukkitWorld, x, y, z)) {
                continue;
            }
            if (out != null) {
                out.add(x, y, z, state);
            }
            if (++found >= limit) {
                break;
            }
        }
        return found;
    }

    /** Bloc que /cut a le droit de prendre : ni air, ni incassable en survie, ni interdit par banned-blocks.cut. */
    boolean isCuttable(char state, Set<Material> banned) {
        // Interdiction par bloc ou par l'objet qui le pose : KELP couvre KELP_PLANT, PLAYER_HEAD PLAYER_WALL_HEAD
        return !states.neverCut[state] && !banned.contains(states.material[state])
            && (states.item[state] == null || !banned.contains(states.item[state]));
    }

    /** Thread principal, en un tick : relecture, paiement, retrait, contrôle, objets rendus. */
    private void applyCut(Job job, Positions found, Throwable scanError) {
        Player player = job.player;
        try {
            if (scanError != null) {
                if (isLive(player)) countError(player, scanError);
                return;
            }
            if (!isLive(player) || !isActionStillValid(player, job.region, job.island)) {
                return;
            }
            if (found.size > job.group.limit()) {
                // La sélection a grossi depuis la commande
                tooLarge(player, job.group);
                return;
            }

            // Seuls les blocs encore identiques à ceux du parcours sont coupés : un bloc cassé ou changé entre-temps
            // n'est ni payé ni rendu.
            SectionReader reader = new SectionReader(job.world);
            ConfigManager config = plugin.getConfigManager();
            Positions targets = new Positions(found.size);
            int keptFull = 0;
            for (int i = 0; i < found.size; i++) {
                int x = found.x[i], y = found.y[i], z = found.z[i];
                char state = reader.state(x, y, z);
                if (state != found.state[i] || config.isProtected(job.bukkitWorld, x, y, z)) {
                    continue;
                }
                if (states.tile[state] && holdsSomething(job.bukkitWorld, x, y, z)) {
                    keptFull++;
                    continue;
                }
                targets.add(x, y, z, state);
            }
            addPartners(job, reader, targets);
            if (targets.size == 0) {
                Common.sendMessage(player, plugin.getConfigManager().getMessage(keptFull > 0
                    ? "cut-kept-containers-only" : "no-cuttable-blocks-in-selection"));
                return;
            }

            double price = job.group.getCutPrice();
            double cost = targets.size * price;
            if (!plugin.getVaultHook().has(player, cost)) {
                noMoney(player, cost);
                return;
            }
            if (!plugin.getVaultHook().withdraw(player, cost)) {
                Common.sendMessage(player, plugin.getConfigManager().getMessage("no-money-transaction-failed"));
                return;
            }

            try {
                BlockState air = BlockTypes.AIR.getDefaultState();
                Throwable setError = setBlocks(job.world, job.player, targets, targets.size, i -> air);

                // Seuls les blocs réellement retirés sont payés et rendus
                Positions cut = changed(job.world, targets, targets.size, state -> state == airState);
                int notCut = targets.size - cut.size;
                if (notCut > 0) {
                    plugin.getVaultHook().depositPlayer(player, notCut * price);
                }
                if (setError != null) {
                    plugin.getLogger().log(Level.SEVERE, "Erreur WorldEdit pendant /cut pour " + player.getName()
                        + " (" + cut.size + "/" + targets.size + " blocs retirés)", setError);
                }
                if (cut.size == 0) {
                    worldEditError(player, setError, "aucun bloc retiré");
                    return;
                }

                Map<ItemStack, Integer> drops = takeDown(job, cut);
                giveItemsToPlayer(player, drops);

                double charged = cut.size * price;
                Common.sendMessage(player, plugin.getConfigManager().getMessage("cut-success")
                    .replace("%amount%", Common.number(cut.size))
                    .replace("%price%", plugin.getVaultHook().format(charged)));
                if (keptFull > 0) {
                    Common.sendMessage(player, plugin.getConfigManager().getMessage("cut-kept-containers")
                        .replace("%amount%", String.valueOf(keptFull)));
                }
                plugin.getConfigManager().playCutSound(player);

                plugin.getLogManager().logCut(player, cut.size, charged, describe(drops));
            } catch (RuntimeException e) {
                paidFailure(player, "/cut", cost, null, 0, e);
            }
        } finally {
            unlock(job);
        }
    }

    /**
     * Thread principal, juste après le retrait de ces blocs ({@code removed} garde leur état d'avant) : les sort du compte
     * de l'île et des poses à défaire.
     *
     * @return les objets à rendre au joueur, sans les donner
     */
    private Map<ItemStack, Integer> takeDown(Job job, Positions removed) {
        return takeDown(job, removed, new BitSet());
    }

    /**
     * @param replaced reçoit le numéro des blocs dont un autre plugin a remplacé les objets
     * @see #takeDown(Job, Positions)
     */
    Map<ItemStack, Integer> takeDown(Job job, Positions removed, BitSet replaced) {
        // Un plugin qui garde des données sur un bloc coupé peut remplacer les objets rendus pour lui
        PlayerCutBlocksEvent cutEvent = PlayerCutBlocksEvent.hasListeners() ? cutEvent(job, removed) : null;
        Map<ItemStack, Integer> drops = new LinkedHashMap<>();

        // Objets rendus et blocs retirés du compte de l'île, par matériau
        Map<Material, Integer> items = new EnumMap<>(Material.class);
        Map<Material, Integer> islandBlocks = new EnumMap<>(Material.class);
        for (int i = 0; i < removed.size; i++) {
            char state = removed.state[i];
            Material material = states.material[state];
            List<ItemStack> others = cutEvent == null ? null : cutEvent.getDrops(i);
            if (others == null) {
                items.merge(material, (int) states.cutItems[state], Integer::sum);
            } else {
                addItems(drops, others);
                replaced.set(i);
            }
            islandBlocks.merge(material, (int) states.islandAmount[state], Integer::sum);
        }
        disown(job.bukkitWorld, removed);
        for (Map.Entry<Material, Integer> entry : islandBlocks.entrySet()) {
            Key blockKey = SuperiorSkyblockAPI.getKeys().getKey(entry.getKey(), (short) 0);
            if (blockKey == null) continue;
            try {
                job.island.handleBlockBreak(blockKey, entry.getValue());
            } catch (Exception e) {
                plugin.getLogger().log(Level.SEVERE, "handleBlockBreak a échoué pour la clé " + blockKey, e);
            }
        }
        for (Map.Entry<Material, Integer> entry : items.entrySet()) {
            if (entry.getValue() <= 0) continue;
            for (ItemStack drop : dropsOf(entry.getKey())) {
                drops.merge(drop.asOne(), drop.getAmount() * entry.getValue(), Integer::sum);
            }
        }
        return drops;
    }

    /** Ajoute des piles à un compte d'objets. */
    static void addItems(Map<ItemStack, Integer> items, List<ItemStack> stacks) {
        for (ItemStack stack : stacks) {
            items.merge(stack.asOne(), stack.getAmount(), Integer::sum);
        }
    }

    /** Objets rendus, pour le journal : « 320 COBBLESTONE, 2 DIRT ». */
    static String describe(Map<ItemStack, Integer> drops) {
        Map<Material, Integer> logged = new EnumMap<>(Material.class);
        drops.forEach((item, amount) -> logged.merge(item.getType(), amount, Integer::sum));
        return logged.entrySet().stream()
            .map(entry -> entry.getValue() + " " + entry.getKey())
            .collect(Collectors.joining(", "));
    }

    /** Thread principal : annonce les blocs retirés ({@link PlayerCutBlocksEvent}). */
    PlayerCutBlocksEvent cutEvent(Job job, Positions cut) {
        List<PlayerCutBlocksEvent.CutBlock> blocks = new ArrayList<>(cut.size);
        for (int i = 0; i < cut.size; i++) {
            blocks.add(new PlayerCutBlocksEvent.CutBlock(cut.x[i], cut.y[i], cut.z[i], states.material[cut.state[i]]));
        }
        PlayerCutBlocksEvent event = new PlayerCutBlocksEvent(job.player, job.bukkitWorld, blocks);
        Bukkit.getPluginManager().callEvent(event);
        return event;
    }

    /**
     * Thread principal : le bloc garde quelque chose que /cut ferait disparaître (contenu d'un conteneur, livre d'un
     * pupitre, disque, abeilles, motifs d'une bannière, tessons d'un pot décoré, profil d'une tête, nourriture d'un feu
     * de camp, créature d'un spawner). Il reste en place.
     */
    static boolean holdsSomething(org.bukkit.World world, int x, int y, int z) {
        org.bukkit.block.BlockState state = world.getBlockAt(x, y, z).getState(false);
        if (state instanceof InventoryHolder holder && !holder.getInventory().isEmpty()) {
            return true;
        }
        if (state instanceof EntityBlockStorage<?> storage && storage.getEntityCount() > 0) {
            return true;
        }
        // La créature, et le nombre de spawners empilés par un autre plugin, ne sont pas dans l'objet rendu
        if (state instanceof CreatureSpawner) {
            return true;
        }
        if (state instanceof Banner banner && banner.numberOfPatterns() > 0) {
            return true;
        }
        if (state instanceof DecoratedPot pot && pot.getSherds().values().stream().anyMatch(m -> m != Material.BRICK)) {
            return true;
        }
        if (state instanceof Skull skull && skull.getProfile() != null) {
            return true;
        }
        if (state instanceof Campfire campfire) {
            for (int i = 0; i < campfire.getSize(); i++) {
                ItemStack item = campfire.getItem(i);
                if (item != null && !item.getType().isAir()) return true;
            }
        }
        return false;
    }

    /** Thread principal : four ou alambic qui a servi, même vidé (combustible allumé, expérience des cuissons en attente). */
    static boolean wasUsed(org.bukkit.World world, int x, int y, int z) {
        org.bukkit.block.BlockState state = world.getBlockAt(x, y, z).getState(false);
        if (state instanceof Furnace furnace) {
            return furnace.getBurnTime() > 0 || furnace.getCookTime() > 0 || !furnace.getRecipesUsed().isEmpty();
        }
        return state instanceof BrewingStand stand && (stand.getFuelLevel() > 0 || stand.getBrewingTime() > 0);
    }

    /**
     * Objets rendus pour un bloc coupé : replace-give de la config, sinon l'objet qui pose le bloc. Un pot de fleur
     * garni rend le pot et la plante.
     */
    List<ItemStack> dropsOf(Material material) {
        ItemStack custom = plugin.getConfigManager().getCustomDrop(material);
        if (custom != null) {
            return custom.getType().isAir() ? List.of() : List.of(custom.clone());
        }
        String name = material.name();
        if (name.startsWith("POTTED_")) {
            List<ItemStack> drops = new ArrayList<>(2);
            drops.add(new ItemStack(Material.FLOWER_POT));
            String plant = name.substring("POTTED_".length())
                .replace("FLOWERING_AZALEA_BUSH", "FLOWERING_AZALEA")
                .replace("AZALEA_BUSH", "AZALEA");
            Material plantMaterial = Material.matchMaterial(plant);
            if (plantMaterial != null && plantMaterial.isItem()) {
                drops.add(new ItemStack(plantMaterial));
            }
            return drops;
        }
        // Le bloc lui-même, sinon l'objet qui le pose (torche murale : torche, carottes : carotte...). Eau, lave : rien.
        Material item = states.itemOf(material);
        return item == null ? List.of() : List.of(new ItemStack(item));
    }

    // ------------------------------------------------------------------------------------------------------------
    // Commun
    // ------------------------------------------------------------------------------------------------------------

    /**
     * Thread principal : pose {@code block.apply(i)} à chacune des {@code count} premières positions. FAWE applique
     * immédiatement sur le thread principal. Renvoie l'erreur éventuelle (le contrôle qui suit compte ce qui a réellement changé).
     * <p>
     * L'édition porte le joueur comme auteur : les journaux qui écoutent WorldEdit (Prism, SHGuard) la rangent à son nom.
     * Le reste est réglé comme une édition sans auteur, pour que rien d'autre ne change : ni limite ni zone FAWE du
     * joueur (le groupe et l'île font déjà la limite), ni contrôle de mémoire, mode rapide de la console, et historique
     * FAWE rangé sous la console, jamais sous le joueur (un //undo ne doit pas pouvoir rendre les blocs d'un /cut).
     */
    private static Throwable setBlocks(World world, Player player, Positions positions, int count, IntFunction<BlockState> block) {
        try (EditSession session = editSession(world, player)) {
            for (int i = 0; i < count; i++) {
                session.setBlock(positions.x[i], positions.y[i], positions.z[i], block.apply(i));
            }
            Operations.complete(session.commit());
            return null;
        } catch (RuntimeException e) { // WorldEditException comprise
            return e;
        }
    }

    private static EditSession editSession(World world, Player player) {
        // FAWE peut supprimer tout ce qui se trouve dans un bloc posé (keep-entities-in-blocks: false dans sa config) :
        // objets au sol, animaux et cadres pris dans un /place seraient perdus. Le réglage n'est lu qu'à la création de
        // la session, il est remis juste après.
        Boolean keepEntities = null;
        try {
            keepEntities = Settings.settings().EXPERIMENTAL.KEEP_ENTITIES_IN_BLOCKS;
            Settings.settings().EXPERIMENTAL.KEEP_ENTITIES_IN_BLOCKS = true;
        } catch (LinkageError ignored) {
            // Réglage absent de cette version de FAWE
        }
        try {
            return WorldEdit.getInstance().newEditSessionBuilder()
                .world(world)
                .actor(BukkitAdapter.adapt(player))
                .limitUnlimited()
                .allowedRegionsEverywhere()
                .checkMemory(false)
                .fastMode(!Settings.settings().HISTORY.ENABLE_FOR_CONSOLE)
                .changeSet(Settings.settings().HISTORY.USE_DISK, Identifiable.CONSOLE)
                .build();
        } finally {
            if (keepEntities != null) {
                Settings.settings().EXPERIMENTAL.KEEP_ENTITIES_IN_BLOCKS = keepEntities;
            }
        }
    }

    /**
     * Thread principal : parmi les {@code count} premières positions, celles dont l'état est maintenant accepté par
     * {@code expected}. L'état gardé pour chacune est celui d'avant la modification.
     */
    static Positions changed(World world, Positions positions, int count, StatePredicate expected) {
        SectionReader reader = new SectionReader(world);
        Positions changed = new Positions(count);
        for (int i = 0; i < count; i++) {
            if (expected.test(reader.state(positions.x[i], positions.y[i], positions.z[i]))) {
                changed.add(positions.x[i], positions.y[i], positions.z[i], positions.state[i]);
            }
        }
        return changed;
    }

    /**
     * Lance {@code work} hors du thread principal puis {@code onMain} sur le thread principal avec son résultat ou
     * son erreur. Le plugin arrêté entre-temps : la suite est abandonnée (rien n'a été payé).
     */
    private <T> void async(Callable<T> work, BiConsumer<T, Throwable> onMain) {
        try {
            worker.execute(() -> {
                T result = null;
                Throwable error = null;
                try {
                    result = work.call();
                } catch (Throwable t) {
                    error = t;
                }
                T finalResult = result;
                Throwable finalError = error;
                try {
                    Bukkit.getScheduler().runTask(plugin, () -> onMain.accept(finalResult, finalError));
                } catch (IllegalPluginAccessException ignored) {
                    // Plugin désactivé
                }
            });
        } catch (RejectedExecutionException e) {
            onMain.accept(null, e); // Plugin en cours d'arrêt : on est déjà sur le thread principal
        }
    }

    /**
     * Le joueur est toujours connecté avec cette même session, et vivant (l'inventaire d'un mort est vidé à sa
     * réapparition). Après une déconnexion, isOnline() reste vrai sur l'ancien objet dès que le joueur est revenu, mais
     * son inventaire n'est plus celui du jeu.
     */
    static boolean isLive(Player player) {
        return player.isConnected() && !player.isDead() && Bukkit.getPlayer(player.getUniqueId()) == player;
    }

    /**
     * /cut : la moitié jumelle d'une porte, d'une grande plante ou d'un lit coupé est coupée avec lui, même hors de la
     * sélection, comme quand on casse le bloc à la main. Sinon elle disparaîtrait au prochain voisin mis à jour sans
     * rien rendre, et SuperiorSkyblock2 la compterait encore.
     */
    private void addPartners(Job job, SectionReader reader, Positions targets) {
        ConfigManager config = plugin.getConfigManager();
        Set<Long> taken = null;
        int initial = targets.size;
        for (int i = 0; i < initial; i++) {
            char state = targets.state[i];
            if (!states.twoPart[state]) continue;
            if (taken == null) {
                taken = new HashSet<>();
                for (int j = 0; j < targets.size; j++) taken.add(targets.key(j));
            }
            int px = targets.x[i] + states.partnerDx[state];
            int py = targets.y[i] + states.partnerDy[state];
            int pz = targets.z[i] + states.partnerDz[state];
            long key = Positions.pack(px, py, pz);
            if (taken.contains(key)) continue;
            char other = reader.state(px, py, pz);
            if (!states.twins(state, other)) continue;
            if (config.isProtected(job.bukkitWorld, px, py, pz)
                || !job.island.isInsideRange(new org.bukkit.Location(job.bukkitWorld, px, py, pz))) continue;
            targets.add(px, py, pz, other);
            taken.add(key);
        }
    }

    /**
     * Erreur après le paiement : rien n'est rendu automatiquement (l'état exact est inconnu), tout est journalisé pour
     * un remboursement à la main.
     */
    private void paidFailure(Player player, String action, double paid, Material items, int itemCount, Exception e) {
        plugin.getLogger().log(Level.SEVERE, action + " de " + player.getName() + " interrompu après le paiement : "
            + plugin.getVaultHook().format(paid) + " prélevés" + (items != null ? ", " + itemCount + " " + items + " retirés" : "")
            + ". À vérifier et rembourser à la main si besoin.", e);
        Common.sendMessage(player, plugin.getConfigManager().getMessage("internal-error"));
    }

    void lock(Job job) {
        busyPlayers.add(job.playerId);
        busyIslands.add(job.islandId);
    }

    void unlock(Job job) {
        busyPlayers.remove(job.playerId);
        busyIslands.remove(job.islandId);
    }

    private void countError(Player player, Throwable error) {
        plugin.getLogger().log(Level.SEVERE, "Erreur pendant la lecture d'une sélection pour " + player.getName(), error);
        Common.sendMessage(player, plugin.getConfigManager().getMessage("count-error")
            .replace("%error%", String.valueOf(error.getMessage())));
    }

    private void worldEditError(Player player, Throwable setError, String otherwise) {
        Common.sendMessage(player, plugin.getConfigManager().getMessage("worldedit-error")
            .replace("%error%", String.valueOf(setError != null ? setError.getMessage() : otherwise)));
    }

    private void noBlocks(Player player, ItemStack template) {
        Message.chat(plugin.getConfigManager(), "no-blocks").block("type", template.getType()).send(player);
    }

    private void noMoney(Player player, double cost) {
        double missing = cost - plugin.getVaultHook().getBalance(player);
        Common.sendMessage(player, plugin.getConfigManager().getMessage("no-money")
            .replace("%missing%", plugin.getVaultHook().format(missing)));
    }

    private void tooLarge(Player player, Group group) {
        Common.sendMessage(player, plugin.getConfigManager().getMessage("selection-too-large").replace("%max%", group.limitText()));
    }

    /**
     * Rend au joueur des blocs et l'argent correspondant (blocs payés mais pas posés).
     */
    private void refund(Player player, ItemStack template, int amount, double money) {
        if (money > 0) {
            plugin.getVaultHook().depositPlayer(player, money);
        }
        if (amount > 0) {
            giveItemsToPlayer(player, Map.of(template, amount));
        }
    }

    /** Exemplaires de cet objet chez le joueur : inventaire porté (sans main secondaire) et autres pages. */
    int countItems(Player player, ItemStack template) {
        return PagesHook.countWorn(player, template) + pages.countStored(player, template);
    }

    /**
     * Objets retirés à un joueur.
     *
     * @param total  exemplaires retirés
     * @param stored ceux qui viennent de ses autres pages d'inventaire
     */
    record Taken(int total, int stored) {
    }

    /**
     * Retire jusqu'à {@code amount} items identiques à {@code itemToRemove} : inventaire porté d'abord, puis autres pages.
     */
    private Taken removeItems(Player player, ItemStack itemToRemove, int amount) {
        Taken taken = takeItems(player, itemToRemove, amount);
        player.updateInventory();
        return taken;
    }

    /** Comme {@link #removeItems}, sans renvoyer tout l'inventaire au joueur : le serveur lui envoie les cases changées. */
    Taken takeItems(Player player, ItemStack itemToRemove, int amount) {
        if (amount <= 0) return new Taken(0, 0);
        int remaining = amount;

        ItemStack[] contents = player.getInventory().getStorageContents();
        for (int i = 0; i < contents.length && remaining > 0; i++) {
            ItemStack current = contents[i];
            if (current != null && current.isSimilar(itemToRemove)) {
                int currentAmount = current.getAmount();
                if (remaining >= currentAmount) {
                    player.getInventory().setItem(i, null);
                    remaining -= currentAmount;
                } else {
                    current.setAmount(currentAmount - remaining);
                    remaining = 0;
                }
            }
        }
        // L'inventaire porté n'en a plus : le reste vient des autres pages
        int stored = pages.takeStored(player, itemToRemove, remaining);
        return new Taken(amount - remaining + stored, stored);
    }

    /**
     * Monde de la sélection (et non celui du joueur à l'instant de la confirmation).
     */
    private World worldOf(Player player, Region region) {
        World regionWorld = region.getWorld();
        return regionWorld != null ? regionWorld : BukkitAdapter.adapt(player.getWorld());
    }

    /**
     * Revérifie, au moment de la confirmation puis juste avant de payer, ce qui n'était contrôlé qu'à la saisie de la commande.
     * Le joueur doit aussi être dans le monde de la zone : les boutons restent dans le chat, et confirmés depuis une arène ou un
     * parcours, ils prendraient ou donneraient les objets dans un inventaire prêté, repris à la sortie.
     */
    private boolean isActionStillValid(Player player, Region region, Island island) {
        if (BukkitAdapter.adapt(worldOf(player, region)) != player.getWorld()) {
            Message.chat(plugin.getConfigManager(), "other-world").send(player);
            return false;
        }
        Island current = plugin.getSsbHook().getIsland(player);
        if (current == null || !current.getUniqueId().equals(island.getUniqueId())) {
            Common.sendMessage(player, plugin.getConfigManager().getMessage("no-island"));
            return false;
        }
        if (!plugin.getSsbHook().isSelectionOnIsland(region, island)) {
            Common.sendMessage(player, plugin.getConfigManager().getMessage("outside-island"));
            return false;
        }
        if (!plugin.getSsbHook().hasPermission(player, island)) {
            Common.sendMessage(player, plugin.getConfigManager().getMessage("no-island-perm"));
            return false;
        }
        return true;
    }

    /**
     * Donne les objets au joueur, par piles : inventaire porté puis autres pages ; ce qui ne rentre pas lui est posé
     * dessus comme le reste d'un /give (voir {@link PagesHook#give}).
     *
     * @param items objet (quantité ignorée) et nombre à donner
     */
    void giveItemsToPlayer(Player player, Map<ItemStack, Integer> items) {
        List<ItemStack> stacks = new ArrayList<>();
        items.forEach((item, total) -> {
            int maxStackSize = Math.max(1, item.getMaxStackSize());
            for (int left = total; left > 0 && !item.isEmpty(); left -= maxStackSize) {
                stacks.add(item.asQuantity(Math.min(left, maxStackSize)));
            }
        });
        if (!stacks.isEmpty()) {
            pages.give(player, stacks);
        }
    }

    /** Reçoit les blocs trouvés par un parcours. */
    @FunctionalInterface
    private interface BlockVisitor {
        void visit(char state, int x, int y, int z);
    }

    @FunctionalInterface
    interface StatePredicate {
        boolean test(char state);
    }

    /** Joueur, sélection et île d'une action confirmée. */
    static final class Job {
        final Player player;
        final UUID playerId;
        /** Null pour une action de l'API, donnée case par case. */
        final Region region;
        final Island island;
        final UUID islandId;
        final Group group;
        final World world;
        final org.bukkit.World bukkitWorld;

        Job(Player player, Region region, Island island, Group group, World world) {
            this.player = player;
            this.playerId = player.getUniqueId();
            this.region = region;
            this.island = island;
            this.islandId = island.getUniqueId();
            this.group = group;
            this.world = world;
            this.bukkitWorld = BukkitAdapter.adapt(world);
        }
    }
}

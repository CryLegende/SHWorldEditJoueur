package org.Cry_Legende.sHWorldEditJoueur.managers;

import com.bgsoftware.superiorskyblock.api.SuperiorSkyblockAPI;
import com.bgsoftware.superiorskyblock.api.island.Island;
import com.bgsoftware.superiorskyblock.api.key.Key;
import com.fastasyncworldedit.core.Fawe;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.world.block.BlockState;
import com.sk89q.worldedit.world.block.BlockTypes;
import com.sk89q.worldedit.world.block.BlockTypesCache;
import net.kyori.adventure.text.Component;
import org.Cry_Legende.sHWorldEditJoueur.SHWorldEditJoueur;
import org.Cry_Legende.sHWorldEditJoueur.api.PlayerCutBlocksEvent;
import org.Cry_Legende.sHWorldEditJoueur.api.PlayerPlaceBlocksEvent;
import org.Cry_Legende.sHWorldEditJoueur.api.ZoneEditor;
import org.Cry_Legende.sHWorldEditJoueur.config.ConfigManager;
import org.Cry_Legende.sHWorldEditJoueur.hooks.PagesHook;
import org.Cry_Legende.sHWorldEditJoueur.hooks.SuperiorSkyblockHook;
import org.Cry_Legende.sHWorldEditJoueur.managers.WorldEditManager.Job;
import org.Cry_Legende.sHWorldEditJoueur.utils.BlockStates;
import org.Cry_Legende.sHWorldEditJoueur.utils.Message;
import org.Cry_Legende.sHWorldEditJoueur.utils.SectionReader;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.logging.Level;
import java.util.stream.IntStream;

/**
 * L'API {@link ZoneEditor} : poser, remplacer ou enlever les blocs d'une liste de cases, ou en mettre un partout, sans prix,
 * et défaire la dernière action.
 *
 * <p>Une action tient dans un seul appel, sur le thread principal : chaque case est relue, les objets sont pris, les blocs
 * changés un par un ({@link DirectEdit}), puis relus, et ce qui n'a pas changé est rendu. Rien ne peut se glisser entre
 * deux de ces étapes. La lecture ne charge aucun chunk.
 */
public final class ZoneManager implements ZoneEditor {

    private static final long[] NO_CELLS = {};

    private final SHWorldEditJoueur plugin;
    private final ConfigManager config;
    private final SuperiorSkyblockHook islands;
    private final WorldEditManager blocks;
    private final BlockStates states;
    private final UndoLedger<Done> undoable;

    /**
     * Ce qu'il faut pour défaire une action.
     *
     * @param cells    blocs changés, avec l'état que chaque position avait avant
     * @param replaced objet du bloc remplacé, null pour les autres actions
     * @param template un exemplaire du bloc posé, null si rien n'a été posé
     * @param placed   état laissé à la place de chaque état d'avant : un bloc remplacé peut donner son sens au nouveau
     * @param perBlock objets pris pour chaque bloc posé
     * @param returned objets qu'un bloc enlevé a rendus, par matériau ({@link BlockStates#cutItems} fois)
     * @param lost     numéro des blocs dont un autre plugin a remplacé les objets : ils ne se reposent pas
     */
    record Done(Action action, Island island, Positions cells, Material replaced, ItemStack template,
                Map<Character, Character> placed, int perBlock, Map<Material, List<ItemStack>> returned, BitSet lost) {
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

    public ZoneManager(SHWorldEditJoueur plugin, WorldEditManager blocks) {
        this.plugin = plugin;
        this.config = plugin.getConfigManager();
        this.islands = plugin.getSsbHook();
        this.blocks = blocks;
        this.states = blocks.states;
        this.undoable = blocks.undoableZones;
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
        if (!plugin.isEnabled() || !WorldEditManager.isLive(player)) {
            return Component.empty();
        }
        // Depuis un parcours ou un duel, les objets sortiraient d'un inventaire prêté ou y entreraient
        if (player.getWorld() != world || !islands.isIslandsWorld(world)) {
            return text("other-world");
        }
        if (island == null || !island.isInside(player.getLocation())) {
            return text("no-island");
        }
        if (!islands.hasPermission(player, island)) {
            return text("no-island-perm");
        }
        return blocks.isBusy(player, island) ? text("action-in-progress") : null;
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
        char state = BukkitAdapter.adapt(block.getBlockData()).getOrdinalChar();
        return blocks.isCuttable(state, config.getBannedCut())
            && isUntouched(block.getWorld(), Action.REMOVE, state, block.getX(), block.getY(), block.getZ());
    }

    @Override
    public int itemsPerBlock(BlockData block) {
        if (!placeable(block.getMaterial())) {
            return 0;
        }
        BlockState placed = BlockStates.placed(BukkitAdapter.adapt(block));
        return placed == null ? 0 : states.cutItems[placed.getOrdinalChar()];
    }

    @Override
    public int owned(Player player, Material item) {
        return item.isItem() && !item.isAir() ? blocks.countItems(player, new ItemStack(item)) : 0;
    }

    /**
     * Le bloc de cet état peut-il changer ? D'après son état seul, voir {@link #isUntouched} pour le reste.
     *
     * @param item objet du bloc à remplacer (REPLACE) ou à poser (SET), null pour les autres actions
     */
    private boolean matches(Action action, char state, Material item, Set<Material> banned) {
        return switch (action) {
            case PLACE -> states.replaceable[state];
            // Comme la liste de « Remplacer un bloc » : ni eau, ni lave, ni bloc en deux parties
            case REPLACE -> item != null && states.item[state] == item && !states.replaceable[state]
                && !states.twoPart[state] && blocks.isCuttable(state, banned);
            case REMOVE -> blocks.isCuttable(state, banned);
            case SET -> states.replaceable[state]
                || (states.item[state] != item && !states.twoPart[state] && blocks.isCuttable(state, banned));
        };
    }

    /** L'action enlève-t-elle un bloc de cette case, en rendant ses objets ? Une case libre qu'elle remplit n'en a pas. */
    private boolean takesDown(Action action, char before) {
        return switch (action) {
            case PLACE -> false;
            case REPLACE, REMOVE -> true;
            case SET -> !states.replaceable[before];
        };
    }

    /** Numéro des cases où l'action enlève un bloc. */
    private int[] takenDown(Action action, Positions cells) {
        return IntStream.range(0, cells.size).filter(i -> takesDown(action, cells.state[i])).toArray();
    }

    /** Ni bloc protégé par un autre plugin, ni bloc qui garde quelque chose. */
    private boolean isUntouched(World world, Action action, char state, int x, int y, int z) {
        return !config.isProtected(world, x, y, z)
            && (action == Action.PLACE || !states.tile[state] || !WorldEditManager.holdsSomething(world, x, y, z));
    }

    /** Objet d'un bloc, donné comme bloc (torche murale) ou comme objet (torche). */
    private Material itemOf(Material block) {
        Material item = states.itemOf(block);
        return item != null ? item : block.isItem() ? block : null;
    }

    // ------------------------------------------------------------------------------------------------------------
    // Cases d'une zone
    // ------------------------------------------------------------------------------------------------------------

    @Override
    public long[] cells(Player player, Action action, World world, int x0, int y0, int z0, int x1, int y1, int z1,
                        Material material, int cap) {
        requireMainThread();
        Island island = islands.getIsland(player);
        if (cap <= 0 || island == null || !islands.isIslandsWorld(world)) {
            return NO_CELLS;
        }
        // La zone ramenée dans l'île et dans les hauteurs du monde
        Area area = Area.of(island);
        int minX = Math.max(Math.min(x0, x1), area.minX);
        int maxX = Math.min(Math.max(x0, x1), area.maxX);
        int minY = Math.max(Math.min(y0, y1), world.getMinHeight());
        int maxY = Math.min(Math.max(y0, y1), world.getMaxHeight() - 1);
        int minZ = Math.max(Math.min(z0, z1), area.minZ);
        int maxZ = Math.min(Math.max(z0, z1), area.maxZ);
        if (minX > maxX || minY > maxY || minZ > maxZ) {
            return NO_CELLS;
        }
        int stepX = x0 <= x1 ? 1 : -1;
        int stepY = y0 <= y1 ? 1 : -1;
        int stepZ = z0 <= z1 ? 1 : -1;

        Set<Material> banned = config.getBannedCut();
        Material item = action == Action.REPLACE || action == Action.SET ? itemOf(material) : null;
        long volume = (long) (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
        if (volume == 1) {
            // Un seul bloc, demandé pour chaque bloc visé : pas la peine de lire toute sa section
            boolean changes = world.isChunkLoaded(minX >> 4, minZ >> 4)
                && changes(world, action, BukkitAdapter.adapt(world.getBlockData(minX, minY, minZ)).getOrdinalChar(), minX, minY, minZ, item, banned);
            return changes && cap > 0 ? new long[] {ZoneEditor.pack(minX, minY, minZ)} : NO_CELLS;
        }
        SectionReader reader = SectionReader.ofLoaded(BukkitAdapter.adapt(world), world);
        long[] found = new long[(int) Math.min(cap, volume)];
        int count = 0;
        for (int y = stepY > 0 ? minY : maxY; y >= minY && y <= maxY; y += stepY) {
            for (int z = stepZ > 0 ? minZ : maxZ; z >= minZ && z <= maxZ; z += stepZ) {
                for (int x = stepX > 0 ? minX : maxX; x >= minX && x <= maxX; x += stepX) {
                    if (changes(world, action, reader.state(x, y, z), x, y, z, item, banned)) {
                        found[count++] = ZoneEditor.pack(x, y, z);
                        if (count == found.length) {
                            return found;
                        }
                    }
                }
            }
        }
        return Arrays.copyOf(found, count);
    }

    private boolean changes(World world, Action action, char state, int x, int y, int z, Material item, Set<Material> banned) {
        return matches(action, state, item, banned) && isUntouched(world, action, state, x, y, z);
    }

    // ------------------------------------------------------------------------------------------------------------
    // Faire une action
    // ------------------------------------------------------------------------------------------------------------

    @Override
    public Result apply(Player player, Action action, World world, long[] cells, BlockData block, Material old) {
        requireMainThread();
        Island island = islands.getIsland(player);
        Component refusal = refusal(player, world, island);
        BlockState placed = null;
        Material item = null;
        if (refusal == null && action != Action.REMOVE) {
            Material type = block.getMaterial();
            String key = placeRefusal(type);
            if (key == null) {
                placed = BlockStates.placed(BukkitAdapter.adapt(block));
                if (placed == null) {
                    key = "invalid-block";
                }
            }
            if (action == Action.SET) {
                item = type;
            }
            if (key == null && action == Action.REPLACE) {
                item = itemOf(old);
                if (item == type) {
                    key = "replace-same-block";
                }
            }
            if (key != null) {
                refusal = Message.chat(config, key).block("type", type).text();
            }
        }
        if (refusal != null) {
            return refused(action, refusal);
        }

        Job job = new Job(player, null, island, config.getPlayerGroup(player), BukkitAdapter.adapt(world));
        blocks.lock(job);
        try {
            return change(job, action, cells, placed, item);
        } catch (RuntimeException e) {
            return failed(job, action, e);
        } finally {
            blocks.unlock(job);
        }
    }

    /**
     * Relecture, calcul de ce que le joueur peut faire, objets pris, blocs changés, contrôle, objets rendus.
     *
     * @param placed état à poser, null pour enlever
     * @param item   objet du bloc à remplacer (REPLACE) ou à poser (SET), null pour les autres actions
     */
    private Result change(Job job, Action action, long[] cells, BlockState placed, Material item) {
        Player player = job.player;
        BitSet withNext = new BitSet();
        Positions targets = select(job, action, cells, item, withNext);
        ItemStack template = placed == null ? null : new ItemStack(states.material[placed.getOrdinalChar()]);
        int perBlock = placed == null ? 0 : states.cutItems[placed.getOrdinalChar()];

        ZonePlan plan = plan(job, action, targets, withNext, template, perBlock);
        int amount = plan.count();
        Stop stop = plan.stop();
        if (amount > 0 && template != null) {
            int taken = blocks.takeItems(player, template, amount * perBlock).total();
            if (taken < amount * perBlock) {
                // Pages d'inventaire occupées entre-temps : seuls les objets vraiment pris sont posés
                amount = taken / perBlock;
                stop = Stop.BLOCKS;
                give(player, template, taken - amount * perBlock);
            }
        }
        if (amount == 0) {
            return nothing(action, stop);
        }

        // État à mettre à la place de chaque état d'avant
        Map<Character, Character> after = new HashMap<>();
        for (int i = 0; i < amount; i++) {
            after.computeIfAbsent(targets.state[i], before -> after(action, placed, before));
        }
        Material type = placed == null ? Material.AIR : template.getType();
        Throwable error = DirectEdit.setBlocks(job.world, player, targets, amount, i -> BlockTypesCache.states[after.get(targets.state[i])]);
        Positions done = WorldEditManager.changed(job.world, targets, amount, state -> states.material[state] == type);
        int missed = amount - done.size;
        if (missed > 0 && template != null) {
            give(player, template, missed * perBlock);
        }
        if (missed > 0 || error != null) {
            stop = Stop.ERROR;
            plugin.getLogger().log(Level.SEVERE, "Erreur WorldEdit pendant une action au BuildStick de " + player.getName()
                + " (" + done.size + "/" + amount + " blocs changés, le reste lui est rendu)", error);
        }
        if (done.size == 0) {
            return nothing(action, stop);
        }

        // Les blocs que l'action a enlevés rendent leurs objets
        BitSet lost = new BitSet();
        Map<Material, List<ItemStack>> returned = new EnumMap<>(Material.class);
        Map<ItemStack, Integer> drops = Map.of();
        int[] old = takenDown(action, done);
        if (old.length > 0) {
            for (int i : old) {
                returned.computeIfAbsent(states.material[done.state[i]], blocks::dropsOf);
            }
            BitSet others = new BitSet();
            drops = blocks.takeDown(job, done.only(old), others);
            others.stream().forEach(i -> lost.set(old[i]));
            blocks.giveItemsToPlayer(player, drops);
        }
        // Blocs et objets sont justes : une panne d'ici à la fin n'enlèverait rien au joueur
        if (placed != null) {
            appeared(job, done.withStates(after::get));
        }
        int replaced = placed == null ? 0 : old.length;
        Done record = new Done(action, job.island, done, action == Action.REPLACE ? item : null, template, after, perBlock, returned, lost);
        remember(job, record);
        plugin.getLogManager().logZone(player, record, replaced, WorldEditManager.describe(drops));
        return new Result(action, done.size, replaced, done.keys(), stop, null);
    }

    /** État à mettre à la place de {@code before} : rien, le bloc posé, ou le bloc posé tourné comme celui qu'il remplace. */
    private char after(Action action, BlockState placed, char before) {
        BlockState old = BlockTypesCache.states[before];
        return (switch (action) {
            case PLACE -> placed;
            case REPLACE -> states.placedOver(placed, old);
            case REMOVE -> BlockTypes.AIR.getDefaultState();
            case SET -> BlockStates.sameFamily(states.material[placed.getOrdinalChar()], states.material[before])
                ? states.placedOver(placed, old) : placed;
        }).getOrdinalChar();
    }

    /**
     * Les cases données qui peuvent changer, dans leur ordre, chacune une seule fois : une case donnée deux fois rendrait
     * deux fois ses objets. S'arrête un peu après la limite du groupe.
     *
     * @param item     voir {@link #matches}
     * @param withNext reçoit le numéro des moitiés (porte, lit, grande plante) dont l'autre suit
     */
    private Positions select(Job job, Action action, long[] cells, Material item, BitSet withNext) {
        Area area = Area.of(job.island);
        SectionReader reader = SectionReader.ofLoaded(job.world, job.bukkitWorld);
        Set<Material> banned = config.getBannedCut();
        int limit = job.group.limit();
        Set<Long> seen = HashSet.newHashSet(Math.min(cells.length, limit));
        Positions targets = new Positions(Math.min(cells.length, limit));
        for (long cell : cells) {
            if (targets.size > limit) {
                break;
            }
            int x = ZoneEditor.x(cell);
            int y = ZoneEditor.y(cell);
            int z = ZoneEditor.z(cell);
            char state = reader.state(x, y, z);
            if (!area.contains(x, z) || !matches(action, state, item, banned) || !seen.add(cell)
                || !isUntouched(job.bukkitWorld, action, state, x, y, z)) {
                continue;
            }
            targets.add(x, y, z, state);
            if (!states.twoPart[state]) {
                continue;
            }
            // Comme quand on casse à la main : l'autre moitié part avec, même hors de la zone
            int px = x + states.partnerDx[state];
            int py = y + states.partnerDy[state];
            int pz = z + states.partnerDz[state];
            char other = reader.state(px, py, pz);
            if (area.contains(px, pz) && states.twins(state, other) && !config.isProtected(job.bukkitWorld, px, py, pz)
                && seen.add(ZoneEditor.pack(px, py, pz))) {
                withNext.set(targets.size - 1);
                targets.add(px, py, pz, other);
            }
        }
        return targets;
    }

    /** Combien de ces blocs le joueur peut changer avec sa limite, ses objets et sa place. */
    private ZonePlan plan(Job job, Action action, Positions targets, BitSet withNext, ItemStack template, int perBlock) {
        Player player = job.player;
        List<ItemStack> kinds = new ArrayList<>();
        Map<Character, ZonePlan.Drop[]> drops = new HashMap<>();
        for (int i : takenDown(action, targets)) {
            drops.computeIfAbsent(targets.state[i], state -> dropsOf(state, kinds));
        }
        ZonePlan.Room room = ZonePlan.Room.NONE;
        if (!kinds.isEmpty()) {
            int empty = blocks.pages.emptySlots(player);
            int[] stack = kinds.stream().mapToInt(ItemStack::getMaxStackSize).toArray();
            // Plusieurs objets : seules les piles entamées de l'inventaire porté sont sûres d'être remplies avant qu'une case
            // vide serve. Un seul : celles des autres pages finissent toujours par servir aussi.
            int[] partial = kinds.size() == 1
                ? new int[]{Math.max(0, blocks.pages.freeSpace(player, kinds.getFirst()) - empty * stack[0])}
                : kinds.stream().mapToInt(kind -> PagesHook.partialSpace(player, kind)).toArray();
            room = new ZonePlan.Room(empty, partial, stack);
        }
        ZonePlan.Supply supply = template == null ? ZonePlan.Supply.NONE : new ZonePlan.Supply(perBlock,
            blocks.countItems(player, template), PagesHook.wornPiles(player, template), template.getMaxStackSize(), kinds.indexOf(template));
        ZonePlan.Drop[] nothing = {};
        return ZonePlan.of(targets.size, withNext, job.group.limit(), supply,
            i -> drops.getOrDefault(targets.state[i], nothing), room);
    }

    /** Objets rendus par un bloc de cet état ; une sorte pas encore vue s'ajoute à {@code kinds}. */
    private ZonePlan.Drop[] dropsOf(char state, List<ItemStack> kinds) {
        int units = states.cutItems[state];
        if (units == 0) {
            return new ZonePlan.Drop[0];
        }
        return blocks.dropsOf(states.material[state]).stream().map(drop -> {
            ItemStack kind = drop.asOne();
            if (!kinds.contains(kind)) {
                kinds.add(kind);
            }
            return new ZonePlan.Drop(kinds.indexOf(kind), drop.getAmount() * units);
        }).toArray(ZonePlan.Drop[]::new);
    }

    // ------------------------------------------------------------------------------------------------------------
    // Défaire
    // ------------------------------------------------------------------------------------------------------------

    /** Retient l'action qui vient d'être faite, à la place de la précédente du joueur, le temps réglé dans la config. */
    private void remember(Job job, Done done) {
        int seconds = config.getUndoTime();
        if (seconds <= 0) {
            return;
        }
        int id = undoable.record(job.playerId, job.bukkitWorld.getUID(), done.cells().keys(), done).id;
        // Seulement le numéro : la tâche ne garde pas en mémoire une action déjà défaite ou remplacée
        UUID playerId = job.playerId;
        Bukkit.getScheduler().runTaskLater(plugin, () -> undoable.forget(playerId, id), seconds * 20L);
    }

    @Override
    public boolean canUndo(Player player) {
        return undoable.find(player.getUniqueId(), 0) != null;
    }

    @Override
    public Result undo(Player player) {
        requireMainThread();
        UndoLedger.Pose<Done> pose = undoable.find(player.getUniqueId(), 0);
        if (pose == null) {
            return refused(Action.PLACE, text("undo-none"));
        }
        Done done = pose.data;
        Island island = islands.getIsland(player);
        World world = Bukkit.getWorld(pose.world);
        Component refusal = refusal(player, world, island);
        if (refusal == null && !island.getUniqueId().equals(done.island().getUniqueId())) {
            refusal = text("no-island");
        }
        // Lire un chunk absent figerait le serveur le temps de le charger
        if (refusal == null && !isLoaded(world, done.cells())) {
            refusal = text("undo-too-far");
        }
        if (refusal != null) {
            return refused(done.action(), refusal);
        }

        Job job = new Job(player, null, island, config.getPlayerGroup(player), BukkitAdapter.adapt(world));
        blocks.lock(job);
        try {
            return undo(job, pose);
        } catch (RuntimeException e) {
            return failed(job, done.action(), e);
        } finally {
            blocks.unlock(job);
        }
    }

    /** Relecture, objets repris, blocs remis comme avant, contrôle, objets rendus. */
    private Result undo(Job job, UndoLedger.Pose<Done> pose) {
        Player player = job.player;
        Done done = pose.data;
        Positions cells = done.cells();
        List<int[]> groups = intact(job, done, undoable.still(pose));

        // Ce que le joueur a encore des objets rendus par les blocs à remettre
        Map<ItemStack, Integer> owed = new LinkedHashMap<>();
        for (int[] group : groups) {
            forEachReturned(done, group, (item, amount) -> owed.merge(item, amount, Integer::sum));
        }
        Map<ItemStack, Integer> purse = new HashMap<>();
        owed.forEach((item, amount) -> purse.put(item, Math.min(amount, blocks.countItems(player, item))));
        Positions targets = affordable(done, groups, purse);
        if (targets.size == 0 && !groups.isEmpty()) {
            // Pas un seul bloc à remettre avec ce qu'il a : rien n'est perdu, il peut aller chercher ses objets
            return nothing(done.action(), Stop.BLOCKS);
        }

        // À partir d'ici l'action est prise : elle ne se défera pas une seconde fois
        if (undoable.claim(pose) == null) {
            return refused(done.action(), text("undo-none"));
        }
        if (groups.isEmpty()) {
            return nothing(done.action(), Stop.NONE);
        }
        Map<ItemStack, Integer> taken = new HashMap<>();
        owed.forEach((item, amount) -> taken.put(item, blocks.takeItems(player, item, Math.min(amount, blocks.countItems(player, item))).total()));
        Map<ItemStack, Integer> change = new HashMap<>(taken);
        targets = affordable(done, groups, change);
        int all = groups.stream().mapToInt(group -> group.length).sum();
        Stop stop = targets.size < all ? Stop.BLOCKS : Stop.NONE;

        Positions wanted = targets;
        Throwable error = DirectEdit.setBlocks(job.world, player, wanted, wanted.size, i -> BlockTypesCache.states[wanted.state[i]]);
        SectionReader reader = SectionReader.ofLoaded(job.world, job.bukkitWorld);
        Positions back = new Positions(wanted.size);
        for (int i = 0; i < wanted.size; i++) {
            char state = wanted.state[i];
            if (states.material[reader.state(wanted.x[i], wanted.y[i], wanted.z[i])] == states.material[state]) {
                back.add(wanted.x[i], wanted.y[i], wanted.z[i], state);
            } else {
                // Pas remis : ses objets reviennent au joueur
                forEachReturned(done, state, (item, amount) -> change.merge(item, amount, Integer::sum));
            }
        }
        if (back.size < wanted.size || error != null) {
            stop = Stop.ERROR;
            plugin.getLogger().log(Level.SEVERE, "Erreur WorldEdit en défaisant une action au BuildStick de " + player.getName()
                + " (" + back.size + "/" + wanted.size + " blocs remis comme avant, le reste lui est rendu)", error);
        }
        change.values().removeIf(amount -> amount <= 0);
        change.forEach((item, amount) -> taken.merge(item, -amount, Integer::sum));
        taken.values().removeIf(amount -> amount <= 0);

        // Les blocs que l'action avait posés s'en vont, comme avec le bouton [Défaire]
        Map<ItemStack, Integer> given = done.template() == null || back.size == 0 ? Map.of() : pickUp(job, done, back);
        blocks.giveItemsToPlayer(player, change);
        blocks.giveItemsToPlayer(player, given);
        if (back.size == 0) {
            return nothing(done.action(), stop);
        }
        blocks.disown(job.bukkitWorld, back);
        int[] old = takenDown(done.action(), back);
        if (old.length > 0) {
            appeared(job, back.only(old));
        }
        plugin.getLogManager().logZoneUndo(player, done, back.size, WorldEditManager.describe(taken), WorldEditManager.describe(given));
        return new Result(done.action(), back.size, done.template() == null ? 0 : old.length, back.keys(), stop, null);
    }

    /**
     * Les cases restées comme l'action les a laissées, par groupes à remettre ensemble : une case, ou les deux moitiés d'une
     * porte. Encore libres si l'action les avait vidées, sinon le bloc posé là, dans son sens, ni doublé, ni entamé, ni rempli ;
     * raccordé ou non à ses voisins ({@link BlockStates#sameAsPlaced}).
     *
     * @param still numéro des cases que rien n'a touchées depuis
     */
    private List<int[]> intact(Job job, Done done, int[] still) {
        Positions cells = done.cells();
        Area area = Area.of(job.island);
        SectionReader reader = SectionReader.ofLoaded(job.world, job.bukkitWorld);
        Map<Integer, Boolean> asPlaced = new HashMap<>();
        BitSet intact = new BitSet(cells.size);
        for (int i : still) {
            int x = cells.x[i], y = cells.y[i], z = cells.z[i];
            char now = reader.state(x, y, z);
            char placed = done.placed().get(cells.state[i]);
            boolean same = done.action() == Action.REMOVE ? states.replaceable[now]
                : asPlaced.computeIfAbsent(now << 16 | placed, pair -> states.sameAsPlaced(now, placed))
                    && !(states.tile[now] && WorldEditManager.wasUsed(job.bukkitWorld, x, y, z));
            if (same && !done.lost().get(i) && area.contains(x, z) && isUntouched(job.bukkitWorld, Action.REMOVE, now, x, y, z)) {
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
    private boolean isPair(Positions cells, int i) {
        char state = cells.state[i];
        return states.twins(state, cells.state[i + 1])
            && cells.x[i + 1] == cells.x[i] + states.partnerDx[state]
            && cells.y[i + 1] == cells.y[i] + states.partnerDy[state]
            && cells.z[i + 1] == cells.z[i] + states.partnerDz[state];
    }

    /**
     * Les cases que ces objets permettent de remettre, dans l'ordre, avec leur état d'avant. {@code purse} garde ce qui n'a
     * pas servi.
     */
    private Positions affordable(Done done, List<int[]> groups, Map<ItemStack, Integer> purse) {
        Positions cells = done.cells();
        Positions targets = new Positions(cells.size);
        for (int[] group : groups) {
            boolean[] enough = {true};
            forEachReturned(done, group, (item, amount) -> enough[0] &= purse.getOrDefault(item, 0) >= amount);
            if (!enough[0]) {
                continue;
            }
            forEachReturned(done, group, (item, amount) -> purse.merge(item, -amount, Integer::sum));
            for (int i : group) {
                targets.add(cells.x[i], cells.y[i], cells.z[i], cells.state[i]);
            }
        }
        return targets;
    }

    /** Objets que l'action avait rendus pour ce groupe de blocs. Une porte en rend un pour ses deux moitiés. */
    private void forEachReturned(Done done, int[] group, BiConsumer<ItemStack, Integer> visitor) {
        for (int i : group) {
            forEachReturned(done, done.cells().state[i], visitor);
        }
    }

    private void forEachReturned(Done done, char state, BiConsumer<ItemStack, Integer> visitor) {
        int units = states.cutItems[state];
        if (units == 0) {
            return;
        }
        for (ItemStack item : done.returned().getOrDefault(states.material[state], List.of())) {
            visitor.accept(item.asOne(), item.getAmount() * units);
        }
    }

    /** Les blocs posés par l'action viennent de laisser ces cases : sortis du compte de l'île. Rend leurs objets, sans les donner. */
    private Map<ItemStack, Integer> pickUp(Job job, Done done, Positions back) {
        Positions left = back.withStates(done.placed()::get);
        // Un plugin qui garde des données sur un de ces blocs peut remplacer l'objet rendu pour lui
        PlayerCutBlocksEvent event = PlayerCutBlocksEvent.hasListeners() ? blocks.cutEvent(job, left) : null;
        Map<ItemStack, Integer> items = new LinkedHashMap<>();
        int amount = 0;
        for (int i = 0; i < left.size; i++) {
            amount += states.islandAmount[left.state[i]];
            List<ItemStack> others = event == null ? null : event.getDrops(i);
            if (others == null) {
                items.merge(done.template(), done.perBlock(), Integer::sum);
            } else {
                WorldEditManager.addItems(items, others);
            }
        }
        count(job, done.template().getType(), -amount);
        return items;
    }

    private static boolean isLoaded(World world, Positions cells) {
        for (int i = 0; i < cells.size; i++) {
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
     * Des blocs viennent d'apparaître, chacun dans l'état donné : ils entrent dans le compte de l'île (niveau et valeur) et
     * sont annoncés aux autres plugins si la config le demande, comme après un /place.
     */
    private void appeared(Job job, Positions blocksNow) {
        Map<Material, Integer> amounts = new EnumMap<>(Material.class);
        for (int i = 0; i < blocksNow.size; i++) {
            amounts.merge(states.material[blocksNow.state[i]], (int) states.islandAmount[blocksNow.state[i]], Integer::sum);
        }
        amounts.forEach((material, amount) -> count(job, material, amount));
        blocks.disown(job.bukkitWorld, blocksNow);
        WorldEditManager.markChunksDirty(job.island, job.bukkitWorld, blocksNow);
        if (config.isAnnouncePlaced() && PlayerPlaceBlocksEvent.hasListeners()) {
            Bukkit.getPluginManager().callEvent(new PlayerPlaceBlocksEvent(job.player, job.bukkitWorld,
                blocksNow.placed(i -> states.material[blocksNow.state[i]])));
        }
    }

    /** Ajoute ces blocs au compte de l'île, ou les en retire si le nombre est négatif. */
    private void count(Job job, Material material, int amount) {
        Key key = SuperiorSkyblockAPI.getKeys().getKey(material, (short) 0);
        if (key == null) {
            return;
        }
        try {
            if (amount > 0) {
                job.island.handleBlockPlace(key, amount);
            } else {
                job.island.handleBlockBreak(key, -amount);
            }
        } catch (RuntimeException e) {
            plugin.getLogger().log(Level.SEVERE, "Le compte de l'île n'a pas suivi : " + amount + " " + material, e);
        }
    }

    private void give(Player player, ItemStack item, int amount) {
        if (amount > 0) {
            blocks.giveItemsToPlayer(player, Map.of(item, amount));
        }
    }

    private Component text(String key) {
        return Message.chat(config, key).text();
    }

    private static Result nothing(Action action, Stop stop) {
        return new Result(action, 0, 0, NO_CELLS, stop, null);
    }

    private static Result refused(Action action, Component refusal) {
        return new Result(action, 0, 0, NO_CELLS, Stop.REFUSED, refusal);
    }

    /** Panne imprévue au milieu d'une action : l'état exact est inconnu, tout est journalisé pour une vérification à la main. */
    private Result failed(Job job, Action action, RuntimeException e) {
        plugin.getLogger().log(Level.SEVERE, "Action au BuildStick (" + action + ") de " + job.player.getName() + " interrompue dans "
            + job.bukkitWorld.getName() + ". À vérifier et rendre à la main si besoin.", e);
        return nothing(action, Stop.ERROR);
    }

    /**
     * Toute la sûreté d'une action vient de ce que rien d'autre ne bouge pendant elle : ni bloc, ni inventaire. Ce n'est vrai
     * que sur le thread principal, hors des threads des mondes, où {@code Bukkit.isPrimaryThread()} répond pourtant vrai.
     */
    private static void requireMainThread() {
        if (!Fawe.isMainThread()) {
            throw new IllegalStateException("ZoneEditor s'appelle depuis une tâche du planificateur, sur le fil principal du serveur");
        }
    }
}

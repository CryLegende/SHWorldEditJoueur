package org.Cry_Legende.sHWorldEditJoueur.managers;

import com.bgsoftware.superiorskyblock.api.SuperiorSkyblockAPI;
import com.bgsoftware.superiorskyblock.api.island.Island;
import com.bgsoftware.superiorskyblock.api.island.IslandBlockFlags;
import com.bgsoftware.superiorskyblock.api.island.SortingType;
import com.bgsoftware.superiorskyblock.api.key.Key;
import org.Cry_Legende.sHWorldEditJoueur.SHWorldEditJoueur;
import org.Cry_Legende.sHWorldEditJoueur.api.PlayerCutBlocksEvent;
import org.Cry_Legende.sHWorldEditJoueur.utils.Kind;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Banner;
import org.bukkit.block.BlockState;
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
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.TrapDoor;
import org.bukkit.entity.Player;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.stream.Collectors;

/** Ce qu'on a le droit de faire de chaque bloc, ce qu'il garde, ce qu'il rend, et le compte de l'île. */
final class Blocks {

    private final SHWorldEditJoueur plugin;

    Blocks(SHWorldEditJoueur plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ permis ou non

    /** Pourquoi cet objet ne peut pas être posé (clé de message), ou null s'il peut l'être. */
    String placeRefusal(ItemStack item) {
        return refusal(item, false);
    }

    /** Pareil pour un bloc copié : ses deux moitiés viennent ensemble, une porte ou une grande fleur tient. */
    String copyRefusal(ItemStack item) {
        return refusal(item, true);
    }

    private String refusal(ItemStack item, boolean halves) {
        Material type = item.getType();
        if (!type.isBlock() || type.isAir()) {
            return "invalid-block";
        }
        if (plugin.getConfigManager().getBannedPlace().contains(type)) {
            return "banned-block-place";
        }
        BlockData data = type.createBlockData();
        // Le blé récolté porte le nom de sa culture, mais ce sont les graines qui la posent
        if (data.getPlacementMaterial() != type) {
            return "invalid-block";
        }
        // Porte, lit, grande fleur : une moitié seule ne tiendrait pas
        if (data instanceof Bed || !halves && data instanceof Bisected && !(data instanceof Stairs) && !(data instanceof TrapDoor)) {
            return "invalid-block";
        }
        // Seuls les blocs ordinaires : un objet nommé, enchanté, rempli (boîte de shulker) ou marqué par un plugin (générateur...) serait retiré de
        // l'inventaire et remplacé par un bloc ordinaire
        return item.isSimilar(new ItemStack(type)) ? null : "plain-blocks-only";
    }

    /** Bloc qu'on a le droit d'enlever : ni air, ni incassable en survie, ni interdit par banned-blocks.cut. Tout fil. */
    static boolean removable(Kind block, Set<Material> banned) {
        // Interdiction par bloc ou par l'objet qui le pose : KELP couvre KELP_PLANT, PLAYER_HEAD PLAYER_WALL_HEAD
        return !block.neverCut && !banned.contains(block.material) && (block.item == null || !banned.contains(block.item));
    }

    /**
     * Le bloc garde quelque chose que l'enlever ferait disparaître (contenu d'un conteneur, livre d'un pupitre, disque, abeilles, motifs d'une bannière,
     * tessons d'un pot décoré, profil d'une tête, nourriture d'un feu de camp, créature d'un spawner). Il reste en place. Fil principal.
     */
    static boolean holdsSomething(World world, int x, int y, int z) {
        BlockState state = world.getBlockAt(x, y, z).getState(false);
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
                if (item != null && !item.getType().isAir()) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Four ou alambic qui a servi, même vidé (combustible allumé, expérience des cuissons en attente). Fil principal. */
    static boolean wasUsed(World world, int x, int y, int z) {
        BlockState state = world.getBlockAt(x, y, z).getState(false);
        if (state instanceof Furnace furnace) {
            return furnace.getBurnTime() > 0 || furnace.getCookTime() > 0 || !furnace.getRecipesUsed().isEmpty();
        }
        return state instanceof BrewingStand stand && (stand.getFuelLevel() > 0 || stand.getBrewingTime() > 0);
    }

    // ------------------------------------------------------------------ ce qu'il rend

    /** Objets rendus pour un bloc enlevé : replace-give de la config, sinon l'objet qui pose le bloc. Un pot de fleur garni rend le pot et la plante. */
    List<ItemStack> dropsOf(Material material) {
        ItemStack custom = plugin.getConfigManager().getCustomDrop(material);
        if (custom != null) {
            return custom.getType().isAir() ? List.of() : List.of(custom.clone());
        }
        String name = material.name();
        if (name.startsWith("POTTED_")) {
            List<ItemStack> drops = new ArrayList<>(2);
            drops.add(new ItemStack(Material.FLOWER_POT));
            String plant = name.substring("POTTED_".length()).replace("FLOWERING_AZALEA_BUSH", "FLOWERING_AZALEA").replace("AZALEA_BUSH", "AZALEA");
            Material plantMaterial = Material.matchMaterial(plant);
            if (plantMaterial != null && plantMaterial.isItem()) {
                drops.add(new ItemStack(plantMaterial));
            }
            return drops;
        }
        // Le bloc lui-même, sinon l'objet qui le pose (torche murale : torche, carottes : carotte...). Eau, lave : rien
        Material item = Kind.itemOf(material);
        return item == null ? List.of() : List.of(new ItemStack(item));
    }

    /** Ajoute des piles à un compte d'objets. */
    static void addItems(Map<ItemStack, Integer> items, List<ItemStack> stacks) {
        for (ItemStack stack : stacks) {
            items.merge(stack.asOne(), stack.getAmount(), Integer::sum);
        }
    }

    /** Des objets, pour le journal : « 320 COBBLESTONE, 2 DIRT ». */
    static String describe(Map<ItemStack, Integer> items) {
        Map<Material, Integer> logged = new EnumMap<>(Material.class);
        items.forEach((item, amount) -> logged.merge(item.getType(), amount, Integer::sum));
        return logged.entrySet().stream().map(entry -> entry.getValue() + " " + entry.getKey()).collect(Collectors.joining(", "));
    }

    /** Annonce les blocs retirés : un plugin qui garde des données sur l'un d'eux peut remplacer ses objets. Null : personne n'écoute. */
    PlayerCutBlocksEvent announceCut(Player player, World world, Positions cut) {
        if (!PlayerCutBlocksEvent.hasListeners()) {
            return null;
        }
        List<PlayerCutBlocksEvent.CutBlock> blocks = new ArrayList<>(cut.size);
        for (int i = 0; i < cut.size; i++) {
            blocks.add(new PlayerCutBlocksEvent.CutBlock(cut.x[i], cut.y[i], cut.z[i], cut.kind[i].material));
        }
        PlayerCutBlocksEvent event = new PlayerCutBlocksEvent(player, world, blocks, false);
        Bukkit.getPluginManager().callEvent(event);
        return event;
    }

    // ------------------------------------------------------------------ le compte de l'île

    /**
     * Ce que les blocs changés pendant un tick font au compte d'une île (niveau, valeur) : il est tenu à jour d'un seul coup, SuperiorSkyblock2 l'enregistre à
     * chaque appel. Un seul par île : il ne descend jamais sous zéro, et ce qu'un joueur pose peut être enlevé par un autre dans le même tick.
     */
    final class Tally {
        private static final int FLAGS = IslandBlockFlags.SAVE_BLOCK_COUNTS | IslandBlockFlags.UPDATE_LAST_TIME_STATUS;

        private final Island island;
        private final Map<Material, Integer> amounts = new EnumMap<>(Material.class);

        Tally(Island island) {
            this.island = island;
        }

        /** Ce que l'île gagne et perd, déjà compté. */
        void add(Map<Material, Integer> counts) {
            counts.forEach((material, amount) -> amounts.merge(material, amount, Integer::sum));
        }

        /** Ces blocs viennent d'apparaître sur l'île ({@code sign} 1), ou de la quitter (-1). */
        void add(Positions blocks, int sign) {
            Kind last = null;
            int same = 0;
            for (int i = 0; i <= blocks.size; i++) {
                Kind kind = i < blocks.size ? blocks.kind[i] : null;
                if (kind != last && last != null) {
                    amounts.merge(last.material, sign * same * last.islandAmount, Integer::sum);
                    same = 0;
                }
                last = kind;
                same++;
            }
        }

        /**
         * Le compte de l'île suit tout de suite : un bloc cassé avant d'être compté y resterait, et un recalcul qui passerait avant un retrait l'ôterait deux
         * fois. Rend ce qui peut attendre, null s'il n'y a rien : l'enregistrement, plusieurs kilo-octets pour une grande île. Tout fil.
         */
        Runnable settle() {
            Map<Key, Integer> gone = new HashMap<>(), come = new HashMap<>();
            amounts.forEach((material, amount) -> {
                Key key = amount == 0 ? null : SuperiorSkyblockAPI.getKeys().getKey(material, (short) 0);
                if (key != null) {
                    (amount > 0 ? come : gone).put(key, Math.abs(amount));
                }
            });
            if (gone.isEmpty() && come.isEmpty()) {
                return null;
            }
            try {
                island.handleBlocksBreak(gone, 0);
                island.handleBlocksPlace(come, 0);
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.SEVERE, "Le compte de l'île n'a pas suivi : " + amounts, e);
                return null;
            }
            return () -> {
                // Par groupe, il oublie de dire que le classement a pu changer
                for (String order : List.of("LEVEL", "WORTH")) {
                    SuperiorSkyblockAPI.getGrid().getIslandsContainer().notifyChange(SortingType.getByName(order), island);
                }
                // il n'enregistre qu'avec un changement : de l'air, qu'il ne compte pas
                island.handleBlocksBreak(Map.of(SuperiorSkyblockAPI.getKeys().getKey(Material.AIR, (short) 0), 1), FLAGS);
            };
        }
    }

    /**
     * Le calcul du niveau (/is level) ne lit que les chunks que SuperiorSkyblock2 sait occupés : des blocs posés dans un chunk encore vide doivent l'y
     * ajouter, sinon le prochain calcul les ignore.
     */
    static void markChunksDirty(Island island, World world, long[] chunks) {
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

    /** Un compte d'objets vide, qui garde l'ordre où ils arrivent. */
    static Map<ItemStack, Integer> items() {
        return new LinkedHashMap<>();
    }
}

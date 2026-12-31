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
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Bed;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.TrapDoor;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.stream.Collectors;

/** Ce qu'on a le droit de faire de chaque bloc, ce qu'il coûte, ce qu'il rend, et le compte de l'île. Ce qu'il garde : {@link Contents}. */
final class Blocks {

    private final SHWorldEditJoueur plugin;

    Blocks(SHWorldEditJoueur plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ permis ou non

    /** Pourquoi cet objet ne peut pas être posé (clé de message), ou null s'il peut l'être. */
    String placeRefusal(ItemStack item) {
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
        if (data instanceof Bed || data instanceof Bisected && !(data instanceof Stairs) && !(data instanceof TrapDoor)) {
            return "invalid-block";
        }
        // Seuls les blocs ordinaires : un objet nommé, enchanté, rempli (boîte de shulker) ou marqué par un plugin (générateur...) serait retiré de
        // l'inventaire et remplacé par un bloc ordinaire
        return item.isSimilar(new ItemStack(type)) ? null : "plain-blocks-only";
    }

    /** Bloc qu'on a le droit d'enlever : ni air, ni incassable en survie, ni interdit par banned-blocks.cut. Tout fil. */
    static boolean removable(Kind block, Set<Material> banned) {
        return !block.neverCut && !isIn(block, banned);
    }

    /** Cette liste nomme ce bloc, ou l'objet qui le pose : KELP couvre KELP_PLANT, PLAYER_HEAD PLAYER_WALL_HEAD. */
    static boolean isIn(Kind block, Set<Material> list) {
        return list.contains(block.material) || block.item != null && list.contains(block.item);
    }

    /**
     * Copié, il se pose ailleurs avec les objets du joueur. Un corps de liane ou un chaudron plein ne se posent pas ainsi, ce qu'un autre plugin retient à sa place
     * non plus. Tout fil.
     */
    boolean copyable(Kind block) {
        Set<Material> never = plugin.getConfigManager().getBannedPlace();
        List<Material> price = paidWith(block);
        return !block.neverCut && !price.isEmpty() && !isIn(block, never) && price.stream().noneMatch(never::contains) && !isIn(block, plugin.getConfigManager().getBannedMove());
    }

    // ------------------------------------------------------------------ ce qu'il coûte et ce qu'il rend

    private static final Map<Material, List<Material>> PRICES = new ConcurrentHashMap<>();

    /** Les objets qui paient ce bloc copié, un de chaque ({@link Kind#cost} fois). Vide : aucun objet ne le pose tel quel. Tout fil. */
    static List<Material> paidWith(Kind block) {
        return PRICES.computeIfAbsent(block.material, m -> {
            // personne n'a en main de la terre labourée ni un chemin
            if (m == Material.FARMLAND || m == Material.DIRT_PATH) {
                return List.of(Material.DIRT);
            }
            Material inside = inside(m);
            if (inside != null) {
                return List.of(Tag.CANDLE_CAKES.isTagged(m) ? Material.CAKE : Material.FLOWER_POT, inside);
            }
            // une graine, une ficelle, de la redstone ; un chaudron ou un seau ne poseraient pas ce qu'il y a dedans
            boolean itself = block.item != null && !block.grown && (block.item.isBlock() ? block.sameName() : !block.item.name().endsWith("_BUCKET"));
            return itself ? List.of(block.item) : List.of();
        });
    }

    /** La plante d'un pot garni, la bougie d'un gâteau à bougie ; null pour les autres blocs. */
    private static Material inside(Material block) {
        String name = Tag.CANDLE_CAKES.isTagged(block) ? block.name().replace("_CAKE", "")
            : block.name().startsWith("POTTED_") ? block.name().substring("POTTED_".length()).replace("AZALEA_BUSH", "AZALEA") : null;
        Material inside = name == null ? null : Material.getMaterial(name);
        return inside != null && inside.isItem() ? inside : null;
    }

    /**
     * Objets rendus pour un bloc enlevé : replace-give de la config, sinon l'objet qui pose le bloc. Un pot de fleur garni rend le pot et la plante, un gâteau à bougie
     * sa bougie, comme à la main.
     */
    List<ItemStack> dropsOf(Material material) {
        ItemStack custom = plugin.getConfigManager().getCustomDrop(material);
        if (custom != null) {
            return custom.getType().isAir() ? List.of() : List.of(custom.clone());
        }
        Material inside = inside(material);
        if (inside != null) {
            return Tag.CANDLE_CAKES.isTagged(material) ? List.of(new ItemStack(inside)) : List.of(new ItemStack(Material.FLOWER_POT), new ItemStack(inside));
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

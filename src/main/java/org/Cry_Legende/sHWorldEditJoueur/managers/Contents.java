package org.Cry_Legende.sHWorldEditJoueur.managers;

import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.Nameable;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Banner;
import org.bukkit.block.BlockState;
import org.bukkit.block.BrewingStand;
import org.bukkit.block.BrushableBlock;
import org.bukkit.block.Campfire;
import org.bukkit.block.CopperGolemStatue;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.block.DecoratedPot;
import org.bukkit.block.EntityBlockStorage;
import org.bukkit.block.Furnace;
import org.bukkit.block.Lockable;
import org.bukkit.block.Sign;
import org.bukkit.block.Skull;
import org.bukkit.block.TileState;
import org.bukkit.block.TrialSpawner;
import org.bukkit.block.Vault;
import org.bukkit.block.sign.Side;
import org.bukkit.block.sign.SignSide;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.loot.Lootable;
import org.bukkit.persistence.PersistentDataContainer;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Ce qu'un bloc garde en plus de son état. Deux sortes : ce qui se voit ou se règle (un texte, des motifs, un visage, un nom, l'objet caché d'un sable suspect), qu'un
 * déplacement emporte avec lui, et ce qui ne doit jamais bouger ni se perdre (des objets, des abeilles, une créature, ce qu'un autre plugin y a écrit). Fil principal.
 */
final class Contents {

    private Contents() {
    }

    /**
     * Des objets, des abeilles, une créature, ce qu'un plugin y a écrit : il reste où il est.
     *
     * @param worthless les données de plugins qui ne valent plus rien une fois le bloc parti ({@code donnees-ignorees} de config.yml)
     */
    static boolean keeps(BlockState state, Set<NamespacedKey> worthless) {
        if (!(state instanceof TileState tile)) {
            return false;
        }
        return tile instanceof InventoryHolder holder && !holder.getInventory().isEmpty()
            || tile instanceof Lockable lockable && lockable.isLocked()
            || tile instanceof Lootable loot && loot.hasLootTable() && !(tile instanceof BrushableBlock)
            || written(tile, worthless)
            || switch (tile) {
                // la créature, et le nombre de spawners empilés par un autre plugin, ne sont pas dans l'objet rendu
                case CreatureSpawner s -> true;
                case TrialSpawner s -> true;
                case Vault v -> true;
                case EntityBlockStorage<?> bees -> bees.getEntityCount() > 0;
                case Campfire fire -> IntStream.range(0, fire.getSize()).anyMatch(i -> is(fire.getItem(i)));
                default -> false;
            };
    }

    /** Un autre plugin y a écrit quelque chose qui compte. */
    private static boolean written(TileState tile, Set<NamespacedKey> worthless) {
        PersistentDataContainer data = tile.getPersistentDataContainer();
        return !data.isEmpty() && !worthless.containsAll(data.getKeys());
    }

    /** L'enlever ferait disparaître quelque chose que l'objet rendu n'a pas. */
    static boolean holds(BlockState state, Set<NamespacedKey> worthless) {
        // l'expérience des cuissons que personne n'a prises sort quand on casse le four à la main
        return keeps(state, worthless) || shows(state) || state instanceof Nameable named && named.customName() != null
            || state instanceof Furnace furnace && !furnace.getRecipesUsed().isEmpty()
            || state instanceof BrushableBlock hidden && (is(hidden.getItem()) || hidden.hasLootTable())
            // le nom du golem de cuivre qu'elle était
            || state instanceof CopperGolemStatue statue && statue.getDrops().stream().anyMatch(drop -> drop.hasData(DataComponentTypes.CUSTOM_NAME));
    }

    /** Four ou alambic qui a servi, même vidé : il a encore du feu ou de la poudre. */
    static boolean used(BlockState state) {
        return state instanceof Furnace furnace && (furnace.getBurnTime() > 0 || furnace.getCookTime() > 0 || !furnace.getRecipesUsed().isEmpty())
            || state instanceof BrewingStand stand && (stand.getFuelLevel() > 0 || stand.getBrewingTime() > 0);
    }

    /** Un bloc neuf ne lui ressemblerait pas : il montre quelque chose, ou un autre plugin en a fait autre chose. */
    static boolean unlike(BlockState state, Set<NamespacedKey> worthless) {
        return shows(state) || state instanceof TileState tile && written(tile, worthless);
    }

    /** Il porte un texte, des motifs, un visage ou des tessons. */
    private static boolean shows(BlockState state) {
        return switch (state) {
            case Sign sign -> Arrays.stream(Side.values()).flatMap(side -> sign.getSide(side).lines().stream()).anyMatch(line -> !PlainTextComponentSerializer.plainText().serialize(line).isBlank());
            case Banner banner -> banner.numberOfPatterns() > 0;
            case Skull skull -> skull.getProfile() != null || skull.getNoteBlockSound() != null || skull.customName() != null;
            case DecoratedPot pot -> pot.getSherds().values().stream().anyMatch(m -> m != Material.BRICK);
            default -> false;
        };
    }

    /** Ce qu'on y voit, pour savoir si quelqu'un l'a changé depuis. */
    static Object look(BlockState state) {
        return switch (state) {
            case Sign sign -> List.of(sign.isWaxed(), side(sign.getSide(Side.FRONT)), side(sign.getSide(Side.BACK)));
            case Banner banner -> banner.getPatterns();
            case Skull skull -> Arrays.asList(skull.getProfile(), skull.getNoteBlockSound());
            case DecoratedPot pot -> pot.getSherds();
            case BrushableBlock hidden -> Arrays.asList(hidden.getItem(), hidden.getLootTable());
            // l'expérience que quelqu'un vient de prendre ne part pas une seconde fois ; deux recettes lues à part ne sont jamais égales, leurs noms si
            case Furnace furnace -> furnace.getRecipesUsed().entrySet().stream().collect(Collectors.toMap(used -> used.getKey().getKey(), Map.Entry::getValue));
            default -> "";
        };
    }

    private static Object side(SignSide side) {
        return List.of(side.lines(), side.getColor(), side.isGlowingText());
    }

    private static boolean is(ItemStack item) {
        return item != null && !item.isEmpty();
    }
}

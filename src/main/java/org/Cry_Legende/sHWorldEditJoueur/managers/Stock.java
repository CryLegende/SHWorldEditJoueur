package org.Cry_Legende.sHWorldEditJoueur.managers;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;

/**
 * Ce qu'un joueur porte, lu d'un coup sur le fil principal : de quoi calculer sur un autre ce qu'il peut poser et recevoir. Seules comptent ses piles
 * ordinaires, les blocs qui se posent et les objets rendus le sont toujours.
 *
 * @param types   la sorte de chaque pile, dans l'ordre des cases ; {@code amounts} : combien elle en a
 * @param empty   cases vides
 * @param pages   ce que ses autres pages y ajoutent, null tant qu'on n'a pas eu à les ouvrir
 */
record Stock(Material[] types, int[] amounts, int empty, Pages pages) {

    /**
     * Pages d'inventaire comprises.
     *
     * @param owned   exemplaires de chaque objet demandé, dans le même ordre
     * @param empty   cases vides
     * @param partial ce qui tient encore dans les piles entamées du seul objet rendu, 0 s'il y en a plusieurs
     */
    record Pages(List<ItemStack> asked, int[] owned, int empty, int partial) {
    }

    static Stock of(Player player, Pages pages) {
        ItemStack[] slots = player.getInventory().getStorageContents();
        Material[] types = new Material[slots.length];
        int[] amounts = new int[slots.length];
        int n = 0, empty = 0;
        for (ItemStack slot : slots) {
            if (slot == null || slot.isEmpty()) {
                empty++;
            } else if (isPlain(slot)) {
                types[n] = slot.getType();
                amounts[n++] = slot.getAmount();
            }
        }
        return new Stock(Arrays.copyOf(types, n), Arrays.copyOf(amounts, n), empty, pages);
    }

    /** Un exemplaire ordinaire de chaque sorte d'objet déjà vue. */
    private static final Map<Material, ItemStack> PLAIN = new ConcurrentHashMap<>();

    /** Ni nommé, ni enchanté, ni marqué. {@link ItemStack#hasItemMeta} le dirait aussi, mais en refaisant toute la fiche de l'objet : cinquante fois plus long. */
    private static boolean isPlain(ItemStack item) {
        return item.isSimilar(PLAIN.computeIfAbsent(item.getType(), ItemStack::new));
    }

    private int[] piles(Material type) {
        return IntStream.range(0, types.length).filter(i -> types[i] == type).map(i -> amounts[i]).toArray();
    }

    /** Combien il en a : dans l'inventaire porté, ou en tout quand ses pages sont ouvertes. */
    int owned(ItemStack item) {
        int at = pages == null ? -1 : pages.asked.indexOf(item);
        return at >= 0 ? pages.owned[at] : IntStream.of(piles(item.getType())).sum();
    }

    /** Ce qu'il peut poser. {@code kinds} : les objets que les blocs enlevés rendent. */
    ZonePlan.Supply supply(ItemStack template, int perBlock, List<ItemStack> kinds) {
        return new ZonePlan.Supply(perBlock, owned(template), piles(template.getType()), template.getMaxStackSize(), kinds.indexOf(template));
    }

    /** Ce qu'il peut recevoir de ces objets. */
    ZonePlan.Room room(List<ItemStack> kinds) {
        if (kinds.isEmpty()) {
            return ZonePlan.Room.NONE;
        }
        int[] partial = pages != null && kinds.size() == 1 ? new int[] {pages.partial} : kinds.stream().mapToInt(this::space).toArray();
        return new ZonePlan.Room(pages != null ? pages.empty : empty, partial, kinds.stream().mapToInt(ItemStack::getMaxStackSize).toArray());
    }

    private int space(ItemStack kind) {
        return !isPlain(kind) ? 0 : IntStream.of(piles(kind.getType())).map(pile -> Math.max(0, kind.getMaxStackSize() - pile)).sum();
    }
}

package org.Cry_Legende.sHWorldEditJoueur.hooks;

import org.Cry_Legende.sHInventoryPages.api.ISHInventoryPagesAPI;
import org.Cry_Legende.socle.Dons;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.util.Arrays;
import java.util.List;

/**
 * Les autres pages d'inventaire du joueur (SHInventoryPages, facultatif). Sans ce plugin, ou quand les pages sont figées
 * (parcours, arène), seul l'inventaire porté compte. Thread principal.
 */
public final class PagesHook {

    /** Exemplaires de cet objet dans les autres pages : ni l'inventaire porté, ni la main secondaire. */
    public int countStored(Player player, ItemStack item) {
        return present() ? Link.countStored(player, item) : 0;
    }

    /**
     * Retire des exemplaires de cet objet des autres pages. À appeler quand l'inventaire porté n'en a plus.
     *
     * @return le nombre vraiment retiré
     */
    public int takeStored(Player player, ItemStack item, int amount) {
        return amount > 0 && present() ? Link.takeStored(player, item, amount) : 0;
    }

    /** Exemplaires de cet objet que le joueur peut encore recevoir, autres pages comprises. */
    public int freeSpace(Player player, ItemStack item) {
        return present() ? Link.freeSpace(player, item) : wornSpace(player, item);
    }

    /** Cases vides du joueur, autres pages comprises. */
    public int emptySlots(Player player) {
        // Un objet qui ne s'empile pas prend une case à lui seul
        return freeSpace(player, new ItemStack(Material.WOODEN_SWORD));
    }

    /** L'inventaire porté tel qu'il est maintenant, barre d'action comprise, sans armure ni main secondaire. */
    public record Worn(ItemStack[] slots) {

        public static Worn of(Player player) {
            return new Worn(player.getInventory().getStorageContents());
        }

        /** Piles de cet objet, dans l'ordre des cases. */
        public int[] piles(ItemStack item) {
            int[] piles = new int[slots.length];
            int n = 0;
            for (ItemStack slot : slots) {
                if (slot != null && slot.isSimilar(item)) {
                    piles[n++] = slot.getAmount();
                }
            }
            return Arrays.copyOf(piles, n);
        }

        /** Exemplaires de cet objet qui tiennent encore dans ses piles entamées. */
        public int partial(ItemStack item) {
            int stack = item.getMaxStackSize(), space = 0;
            for (int pile : piles(item)) {
                space += Math.max(0, stack - pile);
            }
            return space;
        }

        public int empty() {
            int empty = 0;
            for (ItemStack slot : slots) {
                if (slot == null || slot.isEmpty()) {
                    empty++;
                }
            }
            return empty;
        }
    }

    /**
     * Donne des piles au joueur : inventaire porté, puis autres pages. Ce qui ne tient nulle part est posé sur lui, à son
     * nom (voir {@link Dons}).
     */
    public void give(Player player, List<ItemStack> stacks) {
        if (present()) {
            Link.give(player, stacks);
        } else {
            Dons.donner(player, stacks);
        }
    }

    /** Exemplaires de cet objet dans l'inventaire porté (barre d'action comprise, sans armure ni main secondaire). */
    public static int countWorn(Player player, ItemStack item) {
        int count = 0;
        for (ItemStack slot : player.getInventory().getStorageContents()) {
            if (slot != null && slot.isSimilar(item)) {
                count += slot.getAmount();
            }
        }
        return count;
    }

    private static int wornSpace(Player player, ItemStack item) {
        int stack = item.getMaxStackSize();
        int space = 0;
        for (ItemStack slot : player.getInventory().getStorageContents()) {
            if (slot == null || slot.isEmpty()) {
                space += stack;
            } else if (slot.isSimilar(item)) {
                space += Math.max(0, stack - slot.getAmount());
            }
        }
        return space;
    }

    /** Il y a d'autres pages que l'inventaire porté. */
    public static boolean present() {
        return Bukkit.getPluginManager().isPluginEnabled("SHInventoryPages") && Link.api() != null;
    }

    /**
     * Seul endroit qui nomme les classes de SHInventoryPages : chargé au premier appel, donc jamais sans lui. L'API est
     * relue à chaque fois, SHInventoryPages la remplace quand il est rechargé.
     */
    private static final class Link {

        static ISHInventoryPagesAPI api() {
            return Bukkit.getServicesManager().load(ISHInventoryPagesAPI.class);
        }

        static int countStored(Player player, ItemStack item) {
            // countItems compte aussi l'inventaire porté et la main secondaire
            ItemStack offHand = player.getInventory().getItemInOffHand();
            int elsewhere = countWorn(player, item) + (offHand.isSimilar(item) ? offHand.getAmount() : 0);
            return Math.max(0, api().countItems(player, item) - elsewhere);
        }

        static int takeStored(Player player, ItemStack item, int amount) {
            PlayerInventory inventory = player.getInventory();
            // removeItems viderait la main secondaire avant les pages : elle est mise de côté le temps de l'appel
            ItemStack offHand = inventory.getItemInOffHand().clone();
            boolean keep = offHand.isSimilar(item);
            if (keep) {
                inventory.setItemInOffHand(null);
            }
            try {
                ItemStack wanted = item.clone();
                wanted.setAmount(amount);
                ItemStack missing = api().removeItems(player, wanted).get(0);
                return missing == null ? amount : amount - missing.getAmount();
            } finally {
                if (keep) {
                    inventory.setItemInOffHand(offHand);
                }
            }
        }

        static int freeSpace(Player player, ItemStack item) {
            return api().isLoaded(player) ? api().getFreeSpace(player, item) : wornSpace(player, item);
        }

        static void give(Player player, List<ItemStack> stacks) {
            for (ItemStack rest : api().addItems(player, stacks.toArray(ItemStack[]::new)).values()) {
                Dons.poser(player, rest);
            }
        }
    }
}

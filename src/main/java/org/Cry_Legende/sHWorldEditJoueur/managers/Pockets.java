package org.Cry_Legende.sHWorldEditJoueur.managers;

import org.Cry_Legende.sHWorldEditJoueur.hooks.PagesHook;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Les objets d'un joueur : ce qu'il a, ce qu'on lui prend, ce qu'on lui rend. Inventaire porté d'abord, puis ses autres pages. Fil principal. */
final class Pockets {

    final PagesHook pages = new PagesHook();

    /** Exemplaires de cet objet : inventaire porté (sans main secondaire) et autres pages. */
    int count(Player player, ItemStack item) {
        return PagesHook.countWorn(player, item) + pages.countStored(player, item);
    }

    /** Ce que toutes ses pages ont de ces objets, et ce qu'elles peuvent recevoir de ceux de {@code kinds}. */
    Stock.Pages pages(Player player, List<ItemStack> asked, List<ItemStack> kinds) {
        int empty = pages.emptySlots(player);
        // Plusieurs objets : seules les piles entamées de l'inventaire porté sont sûres d'être remplies avant qu'une case vide serve
        int partial = kinds.size() == 1 ? Math.max(0, pages.freeSpace(player, kinds.getFirst()) - empty * kinds.getFirst().getMaxStackSize()) : 0;
        return new Stock.Pages(asked, asked.stream().mapToInt(item -> count(player, item)).toArray(), empty, partial);
    }

    /** Retire jusqu'à {@code amount} exemplaires de cet objet. Rend combien l'ont vraiment été. */
    int take(Player player, ItemStack item, int amount) {
        if (amount <= 0) {
            return 0;
        }
        int remaining = amount;
        PlayerInventory inventory = player.getInventory();
        ItemStack[] contents = inventory.getStorageContents();
        for (int i = 0; i < contents.length && remaining > 0; i++) {
            ItemStack current = contents[i];
            if (current == null || !current.isSimilar(item)) {
                continue;
            }
            int here = current.getAmount();
            if (remaining >= here) {
                inventory.setItem(i, null);
                remaining -= here;
            } else {
                current.setAmount(here - remaining);
                remaining = 0;
            }
        }
        // L'inventaire porté n'en a plus : le reste vient des autres pages
        return amount - remaining + pages.takeStored(player, item, remaining);
    }

    /** Donne ces objets, par piles ; ce qui ne rentre nulle part est posé sur lui comme le reste d'un /give. */
    void give(Player player, Map<ItemStack, Integer> items) {
        List<ItemStack> stacks = new ArrayList<>();
        items.forEach((item, total) -> {
            int most = Math.max(1, item.getMaxStackSize());
            for (int left = total; left > 0 && !item.isEmpty(); left -= most) {
                stacks.add(item.asQuantity(Math.min(left, most)));
            }
        });
        if (!stacks.isEmpty()) {
            pages.give(player, stacks);
        }
    }

    void give(Player player, ItemStack item, int amount) {
        if (amount > 0) {
            give(player, Map.of(item, amount));
        }
    }
}

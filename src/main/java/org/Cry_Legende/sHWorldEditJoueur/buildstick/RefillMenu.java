package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.Cry_Legende.sHWorldEditJoueur.config.ConfigManager;
import org.Cry_Legende.sHWorldEditJoueur.utils.Common;
import org.Cry_Legende.sHWorldEditJoueur.utils.Message;
import org.Cry_Legende.socle.Voile;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Recharger le BuildStick contre des SHCoins : une icône par quantité de buildsticks.yml, avec son prix. Un clic paie et recharge tout de suite, la fenêtre
 * reste ouverte pour recommencer. Elle vaut pour le BuildStick que le joueur a en main, et se ferme s'il n'y est plus.
 */
final class RefillMenu implements InventoryHolder {

    private static final int STICK = 4, FIRST = 10, ROOM = 7, BACK = 22;

    private final StickManager manager;
    private final ConfigManager config;
    private final StickSession session;
    private final Inventory inventory;
    /** Ce que donne chaque case, et le prix qu'elle montre : un prix changé depuis ne se paie pas. */
    private final Map<Integer, Offer> offers = new HashMap<>();

    record Offer(int blocks, double price) {
    }

    private RefillMenu(StickManager manager, StickSession session) {
        this.manager = manager;
        this.config = manager.config();
        this.session = session;
        inventory = manager.plugin().getServer().createInventory(this, 27, StickMenu.first(Message.icon(config, "stick-refill-title")));
    }

    static void open(StickManager manager, Player player, StickSession session) {
        RefillMenu menu = new RefillMenu(manager, session);
        if (menu.draw(player)) {
            Voile.montrer(player);
            player.openInventory(menu.inventory);
        }
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }

    /** Faux si le BuildStick n'est plus en main ou si la recharge est éteinte. */
    private boolean draw(Player player) {
        StickItems.Stick stick = session.stick();
        StickSettings.Refill refill = config.getSticks().refill;
        if (stick == null || !refill.on() || manager.money() == null) {
            return false;
        }
        double balance = manager.money().getBalance(player), unit = refill.unit(player::hasPermission);
        String grade = unit < refill.price() ? config.getText("stick-refill-saved").replace("%full%", StickSettings.Refill.text(refill.price()))
            : refill.cheaper(unit) ? config.getText("stick-refill-cheaper") : "";
        offers.clear();
        for (int i = 0; i < 27; i++) {
            inventory.setItem(i, StickMenu.pane(i >= FIRST && i < FIRST + ROOM ? Material.GRAY_STAINED_GLASS_PANE : Material.BLACK_STAINED_GLASS_PANE));
        }
        inventory.setItem(STICK, StickMenu.icon(stick.kind().image(), Message.icon(config, "stick-refill-stick-name"),
            Message.icon(config, "stick-refill-stick-lore").with("left", Common.number(stick.left())).with("price", StickSettings.Refill.text(unit)).with("grade", grade).with("money", Common.number((long) balance))));
        List<Integer> amounts = refill.amounts();
        int slot = FIRST + (ROOM - amounts.size()) / 2;
        for (int blocks : amounts) {
            Offer offer = new Offer(blocks, StickSettings.Refill.total(unit, blocks));
            boolean room = (long) stick.left() + blocks <= StickItems.MOST, enough = balance >= offer.price;
            String choice = !room ? config.getText("stick-refill-full")
                : enough ? config.getText("stick-refill-buy") : config.getText("stick-refill-missing").replace("%missing%", Common.number((long) Math.ceil(offer.price - balance)));
            ItemStack icon = StickMenu.icon(config.getSticks().icon("refill"), Message.icon(config, "stick-refill-amount-name").with("amount", Common.number(blocks)),
                Message.icon(config, "stick-refill-amount-lore").with("price", Common.number((long) offer.price)).with("after", Common.number((long) stick.left() + blocks)).with("choice", choice));
            inventory.setItem(slot, room && enough ? icon : Voile.poser(player, icon, null));
            offers.put(slot++, offer);
        }
        inventory.setItem(BACK, StickMenu.icon(Material.PAPER, Message.icon(config, "stick-refill-back"), null));
        return true;
    }

    void click(Player player, int raw) {
        if (raw == BACK) {
            session.ask(player.getInventory().getHeldItemSlot(), () -> {
                if (player.getOpenInventory().getTopInventory() == inventory) {
                    player.playSound(player, "minecraft:item.book.page_turn", 0.8f, 1);
                    StickMenu.open(manager, player, session);
                }
            });
            return;
        }
        Offer offer = offers.get(raw);
        if (offer == null) {
            return;
        }
        session.ask(player.getInventory().getHeldItemSlot(), () -> {
            if (player.getOpenInventory().getTopInventory() != inventory) {
                return;
            }
            session.refill(offer);
            if (!draw(player)) {
                player.closeInventory();
            }
        });
    }
}

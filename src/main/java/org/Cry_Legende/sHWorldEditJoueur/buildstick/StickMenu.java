package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import net.kyori.adventure.text.Component;
import org.Cry_Legende.sHWorldEditJoueur.config.ConfigManager;
import org.Cry_Legende.sHWorldEditJoueur.utils.Common;
import org.Cry_Legende.sHWorldEditJoueur.utils.Message;
import org.Cry_Legende.socle.Voile;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * La fenêtre d'un BuildStick (accroupi + clic gauche, ou n'importe quel clic tant qu'aucun bloc n'est choisi) : poser, remplacer ou enlever, le bloc à poser,
 * recharger, et défaire la dernière fois. Le joueur clique un bloc de son propre inventaire pour le choisir ; l'objet ne bouge pas.
 */
final class StickMenu implements InventoryHolder {

    private static final int SET = 10, REPLACE = 11, REMOVE = 12, ZONE = 13, BLOCK = 14, REFILL = 15, UNDO = 16;

    private final StickManager manager;
    private final ConfigManager config;
    private final StickSession session;
    private final Inventory inventory;

    private StickMenu(StickManager manager, StickSession session) {
        this.manager = manager;
        this.config = manager.config();
        this.session = session;
        inventory = manager.plugin().getServer().createInventory(this, 27, first(Message.icon(config, session.lacksBlock() ? "stick-menu-title-none" : "stick-menu-title")));
    }

    static void open(StickManager manager, Player player, StickSession session) {
        StickMenu menu = new StickMenu(manager, session);
        if (menu.draw(player)) {
            session.opened();
            player.openInventory(menu.inventory);
            // ce que le BuildStick ne pose pas se voile dans l'inventaire du joueur
            if (player.getOpenInventory().getTopInventory().getHolder(false) == menu) {
                manager.plugin().getVeil().montrer(player, manager.editor()::placeable);
            }
        }
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }

    private boolean draw(Player player) {
        StickItems.Stick stick = session.stick();
        if (stick == null) {
            return false;
        }
        for (int i = 0; i < 27; i++) {
            inventory.setItem(i, pane(i == ZONE || i == REFILL ? Material.GRAY_STAINED_GLASS_PANE : Material.BLACK_STAINED_GLASS_PANE));
        }
        WorkZone zone = session.zone();
        if (zone != null) {
            int far = (int) Math.round(zone.distance(WorkZone.eye(player.getEyeLocation())));
            String key = "stick-menu-zone-" + session.mode().key;
            inventory.setItem(ZONE, icon(config.getSticks().icon("zone"), Message.icon(config, key + "-name"),
                Message.icon(config, "stick-menu-zone-lore").with("sizes", zone.sizes()).with("far", Common.number(far)).with("choice", config.getText(key + "-choice"))));
        }
        inventory.setItem(SET, mode(StickSession.Mode.SET));
        inventory.setItem(REPLACE, mode(StickSession.Mode.REPLACE));
        inventory.setItem(REMOVE, mode(StickSession.Mode.REMOVE));
        ItemStack block = stick.block() == null ? icon(config.getSticks().icon("none"), "stick-menu-none", null, null) : icon(stick.block(), "stick-menu-chosen", stick.block(), null);
        if (session.lacksBlock()) {
            block.editMeta(meta -> meta.setEnchantmentGlintOverride(true));
        }
        inventory.setItem(BLOCK, block);
        inventory.setItem(UNDO, icon(config.getSticks().icon("undo"), "stick-menu-undo", null, session.canUndo() ? "stick-menu-undo-yes" : "stick-menu-undo-no"));
        StickSettings.Refill refill = config.getSticks().refill;
        if (refill.on() && manager.money() != null) {
            inventory.setItem(REFILL, icon(config.getSticks().icon("refill"), Message.icon(config, "stick-menu-refill-name"),
                Message.icon(config, "stick-menu-refill-lore").with("price", StickSettings.Refill.text(refill.unit(player::hasPermission))).with("left", Common.number(stick.left()))));
        }
        return true;
    }

    private ItemStack mode(StickSession.Mode mode) {
        boolean on = session.mode() == mode;
        ItemStack icon = icon(config.getSticks().icon(mode.key), "stick-menu-" + mode.key, null, on ? "stick-menu-on" : "stick-menu-choose");
        if (on) {
            icon.editMeta(meta -> meta.setEnchantmentGlintOverride(true));
        }
        return icon;
    }

    private ItemStack icon(Material material, String key, Material block, String choice) {
        Message name = Message.icon(config, key + "-name"), lore = Message.icon(config, key + "-lore").with("choice", choice == null ? "" : config.getText(choice));
        if (block != null) {
            name.block("type", block);
            lore.block("type", block);
        }
        return icon(material, name, lore);
    }

    /** {@code lore} null : rien sous le nom. */
    static ItemStack icon(Material material, Message name, Message lore) {
        ItemStack icon = ItemStack.of(material);
        icon.editMeta(meta -> {
            meta.displayName(first(name));
            meta.lore(lore == null ? null : lore.lore());
            meta.addItemFlags(ItemFlag.values());
        });
        return Voile.net(icon);
    }

    static ItemStack pane(Material material) {
        ItemStack pane = ItemStack.of(material);
        pane.editMeta(meta -> {
            meta.displayName(Component.empty());
            meta.setHideTooltip(true);
        });
        return Voile.net(pane);
    }

    static Component first(Message message) {
        List<Component> lines = message.lore();
        return lines.isEmpty() ? Component.empty() : lines.getFirst();
    }

    private void click(InventoryClickEvent event, Player player) {
        if (event.getClickedInventory() == player.getInventory()) {
            ItemStack item = event.getCurrentItem();
            if (item == null || item.isEmpty()) {
                return;
            }
            if (!manager.editor().placeable(item)) {
                Message.chat(config, "stick-menu-refused").send(player);
                player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1);
                return;
            }
            Material material = item.getType();
            finish(player, () -> session.choose(material));
            return;
        }
        switch (event.getRawSlot()) {
            case SET -> finish(player, () -> session.change(StickSession.Mode.SET));
            case REPLACE -> finish(player, () -> session.change(StickSession.Mode.REPLACE));
            case REMOVE -> finish(player, () -> session.change(StickSession.Mode.REMOVE));
            case ZONE -> {
                if (session.zone() != null) {
                    finish(player, session::fillFromHere);
                }
            }
            case REFILL -> {
                if (config.getSticks().refill.on() && manager.money() != null) {
                    session.ask(player.getInventory().getHeldItemSlot(), () -> {
                        if (player.getOpenInventory().getTopInventory() == inventory) {
                            player.playSound(player, "minecraft:item.book.page_turn", 0.8f, 1);
                            RefillMenu.open(manager, player, session);
                        }
                    });
                }
            }
            case UNDO -> {
                if (session.canUndo()) {
                    finish(player, session::undo);
                }
            }
            default -> {
            }
        }
    }

    /** La fenêtre se ferme, et on voit tout de suite ce qu'on a demandé. */
    private void finish(Player player, Runnable request) {
        session.ask(player.getInventory().getHeldItemSlot(), request);
        manager.later(1, () -> {
            if (player.getOpenInventory().getTopInventory() == inventory) {
                player.closeInventory();
            }
        });
    }

    /** Une fenêtre du BuildStick, celle-ci ou la recharge. */
    static boolean ours(Inventory inventory) {
        InventoryHolder holder = inventory.getHolder(false);
        return holder instanceof StickMenu || holder instanceof RefillMenu;
    }

    /** L'oreille de toutes ces fenêtres. */
    static final class Clicks implements Listener {

        @EventHandler(priority = EventPriority.LOW)
        public void onClick(InventoryClickEvent event) {
            if (event.getView().getTopInventory().getHolder(false) instanceof StickMenu menu) {
                event.setCancelled(true);
                if (event.getWhoClicked() instanceof Player player && event.getClickedInventory() != null) {
                    menu.click(event, player);
                }
            } else if (event.getView().getTopInventory().getHolder(false) instanceof RefillMenu menu) {
                event.setCancelled(true);
                if (event.getWhoClicked() instanceof Player player && event.getClickedInventory() == event.getView().getTopInventory() && event.getClick() != ClickType.DOUBLE_CLICK) {
                    menu.click(player, event.getRawSlot());
                }
            }
        }

        @EventHandler(priority = EventPriority.LOW)
        public void onDrag(InventoryDragEvent event) {
            if (ours(event.getView().getTopInventory())) {
                event.setCancelled(true);
            }
        }
    }
}

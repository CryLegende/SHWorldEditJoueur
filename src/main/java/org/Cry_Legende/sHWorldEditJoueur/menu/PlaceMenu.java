package org.Cry_Legende.sHWorldEditJoueur.menu;

import net.kyori.adventure.text.Component;
import org.Cry_Legende.sHWorldEditJoueur.SHWorldEditJoueur;
import org.Cry_Legende.sHWorldEditJoueur.config.ConfigManager;
import org.Cry_Legende.sHWorldEditJoueur.config.Group;
import org.Cry_Legende.sHWorldEditJoueur.managers.ActionData;
import org.Cry_Legende.sHWorldEditJoueur.utils.Common;
import org.Cry_Legende.sHWorldEditJoueur.utils.Message;
import org.Cry_Legende.sHWorldEditJoueur.utils.Shape;
import org.Cry_Legende.socle.Voile;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * Fenêtre de /place. En haut, la forme de la pose (plein, murs, sol, contour) ou, sur une seconde page, le bloc de la
 * zone à remplacer. Dessous, l'inventaire du joueur : il y clique le bloc à poser (InventoryListener).
 *
 * <p>Les icônes ne sont pas des objets : aucun clic ne les déplace et rien n'entre dans la fenêtre. Les choix vont dans
 * l'action en attente ; les nombres affichés ne servent qu'à l'affichage, tout est relu au moment d'agir.
 */
public final class PlaceMenu implements InventoryHolder {

    /** Bloc de la zone qu'on peut remplacer, sous la forme de l'objet que le joueur connaît. */
    public record Replaceable(Material item, int amount, boolean lost) {
    }

    /** Cases de la page des formes (3 lignes). */
    private static final int INFO = 4;
    private static final int[] SHAPE_SLOTS = {11, 12, 13, 14};
    private static final int REPLACE = 16;
    private static final int CANCEL = 22;
    private static final int[] SHAPE_ACCENTS = {10, 15};

    /** Cases de la page de remplacement (6 lignes). */
    private static final int BACK = 49;
    private static final int[] BLOCK_SLOTS = {
        10, 11, 12, 13, 14, 15, 16,
        19, 20, 21, 22, 23, 24, 25,
        28, 29, 30, 31, 32, 33, 34,
        37, 38, 39, 40, 41, 42, 43
    };

    private final SHWorldEditJoueur plugin;
    private final ConfigManager config;
    private final ActionData action;
    private final Group group;
    private final int[] free;
    // Blocs de la page de remplacement, null sur la page des formes
    private List<Replaceable> blocks;
    private Inventory inventory;

    /**
     * @param free emplacements libres de la sélection pour chaque forme, dans l'ordre de {@link Shape}
     */
    public PlaceMenu(SHWorldEditJoueur plugin, ActionData action, Group group, int[] free) {
        this.plugin = plugin;
        this.config = plugin.getConfigManager();
        this.action = action;
        this.group = group;
        this.free = free;
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }

    /** Vrai si le joueur a devant lui la fenêtre de cette action. */
    public static boolean isOpen(Player player, ActionData action) {
        return player.getOpenInventory().getTopInventory().getHolder(false) instanceof PlaceMenu menu && menu.action == action;
    }

    public ActionData getAction() {
        return action;
    }

    /** Ouvre la page des formes. */
    public void openShapes(Player player) {
        blocks = null;
        inventory = plugin.getServer().createInventory(this, 27, title("menu-title"));
        drawShapes();
        player.openInventory(inventory);
        veil(player);
    }

    /** Ouvre la page de remplacement. Un seul bloc possible est déjà choisi. */
    private void openBlocks(Player player, List<Replaceable> found) {
        blocks = found;
        action.setReplaced(found.size() == 1 ? found.get(0).item() : null);
        inventory = plugin.getServer().createInventory(this, 54, title("menu-replace-title"));
        drawBlocks();
        player.openInventory(inventory);
        veil(player);
    }

    /** Ce que le clic refuserait se voile dans l'inventaire du joueur, et suit ses choix jusqu'à la fermeture de la fenêtre. */
    private void veil(Player player) {
        if (isOpen(player, action)) {
            plugin.getVeil().montrer(player, item -> plugin.getWorldEditManager().placeRefusal(item) == null
                && !(action.isReplacing() && item.getType() == action.getReplaced()));
        }
    }

    /** Clic du joueur sur une case de la fenêtre. */
    public void click(Player player, int slot) {
        if (blocks != null) {
            clickBlocks(player, slot);
            return;
        }
        for (Shape shape : Shape.values()) {
            if (slot == SHAPE_SLOTS[shape.ordinal()]) {
                action.setShape(shape);
                drawShapes();
                config.playChoiceSound(player);
                return;
            }
        }
        if (slot == CANCEL) {
            plugin.getActionManager().cancelAction(player, true);
            player.closeInventory();
        } else if (slot == REPLACE) {
            plugin.getWorldEditManager().listReplaceable(player, action, found -> {
                if (!isOpen(player, action)) {
                    return;
                }
                if (found.isEmpty()) {
                    Message.chat(config, "replace-nothing").send(player);
                    config.playRefusalSound(player);
                    return;
                }
                config.playPageSound(player);
                openBlocks(player, found);
            });
        }
    }

    private void clickBlocks(Player player, int slot) {
        if (slot == BACK) {
            action.setShape(Shape.FULL);
            config.playPageSound(player);
            openShapes(player);
            return;
        }
        for (int i = 0; i < Math.min(blocks.size(), BLOCK_SLOTS.length); i++) {
            if (slot == BLOCK_SLOTS[i]) {
                action.setReplaced(blocks.get(i).item());
                drawBlocks();
                config.playChoiceSound(player);
                return;
            }
        }
    }

    private void drawShapes() {
        frame(SHAPE_ACCENTS);
        inventory.setItem(INFO, icon(config.getMenuIcon("info"), "menu-info-name", Message.icon(config, "menu-info-lore")
            .with("price", plugin.getVaultHook().format(group.getPlacePrice()))
            .with("max", group.limitText()), false));
        for (Shape shape : Shape.values()) {
            boolean chosen = action.getShape() == shape;
            int amount = free[shape.ordinal()];
            inventory.setItem(SHAPE_SLOTS[shape.ordinal()], icon(config.getMenuIcon(shape.key()), "menu-" + shape.key() + "-name",
                Message.icon(config, "menu-shape-lore")
                    .with("description", config.getText("menu-" + shape.key() + "-description"))
                    .with("amount", amount(amount))
                    .with("price", plugin.getVaultHook().format(amount * group.getPlacePrice()))
                    .with("choice", config.getText(chosen ? "menu-shape-chosen" : "menu-shape-choose")), chosen));
        }
        inventory.setItem(REPLACE, icon(config.getMenuIcon("replace"), "menu-replace-name", Message.icon(config, "menu-replace-lore")
            .with("price", plugin.getVaultHook().format(replacePrice())), false));
        inventory.setItem(CANCEL, icon(config.getMenuIcon("cancel"), "menu-cancel-name", null, false));
    }

    private void drawBlocks() {
        frame();
        inventory.setItem(INFO, icon(config.getMenuIcon("replace"), "menu-replace-info-name", Message.icon(config, "menu-replace-info-lore")
            .with("price", plugin.getVaultHook().format(replacePrice()))
            .with("max", group.limitText())
            .with("more", blocks.size() > BLOCK_SLOTS.length
                ? config.getText("menu-replace-more").replace("%shown%", String.valueOf(BLOCK_SLOTS.length)) : ""), false));
        for (int i = 0; i < BLOCK_SLOTS.length; i++) {
            if (i >= blocks.size()) {
                inventory.setItem(BLOCK_SLOTS[i], null);
                continue;
            }
            Replaceable block = blocks.get(i);
            boolean chosen = action.getReplaced() == block.item();
            ItemStack icon = icon(block.item(), null, Message.icon(config, "menu-block-lore")
                .with("amount", Common.number(block.amount()))
                .with("price", plugin.getVaultHook().format(capped(block.amount()) * replacePrice()))
                .with("returned", config.getText(block.lost() ? "menu-block-lost" : "menu-block-returned"))
                .with("choice", config.getText(chosen ? "menu-block-chosen" : "menu-block-choose")), chosen);
            icon.editMeta(meta -> meta.displayName(first(Message.icon(config, "menu-block-name").block("block", block.item()))));
            inventory.setItem(BLOCK_SLOTS[i], Voile.net(icon));
        }
        inventory.setItem(BACK, icon(config.getMenuIcon("back"), "menu-back-name", null, false));
    }

    private double replacePrice() {
        return group.getCutPrice() + group.getPlacePrice();
    }

    /** Une action ne va jamais au-delà de la limite du groupe. */
    private int capped(int amount) {
        return Math.min(amount, group.limit());
    }

    /** Nombre d'emplacements libres ; le comptage s'arrête à la limite du groupe, il le dit alors. */
    private String amount(int amount) {
        boolean limit = amount >= group.limit();
        return limit ? config.getText("menu-amount-limit").replace("%amount%", Common.number(amount)) : Common.number(amount);
    }

    /** Vitres noires autour, grises aux cases données ; les cases des icônes sont remplies ensuite. */
    private void frame(int... accents) {
        ItemStack black = pane(Material.BLACK_STAINED_GLASS_PANE);
        int rows = inventory.getSize() / 9;
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            int column = slot % 9;
            if (slot < 9 || slot >= (rows - 1) * 9 || column == 0 || column == 8) {
                inventory.setItem(slot, black);
            }
        }
        for (int slot : accents) {
            inventory.setItem(slot, pane(Material.GRAY_STAINED_GLASS_PANE));
        }
    }

    private static ItemStack pane(Material material) {
        ItemStack pane = new ItemStack(material);
        pane.editMeta(meta -> {
            meta.displayName(Component.empty());
            meta.setHideTooltip(true);
        });
        return Voile.net(pane);
    }

    private ItemStack icon(Material material, String nameKey, Message lore, boolean chosen) {
        ItemStack icon = new ItemStack(material);
        icon.editMeta(meta -> {
            if (nameKey != null) {
                meta.displayName(first(Message.icon(config, nameKey)));
            }
            if (lore != null) {
                meta.lore(lore.lore());
            }
            meta.addItemFlags(ItemFlag.values());
            if (chosen) {
                meta.setEnchantmentGlintOverride(true);
            }
        });
        // une icône reste nette même quand les objets de son type se voilent
        return Voile.net(icon);
    }

    private Component title(String key) {
        return first(Message.icon(config, key));
    }

    private static Component first(Message message) {
        List<Component> lines = message.lore();
        return lines.isEmpty() ? Component.empty() : lines.get(0);
    }
}

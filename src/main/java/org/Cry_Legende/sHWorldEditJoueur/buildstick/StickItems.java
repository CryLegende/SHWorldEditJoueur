package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.Consumable;
import io.papermc.paper.datacomponent.item.ItemAttributeModifiers;
import io.papermc.paper.datacomponent.item.ItemLore;
import io.papermc.paper.datacomponent.item.Tool;
import io.papermc.paper.datacomponent.item.TooltipDisplay;
import io.papermc.paper.datacomponent.item.UseEffects;
import io.papermc.paper.datacomponent.item.consumable.ItemUseAnimation;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.Cry_Legende.sHWorldEditJoueur.SHWorldEditJoueur;
import org.Cry_Legende.sHWorldEditJoueur.config.ConfigManager;
import org.Cry_Legende.sHWorldEditJoueur.utils.Common;
import org.Cry_Legende.sHWorldEditJoueur.utils.Message;
import org.Cry_Legende.socle.ConversionObjets;
import org.Cry_Legende.socle.Couleurs;
import org.Cry_Legende.socle.Dons;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Crafter;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.FurnaceSmeltEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.inventory.PrepareGrindstoneEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Les objets BuildStick : fabrication, lecture, usure et réunion. Un BuildStick porte l'id de sa sorte dans buildsticks.yml, ce qu'il peut encore
 * changer de blocs, ce qu'il pouvait au plus haut, l'empreinte de son apparence et, si le joueur en a choisi un, le bloc qu'il pose.
 */
public final class StickItems implements Listener {

    /** Un outil dont le clic droit ne fait rien de lui-même. L'image qu'on voit est celle de buildsticks.yml. */
    static final Material TYPE = Material.GOLDEN_PICKAXE;
    /** Blocs qu'un BuildStick peut garder au plus : au-delà, deux ne se réunissent plus. */
    static final int MOST = 100_000_000;
    /** À augmenter quand la façon de fabriquer l'objet change : ceux qui circulent sont alors refaits. */
    static final int VERSION = 4;
    /** Jusqu'où porte la main d'un joueur, en blocs. */
    static final double HAND = 4.5;

    /**
     * Un BuildStick lu sur un objet.
     *
     * @param block celui qu'il a choisi, null : aucun encore
     * @param old   son apparence a changé depuis : l'objet est à refaire
     */
    record Stick(StickSettings.Kind kind, int left, int most, Material block, boolean old) {
    }

    private final SHWorldEditJoueur plugin;
    private final StickManager manager;
    private final ConfigManager config;
    private final NamespacedKey stick, blocks, most, look, chosen;
    private ConversionObjets conversion;
    /** Les textes de l'objet qui ne disent pas ce qu'il lui reste : les relire à chaque bloc posé coûterait plus que de poser le bloc. */
    private final Map<String, Component> still = new ConcurrentHashMap<>();
    /** Le bloc de chaque nom écrit sur un BuildStick : il se relit plusieurs fois par clic. */
    private final Map<String, Material> named = new ConcurrentHashMap<>();

    StickItems(SHWorldEditJoueur plugin, StickManager manager) {
        this.plugin = plugin;
        this.manager = manager;
        this.config = plugin.getConfigManager();
        stick = new NamespacedKey(plugin, "buildstick");
        blocks = new NamespacedKey(plugin, "buildstick_blocks");
        most = new NamespacedKey(plugin, "buildstick_most");
        look = new NamespacedKey(plugin, "buildstick_look");
        chosen = new NamespacedKey(plugin, "buildstick_chosen");
    }

    /** Les BuildSticks qui circulent et dont l'apparence a changé sont refaits au fil de l'eau. */
    void convert() {
        stop();
        still.clear();
        conversion = new ConversionObjets(plugin, EnumSet.of(TYPE), (item, holder) -> {
            Stick s = read(item);
            return s == null || !s.old ? null : create(s.kind, s.left, s.most, s.block);
        });
    }

    void stop() {
        if (conversion != null) {
            conversion.arreter();
        }
        conversion = null;
    }

    // ------------------------------------------------------------------ l'objet

    /** Null si ce n'est pas un BuildStick. */
    Stick read(ItemStack item) {
        if (item == null || item.getType() != TYPE) {
            return null;
        }
        var data = item.getPersistentDataContainer();
        String id = data.get(stick, PersistentDataType.STRING);
        StickSettings.Kind kind = id == null ? null : config.getSticks().kinds.get(id);
        if (kind == null) {
            return null;
        }
        int left = data.getOrDefault(blocks, PersistentDataType.INTEGER, kind.blocks());
        String block = data.get(chosen, PersistentDataType.STRING);
        return new Stick(kind, left, Math.max(left, data.getOrDefault(most, PersistentDataType.INTEGER, kind.blocks())),
            block == null ? null : named.computeIfAbsent(block, Material::matchMaterial), data.getOrDefault(look, PersistentDataType.INTEGER, 0) != kind.look());
    }

    private ItemStack create(StickSettings.Kind kind, int left, int most, Material block) {
        ItemStack item = ItemStack.of(TYPE);
        // ni pioche, ni arme, ni objet qu'on enchante : il s'use d'un point par bloc changé et de rien d'autre. En créatif, son clic gauche ne casse rien non plus
        item.setData(DataComponentTypes.TOOL, Tool.tool().defaultMiningSpeed(1).damagePerBlock(0).canDestroyBlocksInCreative(false));
        item.unsetData(DataComponentTypes.WEAPON);
        item.unsetData(DataComponentTypes.ENCHANTABLE);
        item.unsetData(DataComponentTypes.REPAIRABLE);
        // il porte loin, et son clic gauche ne commence pas à casser le bloc visé
        item.setData(DataComponentTypes.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.itemAttributes()
            .addModifier(Attribute.BLOCK_INTERACTION_RANGE, new AttributeModifier(new NamespacedKey(plugin, "buildstick_reach"), config.getSticks().reach - HAND, AttributeModifier.Operation.ADD_NUMBER, EquipmentSlotGroup.MAINHAND))
            .addModifier(Attribute.BLOCK_BREAK_SPEED, new AttributeModifier(new NamespacedKey(plugin, "buildstick_no_mining"), -1, AttributeModifier.Operation.MULTIPLY_SCALAR_1, EquipmentSlotGroup.MAINHAND)));
        // « s'en servir » ne finit jamais, ne se voit pas et ne ralentit pas : c'est ainsi que le jeu dit quand le bouton droit est relâché
        item.setData(DataComponentTypes.CONSUMABLE, Consumable.consumable().consumeSeconds(1e8f).animation(ItemUseAnimation.NONE).hasConsumeParticles(false));
        item.setData(DataComponentTypes.USE_EFFECTS, UseEffects.useEffects().canSprint(true).speedMultiplier(1).interactVibrations(false));

        item.setData(DataComponentTypes.ITEM_MODEL, kind.image().getKey());
        item.setData(DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE, true);
        if (!counts(kind.name())) {
            item.setData(DataComponentTypes.CUSTOM_NAME, text(kind.name(), left, most, block));
        }
        item.setData(DataComponentTypes.MAX_DAMAGE, 1000);
        item.setData(DataComponentTypes.TOOLTIP_DISPLAY, TooltipDisplay.tooltipDisplay()
            .addHiddenComponents(DataComponentTypes.ATTRIBUTE_MODIFIERS, DataComponentTypes.DAMAGE, DataComponentTypes.MAX_DAMAGE));
        item.editPersistentDataContainer(data -> {
            data.set(stick, PersistentDataType.STRING, kind.id());
            data.set(look, PersistentDataType.INTEGER, kind.look());
            if (block != null) {
                data.set(chosen, PersistentDataType.STRING, block.getKey().toString());
            }
        });
        wear(item, kind, left, most, block);
        return item;
    }

    /** Tout ce qui change sur l'objet quand il s'use : le refaire en entier à chaque bloc coûterait plus que de poser le bloc. */
    private void wear(ItemStack item, StickSettings.Kind kind, int left, int most, Material block) {
        if (counts(kind.name())) {
            item.setData(DataComponentTypes.CUSTOM_NAME, text(kind.name(), left, most, block));
        }
        List<Component> lines = new ArrayList<>(kind.description().size());
        for (String line : kind.description()) {
            lines.add(text(line, left, most, block));
        }
        item.setData(DataComponentTypes.LORE, ItemLore.lore(lines));
        // la petite barre d'usure du jeu, sous l'image
        item.setData(DataComponentTypes.DAMAGE, left >= most ? 0 : Math.clamp((int) Math.round(1000 * (1 - left / (double) most)), 1, 999));
        item.editPersistentDataContainer(data -> {
            data.set(blocks, PersistentDataType.INTEGER, left);
            data.set(this.most, PersistentDataType.INTEGER, most);
        });
    }

    /** Ce texte dit ce qu'il lui reste. */
    private static boolean counts(String raw) {
        return raw.contains("%left%") || raw.contains("%most%");
    }

    /** Un texte de l'objet : le nom du bloc choisi se lit dans la langue du joueur. */
    private Component text(String raw, int left, int most, Material block) {
        return counts(raw) ? read(raw, left, most, block) : still.computeIfAbsent(raw + block, k -> read(raw, 0, 0, block));
    }

    private Component read(String raw, int left, int most, Material block) {
        String filled = raw.replace("%left%", Common.number(left)).replace("%most%", Common.number(most));
        if (block == null) {
            filled = filled.replace("%block%", config.getText("stick-no-block"));
        }
        Component text = Couleurs.droit(filled);
        if (block != null && filled.contains("%block%")) {
            text = text.replaceText(b -> b.matchLiteral("%block%").replacement(Component.translatable(block.translationKey())));
        }
        return text.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    /** Un BuildStick de cette sorte, avec ce nombre de blocs. */
    ItemStack fresh(StickSettings.Kind kind, int left) {
        return create(kind, left, Math.max(left, kind.blocks()), null);
    }

    /** Ce BuildStick-là, avec ce bloc choisi. */
    ItemStack choosing(Stick s, Material block) {
        return create(s.kind, s.left, s.most, block);
    }

    /**
     * Le BuildStick de cette case perd ces blocs, ou les retrouve : s'il est neuf, son maximum monte avec eux, rien n'est perdu. À zéro il reste, vide, sauf si
     * buildsticks.yml veut qu'il se casse.
     */
    void use(Player player, int slot, int amount) {
        PlayerInventory inventory = player.getInventory();
        ItemStack item = inventory.getItem(slot);
        Stick s = read(item);
        if (s == null) {
            return;
        }
        int left = (int) Math.clamp((long) s.left - amount, 0, MOST), most = Math.max(left, s.most);
        if (left == 0 && config.getSticks().breaks) {
            inventory.setItem(slot, null);
        } else if (s.old) {
            inventory.setItem(slot, create(s.kind, left, most, s.block));
        } else {
            wear(item, s.kind, left, most, s.block);
        }
    }

    /** Le même, avec ces blocs en plus. */
    ItemStack refilled(Stick s, int blocks) {
        int left = Math.addExact(s.left, blocks);
        return create(s.kind, left, Math.max(left, s.most), s.block);
    }

    /** Donne des BuildSticks, sur le fil du joueur. */
    void give(Player player, StickSettings.Kind kind, int amount, int left) {
        player.getScheduler().run(plugin, task -> {
            for (int i = 0; i < amount; i++) {
                Dons.donner(player, fresh(kind, left));
            }
        }, null);
    }

    // ------------------------------------------------------------------ réunir

    /**
     * Un BuildStick posé sur un autre, dans l'inventaire du joueur : ils n'en font plus qu'un, et leurs blocs s'additionnent. Un double clic réunit tous
     * ceux de l'inventaire. Celui qui reçoit garde son nom et le bloc choisi.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onMerge(InventoryClickEvent event) {
        ItemStack cursor = event.getCursor();
        if (cursor.getType() != TYPE || !(event.getWhoClicked() instanceof Player player) || player.getGameMode() == GameMode.CREATIVE) {
            return;
        }
        boolean all = event.getClick() == ClickType.DOUBLE_CLICK;
        if (!all && (event.getClick() != ClickType.LEFT && event.getClick() != ClickType.RIGHT || !player.getInventory().equals(event.getClickedInventory()))) {
            return;
        }
        Stick held = read(cursor);
        Stick kept = all ? held : read(event.getCurrentItem());
        if (held == null || kept == null) {
            return;
        }
        PlayerInventory inventory = player.getInventory();
        long left = kept.left;
        int count = 1;
        List<Integer> slots = new ArrayList<>();
        if (all) {
            for (int i = 0; i < inventory.getStorageContents().length; i++) {
                if (read(inventory.getItem(i)) instanceof Stick s) {
                    left += s.left;
                    count++;
                    slots.add(i);
                }
            }
        } else {
            left += held.left;
            count++;
        }
        if (count < 2 || left > MOST) {
            return;
        }
        event.setCancelled(true);
        ItemStack one = create(kept.kind, (int) left, Math.max((int) left, kept.most), kept.block);
        if (all) {
            slots.forEach(i -> inventory.setItem(i, null));
            event.getView().setCursor(one);
        } else {
            inventory.setItem(event.getSlot(), one);
            event.getView().setCursor(null);
        }
        manager.play(player, Cue.DONE);
        Message.chat(config, "stick-merged").with("amount", count).with("left", Common.number(left)).send(player);
        plugin.getLogManager().logStickMerge(player, count, kept.kind.id(), (int) left);
    }

    // ------------------------------------------------------------------ son bloc

    /** La case de son inventaire où chacun a pris ce qu'il tient à la souris. */
    private final Map<UUID, Integer> takenFrom = new ConcurrentHashMap<>();

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTake(InventoryClickEvent event) {
        if (event.getCursor().isEmpty() && event.getClick() != ClickType.CREATIVE) {
            UUID id = event.getWhoClicked().getUniqueId();
            if (event.getWhoClicked().getInventory().equals(event.getClickedInventory())) {
                takenFrom.put(id, event.getSlot());
            } else {
                takenFrom.remove(id);
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        takenFrom.remove(event.getPlayer().getUniqueId());
    }

    /**
     * Un bloc tenu à la souris et posé sur un BuildStick, dans l'inventaire du joueur : c'est celui qu'il pose à partir de maintenant. Aucun n'est pris, et la pile
     * retourne dans la case d'où elle vient. Un livre d'enchantement ou une rune n'y vont pas : ils seraient perdus, et le BuildStick peut-être avec.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDragOver(InventoryClickEvent event) {
        ItemStack cursor = event.getCursor();
        Stick s = cursor.isEmpty() ? null : read(event.getCurrentItem());
        if (s == null || read(cursor) != null || event.getClick() == ClickType.CREATIVE || !(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (cursor.getType().isBlock() && (event.getClick() == ClickType.LEFT || event.getClick() == ClickType.RIGHT) && player.getInventory().equals(event.getClickedInventory())) {
            event.setCancelled(true);
            if (!manager.editor().placeable(cursor)) {
                Message.chat(config, "stick-menu-refused").send(player);
                manager.play(player, Cue.REFUSE);
                return;
            }
            manager.choose(player, event.getSlot(), s, cursor.getType());
            putBack(event, player);
        } else if (cursor.getType() == Material.ENCHANTED_BOOK || !cursor.getPersistentDataContainer().isEmpty()) {
            event.setCancelled(true);
        }
    }

    /** Ce qu'il tient à la souris retourne d'où il l'a pris, si la place est libre. Sinon, il le garde. */
    private void putBack(InventoryClickEvent event, Player player) {
        Integer slot = takenFrom.get(player.getUniqueId());
        ItemStack cursor = event.getCursor(), there = slot == null ? null : player.getInventory().getItem(slot);
        if (slot == null) {
            return;
        }
        if (there == null || there.isEmpty()) {
            player.getInventory().setItem(slot, cursor.clone());
        } else if (there.isSimilar(cursor) && there.getAmount() + cursor.getAmount() <= there.getMaxStackSize()) {
            player.getInventory().setItem(slot, there.add(cursor.getAmount()));
        } else {
            return;
        }
        event.getView().setCursor(null);
    }

    // ------------------------------------------------------------------ il ne sert à rien d'autre

    /** Jamais un ingrédient : la grille répare deux outils usés en n'en gardant qu'un. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onCraft(PrepareItemCraftEvent event) {
        for (ItemStack item : event.getInventory().getMatrix()) {
            if (read(item) != null) {
                event.getInventory().setResult(null);
                return;
            }
        }
    }

    /** Le fabricateur répare et assemble comme une grille. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCrafter(CrafterCraftEvent event) {
        if (event.getResult().getType() != TYPE || !(event.getBlock().getState(false) instanceof Crafter crafter)) {
            return;
        }
        for (ItemStack item : crafter.getInventory().getContents()) {
            if (read(item) != null) {
                event.setCancelled(true);
                return;
            }
        }
    }

    /** À l'enclume, un livre ou un second BuildStick serait perdu. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onAnvil(PrepareAnvilEvent event) {
        if (read(event.getInventory().getFirstItem()) != null || read(event.getInventory().getSecondItem()) != null) {
            event.setResult(null);
        }
    }

    /** Le four fond toute pioche en or en une pépite. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSmelt(FurnaceSmeltEvent event) {
        if (read(event.getSource()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onGrindstone(PrepareGrindstoneEvent event) {
        if (read(event.getInventory().getUpperItem()) != null || read(event.getInventory().getLowerItem()) != null) {
            event.setResult(null);
        }
    }
}

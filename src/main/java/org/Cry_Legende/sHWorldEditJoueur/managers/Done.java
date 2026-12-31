package org.Cry_Legende.sHWorldEditJoueur.managers;

import com.bgsoftware.superiorskyblock.api.island.Island;
import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneEditor.Action;
import org.Cry_Legende.sHWorldEditJoueur.utils.Kind;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;

import java.util.BitSet;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

/** Ce qu'il faut pour défaire une action. Elle grandit à chaque fois qu'il s'en fait un morceau. */
final class Done {

    final Action action;
    final Island island;
    /** Les blocs changés, avec ce que chaque position avait avant. */
    final Positions cells;
    /** Un exemplaire du bloc posé, null si rien n'a été posé. */
    final ItemStack template;
    /** Ce qui a été laissé à la place de chaque bloc d'avant : un bloc remplacé peut donner son sens au nouveau. */
    final Map<Kind, Kind> placed;
    /** Objets qu'un bloc enlevé a rendus, par matériau ({@link Kind#cutItems} fois). */
    final Map<Material, List<ItemStack>> returned;
    /** Numéro des blocs dont un autre plugin a remplacé les objets : ils ne se reposent pas. */
    final BitSet lost;
    /** Aucun de ses blocs ne garde quoi que ce soit : elle peut se défaire d'un coup ({@link SwapUndo}). */
    boolean plain;
    /** Ces blocs ne tenaient qu'à ceux d'une autre action ({@link Falls}) : ils reviennent juste après eux, sans se compter. */
    boolean falls;
    /** Pour un modèle ({@link Paste}), où chaque case a son bloc : ce qui a été mis dans chacune. Null pour les autres actions. */
    final Kind[] after;
    /** Pour un modèle déplacé : d'où vient chacun de ces blocs, et comment il a tourné en venant. Null s'il a été copié. */
    final Positions source;
    final Turn turn;
    /** Pour un modèle déplacé : numéro des blocs qu'un autre plugin a fait suivre ({@link Followers}), et la boîte où sont tous ses blocs. */
    final BitSet follow;
    final BoundingBox box;
    /** Pour un modèle copié : les objets que ses blocs rendraient. */
    final Set<Material> items;

    Done(Action action, Island island, Positions cells, ItemStack template, Map<Kind, Kind> placed, Map<Material, List<ItemStack>> returned, BitSet lost, boolean plain) {
        this.action = action;
        this.island = island;
        this.cells = cells;
        this.template = template;
        this.placed = placed;
        this.returned = returned;
        this.lost = lost;
        this.plain = plain;
        after = null;
        source = null;
        turn = null;
        follow = new BitSet();
        box = null;
        items = Set.of();
    }

    /** Un modèle va se poser dans ces cases. Tout fil : le compter sur celui du serveur coûterait autant que ses blocs. */
    Done(Action action, Island island, Positions cells, Kind[] after, Positions source, Turn turn, BitSet follow) {
        this.action = action;
        this.island = island;
        this.cells = cells;
        this.after = after;
        this.source = source;
        this.turn = turn;
        this.follow = follow;
        box = source == null ? null : cells.box();
        template = null;
        placed = Map.of();
        returned = Map.of();
        lost = new BitSet();
        plain = true;
        items = EnumSet.noneOf(Material.class);
        for (int i = 0; source == null && i < cells.size; i++) {
            if (after[i].cutItems > 0) {
                items.addAll(Blocks.paidWith(after[i]));
            }
        }
    }

    /** Pour un modèle : celles de ses cases dont le bloc peut garder quelque chose. */
    long[] tiles() {
        return IntStream.range(0, cells.size).filter(i -> after[i].tile).mapToLong(cells::key).toArray();
    }

    /** Ce bloc-là s'en est allé, et ses objets avec lui. */
    boolean tookDown(Kind before) {
        return ZoneManager.takesDown(action, before, placed.get(before));
    }

    /** Il y est toujours : l'action n'a fait qu'y ajouter le sien. */
    boolean addedTo(Kind before) {
        return template != null && placed.get(before).addsTo(before);
    }

    /** Objets pris pour changer ces cases-là. */
    int price(Positions changed) {
        int price = 0;
        for (int i = 0; template != null && i < changed.size; i++) {
            price += placed.get(changed.kind[i]).cost(changed.kind[i]);
        }
        return price;
    }

    /** La suite de la même action. */
    void add(Done more) {
        int before = cells.size;
        cells.addAll(more.cells);
        placed.putAll(more.placed);
        returned.putAll(more.returned);
        more.lost.stream().forEach(i -> lost.set(before + i));
        plain &= more.plain;
    }

    /** Ses dernières cases, à partir de celle-ci. */
    Done from(int first) {
        return new Done(action, island, cells.only(IntStream.range(first, cells.size).toArray()), template, placed, returned,
            lost.get(first, Math.max(first, lost.length())), plain);
    }

    /** Elle ne va plus que jusqu'à cette case. */
    void cut(int size) {
        cells.size = size;
        lost.clear(size, Math.max(size, lost.length()));
    }
}

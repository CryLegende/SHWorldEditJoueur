package org.Cry_Legende.sHWorldEditJoueur.listeners;

import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneManager;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.List;

/**
 * Suit les blocs des poses qu'on peut encore défaire : un bloc cassé, reposé ou déplacé n'est plus celui de la pose, même
 * si le même bloc revient au même endroit. Sans pose à défaire, chaque événement s'arrête à une seule lecture.
 *
 * <p>Ce qui change un bloc sans événement (explosion, fonte, autre plugin) se voit au moment de défaire : la position ne
 * porte plus le bloc posé.
 */
public class PlacedBlocksListener implements Listener {

    private final ZoneManager manager;

    public PlacedBlocksListener(ZoneManager manager) {
        this.manager = manager;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (manager.hasUndoable()) {
            manager.blockChanged(event.getBlock());
        }
    }

    /**
     * Pose annulée comprise : un plugin peut l'annuler et mettre son propre bloc à la place juste après (tonneau d'objets
     * empilés). Dans tous les cas, le bloc de la pose n'y était déjà plus.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlace(BlockPlaceEvent event) {
        if (manager.hasUndoable()) {
            manager.blockChanged(event.getBlock());
        }
    }

    /** Sable qui tombe ou atterrit, enderman, mouton... */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityChange(EntityChangeBlockEvent event) {
        if (manager.hasUndoable()) {
            manager.blockChanged(event.getBlock());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        moved(event.getBlocks(), event.getDirection());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        moved(event.getBlocks(), event.getDirection());
    }

    /** Sa dernière action ne pourra plus être défaite : rien n'en reste en mémoire. */
    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        manager.forgetUndo(event.getPlayer());
    }

    /** Blocs poussés ou tirés : leur départ et leur arrivée, dans un sens ou dans l'autre. */
    private void moved(List<Block> blocks, BlockFace direction) {
        if (blocks.isEmpty() || !manager.hasUndoable()) {
            return;
        }
        for (Block block : blocks) {
            manager.blockChanged(block);
            manager.blockChanged(block.getRelative(direction));
            manager.blockChanged(block.getRelative(direction.getOppositeFace()));
        }
    }
}

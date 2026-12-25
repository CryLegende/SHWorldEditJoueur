package org.Cry_Legende.sHWorldEditJoueur.managers;

import com.fastasyncworldedit.core.queue.IBatchProcessor;
import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.WorldEditException;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.event.extent.EditSessionEvent;
import com.sk89q.worldedit.extent.AbstractDelegateExtent;
import com.sk89q.worldedit.extent.Extent;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.world.World;
import com.sk89q.worldedit.world.block.BlockState;
import com.sk89q.worldedit.world.block.BlockStateHolder;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.function.IntFunction;

/**
 * Change des blocs un par un, comme le serveur le fait pour un joueur : lui et ses voisins ne reçoivent que ces blocs.
 *
 * <p>FAWE réécrit des chunks entiers, refait la lumière de chacun et des huit autour, puis les renvoie tous à chaque joueur
 * proche : neuf blocs posés au croisement de quatre chunks en renverraient seize, 325 Ko par joueur, contre moins de 1 Ko ainsi.
 *
 * <p>Les journaux qui écoutent WorldEdit (Prism) voient la même chose qu'avec FAWE : une édition au nom du joueur, puis
 * chaque bloc changé. Rien n'entre dans l'historique de FAWE. Thread principal.
 */
final class DirectEdit extends AbstractDelegateExtent {

    private final org.bukkit.World world;
    /** Le même état revient des centaines de fois : traduit une seule. */
    private final Map<Object, BlockData> known = new HashMap<>();

    private DirectEdit(World world) {
        super(world);
        this.world = BukkitAdapter.adapt(world);
    }

    /**
     * Pose {@code block.apply(i)} à chacune des {@code count} premières positions, sans mettre à jour leurs voisins.
     *
     * @return l'erreur éventuelle : les blocs d'avant sont posés, pas les suivants
     */
    static Throwable setBlocks(World world, Player player, Positions positions, int count, IntFunction<BlockState> block) {
        try {
            EditSessionEvent event = new EditSessionEvent(world, BukkitAdapter.adapt(player), -1, EditSession.Stage.BEFORE_HISTORY);
            event.setExtent(new AbstractDelegateExtent(new DirectEdit(world)));
            WorldEdit.getInstance().getEventBus().post(event);
            if (event.isCancelled()) {
                return new IllegalStateException("édition annulée par un autre plugin");
            }
            Extent extent = event.getExtent();
            for (int i = 0; i < count; i++) {
                extent.setBlock(BlockVector3.at(positions.x[i], positions.y[i], positions.z[i]), block.apply(i));
            }
            return null;
        } catch (RuntimeException e) { // WorldEditException comprise
            return e;
        }
    }

    @Override
    public <T extends BlockStateHolder<T>> boolean setBlock(BlockVector3 position, T block) throws WorldEditException {
        return setBlock(position.x(), position.y(), position.z(), block);
    }

    @Override
    public <T extends BlockStateHolder<T>> boolean setBlock(int x, int y, int z, T block) throws WorldEditException {
        BlockData data = known.get(block);
        if (data == null) {
            known.put(block, data = BukkitAdapter.adapt(block));
        }
        world.getBlockAt(x, y, z).setBlockData(data, false);
        return true;
    }

    /** Un journal se place devant : au-dessous, dans le monde, il ne verrait rien passer. */
    @Override
    public Extent addProcessor(IBatchProcessor processor) {
        return processor.construct(this);
    }

    @Override
    public Extent addPostProcessor(IBatchProcessor processor) {
        return processor.construct(this);
    }
}

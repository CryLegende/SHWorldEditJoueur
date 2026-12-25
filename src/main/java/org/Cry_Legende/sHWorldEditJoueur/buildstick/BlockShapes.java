package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneEditor;
import org.Cry_Legende.sHWorldEditJoueur.utils.Kind;
import org.Cry_Legende.sHWorldEditJoueur.utils.LongSet;
import org.Cry_Legende.sHWorldEditJoueur.utils.Reader;
import org.bukkit.Axis;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Orientable;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.logging.Logger;

/**
 * Le sens d'un bloc, et ce qui le relie à ses voisins.
 *
 * <p>Clôtures, murets, vitres et angles d'escalier se relient comme quand on les pose à la main : une zone change ses blocs d'un seul coup, et ne le fait
 * pas d'elle-même. Le calcul est celui du jeu ; s'il change de nom un jour, les blocs restent posés sans se relier.
 */
final class BlockShapes {

    private static final BlockFace[] AROUND = {BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST, BlockFace.UP, BlockFace.DOWN};

    private final Logger logger;
    private Method state, handle, connect, toBukkit;
    private Constructor<?> position;
    private boolean working;

    BlockShapes(Logger logger) {
        this.logger = logger;
        try {
            String cb = Bukkit.getServer().getClass().getPackage().getName();
            state = Class.forName(cb + ".block.data.CraftBlockData").getMethod("getState");
            handle = Class.forName(cb + ".CraftWorld").getMethod("getHandle");
            position = Class.forName("net.minecraft.core.BlockPos").getConstructor(int.class, int.class, int.class);
            toBukkit = Class.forName("net.minecraft.world.level.block.state.BlockBehaviour$BlockStateBase").getMethod("asBlockData");
            for (Method m : Class.forName("net.minecraft.world.level.block.Block").getMethods()) if (m.getName().equals("updateFromNeighbourShapes") && m.getParameterCount() == 3) connect = m;
            working = connect != null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            working = false;
        }
        if (!working) broken("fonction du jeu introuvable");
    }

    private void broken(String why) {
        working = false;
        logger.warning("Clôtures, murets, vitres et escaliers posés par un BuildStick ne se relieront pas à leurs voisins (" + why + ").");
    }

    /**
     * Ce bloc dans le bon sens : comme celui qu'on vise s'il en a un lui aussi, sinon comme à la main.
     *
     * @param side de quel côté du bloc visé il se pose, null : à sa place
     */
    static BlockData oriented(Material m, Block aimed, BlockFace face, Vector point, BlockFace side, Player player) {
        BlockData v = aimed.getBlockData(), d = m.createBlockData();
        // la moitié haute : sous un plafond, ou quand on vise le haut d'un côté
        boolean top = side == BlockFace.DOWN || face.getModY() == 0 && point.getY() - aimed.getY() > 0.5;
        if (d instanceof Slab s) s.setType(v instanceof Slab w && w.getType() != Slab.Type.DOUBLE ? w.getType() : side == null && face == BlockFace.UP || top ? Slab.Type.TOP : Slab.Type.BOTTOM);
        if (d instanceof Stairs s) {
            s.setHalf(v instanceof Stairs w ? w.getHalf() : top ? Bisected.Half.TOP : Bisected.Half.BOTTOM);
            s.setFacing(v instanceof Stairs w ? w.getFacing() : player.getFacing());
        } else if (d instanceof Directional s) {
            BlockFace f = v instanceof Directional w ? w.getFacing() : player.getFacing().getOppositeFace();
            if (s.getFaces().contains(f)) s.setFacing(f);
        }
        if (d instanceof Orientable s) {
            Axis a = v instanceof Orientable w ? w.getAxis() : face.getModY() != 0 ? Axis.Y : face.getModX() != 0 ? Axis.X : Axis.Z;
            if (s.getAxes().contains(a)) s.setAxis(a);
        }
        return d;
    }

    /**
     * Ces cases viennent de changer : elles et celles qui les touchent se relient de nouveau.
     *
     * @param themselves faux si leurs nouveaux blocs ne se relient à rien : seuls leurs voisins comptent
     */
    void connect(World world, long[] cells, boolean themselves) {
        if (!working) return;
        LongSet done = new LongSet(cells.length * 2);
        for (long c : cells) done.add(c);
        Reader reader = new Reader(world);
        for (long c : cells) {
            int x = ZoneEditor.x(c), y = ZoneEditor.y(c), z = ZoneEditor.z(c);
            if (themselves) connect(reader, world, x, y, z);
            // au milieu de la zone, les voisins viennent de changer eux aussi : ils ont leur tour
            for (BlockFace f : AROUND) {
                int vx = x + f.getModX(), vy = y + f.getModY(), vz = z + f.getModZ();
                if (!done.contains(ZoneEditor.pack(vx, vy, vz))) connect(reader, world, vx, vy, vz);
            }
        }
    }

    private void connect(Reader reader, World world, int x, int y, int z) {
        Kind kind = reader.at(x, y, z);
        if (kind == null || !kind.joins || !working) return;
        try {
            BlockData joined = (BlockData) toBukkit.invoke(connect.invoke(null, state.invoke(kind.data), handle.invoke(world), position.newInstance(x, y, z)));
            if (joined.getMaterial() == kind.material && !joined.equals(kind.data)) world.getBlockAt(x, y, z).setBlockData(joined, false);
        } catch (ReflectiveOperationException | RuntimeException e) {
            broken(String.valueOf(e));
        }
    }
}

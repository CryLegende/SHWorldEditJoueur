package org.Cry_Legende.sHWorldEditJoueur.managers;

import org.Cry_Legende.sHWorldEditJoueur.utils.Kind;
import org.Cry_Legende.sHWorldEditJoueur.utils.LongSet;
import org.Cry_Legende.sHWorldEditJoueur.utils.Reader;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bxteam.divinemc.block.BlockBatch;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.function.IntPredicate;
import java.util.logging.Logger;

/**
 * Clôtures, murets, vitres et angles d'escalier se relient comme quand on les pose à la main : une zone change ses blocs d'un seul coup, et ne le fait pas
 * d'elle-même. Le calcul est celui du jeu ; s'il change de nom un jour, les blocs restent posés sans se relier.
 */
final class Joints {

    private static final int[][] AROUND = {{0, 0, -1}, {0, 0, 1}, {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}};

    private final Logger logger;
    private Method state, handle, connect, toBukkit;
    private Constructor<?> position;
    private boolean working;

    Joints(Logger logger) {
        this.logger = logger;
        try {
            String cb = Bukkit.getServer().getClass().getPackage().getName();
            state = Class.forName(cb + ".block.data.CraftBlockData").getMethod("getState");
            handle = Class.forName(cb + ".CraftWorld").getMethod("getHandle");
            position = Class.forName("net.minecraft.core.BlockPos").getConstructor(int.class, int.class, int.class);
            toBukkit = Class.forName("net.minecraft.world.level.block.state.BlockBehaviour$BlockStateBase").getMethod("asBlockData");
            for (Method m : Class.forName("net.minecraft.world.level.block.Block").getMethods()) {
                if (m.getName().equals("updateFromNeighbourShapes") && m.getParameterCount() == 3) connect = m;
            }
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
     * Ces cases viennent de changer : elles et celles qui les touchent se relient de nouveau. Fil principal.
     *
     * @param themselves faux si leurs nouveaux blocs ne se relient à rien : seuls leurs voisins comptent
     */
    void connect(World world, Positions cells, boolean themselves) {
        if (!working) return;
        LongSet done = all(cells, cells.size);
        Reader reader = new Reader(world);
        for (int i = 0; i < cells.size; i++) {
            int x = cells.x[i], y = cells.y[i], z = cells.z[i];
            if (themselves) connect(reader, world, x, y, z);
            // au milieu de la zone, les voisins viennent de changer eux aussi : ils ont leur tour
            for (int[] d : AROUND) {
                if (!done.contains(ZoneEditor.pack(x + d[0], y + d[1], z + d[2]))) connect(reader, world, x + d[0], y + d[1], z + d[2]);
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

    /** Pareil dans un lot, avant que ses {@code count} premières cases ne changent dans le monde. */
    static void connect(BlockBatch batch, Positions cells, int count, boolean themselves) {
        connect(batch, cells, count, i -> themselves);
    }

    /** {@code themselves} : lesquelles de ces cases se relient elles aussi. */
    static void connect(BlockBatch batch, Positions cells, int count, IntPredicate themselves) {
        LongSet done = all(cells, count);
        for (int i = 0; i < count; i++) {
            int x = cells.x[i], y = cells.y[i], z = cells.z[i];
            if (themselves.test(i)) batch.connect(x, y, z);
            for (int[] d : AROUND) {
                int vx = x + d[0], vy = y + d[1], vz = z + d[2], state = batch.peek(vx, vy, vz);
                if (state != BlockBatch.UNKNOWN && Kind.of(state).joins && !done.contains(ZoneEditor.pack(vx, vy, vz))) batch.connect(vx, vy, vz);
            }
        }
    }

    private static LongSet all(Positions cells, int count) {
        LongSet all = new LongSet(count);
        for (int i = 0; i < count; i++) all.add(cells.key(i));
        return all;
    }
}

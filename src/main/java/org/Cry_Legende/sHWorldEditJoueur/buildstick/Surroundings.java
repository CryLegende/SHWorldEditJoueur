package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.Cry_Legende.sHWorldEditJoueur.buildstick.StickSession.Aim;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.WorkZone.Hit;
import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneEditor;
import org.Cry_Legende.sHWorldEditJoueur.utils.Reader;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.List;

/**
 * Le monde devant un joueur, tel qu'une zone en a besoin pour se dessiner. Un objet par geste, sur le fil principal ; aucun chunk ne se charge pour lui.
 *
 * <p>D'un tick à l'autre, une zone regarde presque toujours les mêmes cases : ce qui y était se retient le temps du geste. Ce n'est qu'un dessin, tout se relit
 * avant de changer un bloc.
 *
 * <p>Les blocs de ses chantiers y comptent comme s'ils étaient déjà là : il voit leur image, une zone s'appuie dessus et s'arrête contre eux.
 */
final class Surroundings implements WorkZone.View {

    private static final int KNOWN = 4096;

    /** Ce que pose un chantier qui mélange les blocs : un bloc entier. À part, pour que suivre un regard ne demande pas de serveur. */
    private static final class Plain {
        static final BlockData BLOCK = Material.STONE.createBlockData();
    }

    private final World world;
    private final Reader reader;
    /** Ses chantiers à poser. */
    private final List<Site> planned;
    /** Les dernières cases regardées, chacune à la place que donne sa position, et si elles étaient libres. */
    private final long[] cells = new long[KNOWN];
    private final boolean[] open = new boolean[KNOWN];

    Surroundings(World world, List<Site> planned) {
        this.world = world;
        this.planned = planned;
        reader = new Reader(world);
    }

    /** Le bloc qui viendra là, null : aucun. */
    private BlockData planned(int x, int y, int z) {
        for (Site s : planned) {
            if (s.target().has(x, y, z)) {
                return s.order.block() == null ? Plain.BLOCK : s.order.block();
            }
        }
        return null;
    }

    /** On passe à travers : rien de plein, ni maintenant, ni à venir. */
    boolean passes(Block b) {
        return b.isPassable() && planned(b.getX(), b.getY(), b.getZ()) == null;
    }

    /** Le bloc à venir que touche ce regard, null : aucun, ou un vrai bloc le cache. */
    Aim planned(Location eyes, double reach) {
        double[] eye = WorkZone.eye(eyes), look = WorkZone.look(eyes);
        Hit h = planned.isEmpty() ? null : hit(eye, look, reach);
        int[] c = h == null ? null : WorkZone.cell(eye, look, h, -1);
        BlockData block = h == null ? null : planned(c[0], c[1], c[2]);
        return block == null ? null : new Aim(world.getBlockAt(c[0], c[1], c[2]), face(h), eyes.toVector().add(eyes.getDirection().multiply(h.far())), block);
    }

    private static BlockFace face(Hit h) {
        return switch (h.axis()) {
            case 0 -> h.sign() > 0 ? BlockFace.EAST : BlockFace.WEST;
            case 1 -> h.sign() > 0 ? BlockFace.UP : BlockFace.DOWN;
            default -> h.sign() > 0 ? BlockFace.SOUTH : BlockFace.NORTH;
        };
    }

    @Override
    public boolean free(int x, int y, int z) {
        // jamais 0, la valeur d'une place vide
        long cell = ZoneEditor.pack(x, y, z) + 1;
        int i = (int) (cell * 0x9E3779B97F4A7C15L >>> 52);
        if (cells[i] != cell) {
            cells[i] = cell;
            open[i] = reader.open(x, y, z) && planned(x, y, z) == null;
        }
        return open[i];
    }

    @Override
    public Hit hit(double[] eye, double[] look, double reach) {
        Location from = new Location(world, eye[0], eye[1], eye[2]);
        Vector way = new Vector(look[0], look[1], look[2]);
        return walk(eye, look, reach, (x, y, z, far, axis, sign) -> {
            if (axis >= 0 && planned(x, y, z) != null) {
                return new Hit(far, axis, sign);
            }
            Block b = reader.block(x, y, z);
            if (b == null || b.getType().isAir() || b.isPassable()) {
                return null;
            }
            if (b.getType().isOccluding()) {
                return axis < 0 ? null : new Hit(far, axis, sign);
            }
            // une dalle, une clôture, une vitre : à leur vraie forme
            RayTraceResult r = b.rayTrace(from, way, reach, FluidCollisionMode.NEVER);
            BlockFace f = r == null ? null : r.getHitBlockFace();
            return f == null ? null : new Hit(r.getHitPosition().distance(from.toVector()), axis(f), sign(f));
        });
    }

    static int axis(BlockFace f) {
        return f.getModX() != 0 ? 0 : f.getModY() != 0 ? 1 : 2;
    }

    static int sign(BlockFace f) {
        return f.getModX() + f.getModY() + f.getModZ();
    }

    /** Ce qu'un regard rencontre dans une case ; null : il passe. {@code axis} : la face par où il y entre, -1 dans la case de l'œil. */
    interface Cells {
        Hit at(int x, int y, int z, double far, int axis, int sign);
    }

    /** Suit un regard de case en case, jusqu'à la première qui l'arrête. */
    static Hit walk(double[] eye, double[] look, double reach, Cells cells) {
        int[] c = new int[3], step = new int[3];
        double[] next = new double[3], every = new double[3];
        for (int i = 0; i < 3; i++) {
            c[i] = (int) Math.floor(eye[i]);
            step[i] = look[i] > 0 ? 1 : -1;
            every[i] = Math.abs(look[i]) < 1e-9 ? Double.POSITIVE_INFINITY : 1 / Math.abs(look[i]);
            next[i] = Double.isInfinite(every[i]) ? every[i] : (step[i] > 0 ? c[i] + 1 - eye[i] : eye[i] - c[i]) * every[i];
        }
        double far = 0;
        for (int axis = -1; far <= reach; ) {
            Hit h = cells.at(c[0], c[1], c[2], far, axis, axis < 0 ? 0 : -step[axis]);
            if (h != null) {
                return h.far() <= reach ? h : null;
            }
            axis = next[0] < next[1] ? next[0] < next[2] ? 0 : 2 : next[1] < next[2] ? 1 : 2;
            far = next[axis];
            next[axis] += every[axis];
            c[axis] += step[axis];
        }
        return null;
    }

    // ------------------------------------------------------------------ d'où part une zone

    /**
     * Le bloc plein d'où part une zone quand il vise de l'herbe, une fleur, une torche : le mur où elle s'accroche, ou le sol qui la porte.
     *
     * @return ce qu'il vise, si ce n'est pas une plante ou si rien ne la porte
     */
    Aim behind(Aim a, Location eyes, double reach) {
        if (!a.block().isPassable()) {
            return a;
        }
        RayTraceResult r = world.rayTraceBlocks(eyes, eyes.getDirection(), reach, FluidCollisionMode.NEVER, true);
        Aim back = r == null || r.getHitBlock() == null || r.getHitBlockFace() == null || !r.getHitBlock().getRelative(r.getHitBlockFace()).equals(a.block()) ? null
            : new Aim(r.getHitBlock(), r.getHitBlockFace(), r.getHitPosition());
        BlockData plant = a.block().getBlockData();
        if (back != null && back.face().getModY() == 0 && (plant instanceof MultipleFacing || plant instanceof Directional)) {
            return back;
        }
        Block under = a.block();
        for (int i = 0; i < 3 && under.isPassable() && !under.getType().isAir(); i++) {
            under = under.getRelative(BlockFace.DOWN);
        }
        return !under.isPassable() ? new Aim(under, BlockFace.UP, new Vector(a.point().getX(), under.getY() + top(under), a.point().getZ())) : back != null ? back : a;
    }

    /** Jusqu'où monte ce bloc : 1 s'il est entier. */
    private static double top(Block b) {
        double top = b.getBoundingBox().getMaxY() - b.getY();
        return top > 0 ? top : 1;
    }

    /**
     * Il vise le vide juste à côté d'un bord : le bloc de ce bord, par son dessus.
     *
     * @return null s'il n'y a pas de bord assez près de là où il regarde
     */
    Aim brink(Location eyes, double reach) {
        double[] eye = WorkZone.eye(eyes), look = WorkZone.look(eyes);
        double flat = Math.hypot(look[0], look[2]);
        for (int y = (int) Math.floor(eye[1]); look[1] < -1e-3 && (eye[1] - y) / -look[1] <= reach; y--) {
            double t = (eye[1] - y) / -look[1], x = eye[0] + look[0] * t, z = eye[2] + look[2] * t;
            Aim edge = beside(x, y, z);
            // de loin, un degré suffit à passer trois blocs plus loin : le premier bord en revenant vers lui
            for (double back = BESIDE; edge == null && back < flat * t && Math.atan2(eye[1] - y, flat * t - back) - Math.atan2(eye[1] - y, flat * t) < SLIP; back += 0.5) {
                edge = beside(x - look[0] / flat * back, y, z - look[2] / flat * back);
            }
            if (edge != null) {
                return edge;
            }
        }
        return null;
    }

    /** À moins de tant de blocs d'un bord, ou à tant de radians près, c'est ce bord qu'il vise. */
    private static final double BESIDE = 1.5, SLIP = 0.027;

    /** Le bloc le plus proche de ce point dont le dessus est à cette hauteur, avec de la place par-dessus. */
    private Aim beside(double x, int y, double z) {
        double best = BESIDE;
        Block edge = null;
        for (int bx = (int) Math.floor(x - BESIDE); bx <= x + BESIDE; bx++) {
            for (int bz = (int) Math.floor(z - BESIDE); bz <= z + BESIDE; bz++) {
                double d = Math.hypot(Math.max(0, Math.max(bx - x, x - bx - 1)), Math.max(0, Math.max(bz - z, z - bz - 1)));
                Block b = d < best ? reader.block(bx, y - 1, bz) : null;
                if (b != null && !b.isPassable() && top(b) == 1 && reader.open(bx, y, bz)) {
                    best = d;
                    edge = b;
                }
            }
        }
        return edge == null ? null : new Aim(edge, BlockFace.UP, new Vector(Math.clamp(x, edge.getX(), edge.getX() + 1), y, Math.clamp(z, edge.getZ(), edge.getZ() + 1)));
    }
}

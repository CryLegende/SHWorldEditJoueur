package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.Cry_Legende.sHWorldEditJoueur.buildstick.Placement.Placed;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.StickSession.Aim;
import org.bukkit.Axis;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.FaceAttachable;
import org.bukkit.block.data.Orientable;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/** Dans quel sens un BuildStick met un bloc. Tout fil. */
final class BlockShapes {

    private static final List<BlockFace> AROUND = List.of(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST);
    /** Ceux qui ne tiennent pas seuls : {@link #leans}. */
    private static final Map<Material, Boolean> LEANS = new ConcurrentHashMap<>();

    private final Placement game;

    BlockShapes(Logger logger) {
        game = new Placement(logger);
    }

    /**
     * Posé d'un clic, comme à la main. Un escalier ou une bûche continue le sens de celui qu'on vise : sa rangée, son mur.
     *
     * @return null s'il ne tient pas là
     */
    Placed against(Player who, Material m, Aim a) {
        // un bloc à venir n'est pas encore là : le jeu répond pour la case d'à côté, par la même face
        boolean real = a.planned() == null;
        Placed p = game.working() ? game.of(who, real ? a.block() : a.front(), a.face(), a.point(), m) : null;
        if (p == null) {
            return game.working() ? null : new Placed(turned(m, a, half(a), who.getFacing()), a.open());
        }
        return new Placed(like(p.block(), a.data()), real && p.into());
    }

    /** À la place du bloc visé, quand rien de lui ne dit dans quel sens : un sol reste au même niveau, une dalle prend la moitié visée. */
    BlockData instead(Material m, Aim a, BlockFace facing) {
        return turned(m, a, a.face() == BlockFace.UP || half(a), facing);
    }

    /**
     * Pour prolonger le bloc visé dans son plan. Le même garde son état, une dalle reste au ras de la surface regardée. En haut d'un mur vu de côté, le bloc se
     * pose comme sur le dessus d'un bloc ; plus bas que lui, comme sous un plafond.
     *
     * @param alone comment il se poserait d'un clic, null : il n'y tiendrait pas
     */
    BlockData beside(Player who, Material m, Aim a, Placed alone, BlockFace facing, WorkZone zone) {
        Block b = a.block();
        BlockData v = a.data();
        if (v.getPlacementMaterial() == m && !(v instanceof Slab s && s.getType() == Slab.Type.DOUBLE)) {
            return v;
        }
        boolean above = a.face().getModY() == 0 && zone.max[1] > b.getY();
        if (above || a.face().getModY() == 0 && zone.min[1] < b.getY()) {
            Placed p = against(who, m, new Aim(b, above ? BlockFace.UP : BlockFace.DOWN, new Vector(b.getX() + 0.5, b.getY() + (above ? 1 : 0), b.getZ() + 0.5), a.planned()));
            if (p != null && !p.into()) {
                return p.block();
            }
        }
        if (m.createBlockData() instanceof Slab s) {
            s.setType(v instanceof Slab w && w.getType() != Slab.Type.DOUBLE ? w.getType() : a.face() == BlockFace.UP || a.face() != BlockFace.DOWN && half(a) ? Slab.Type.TOP : Slab.Type.BOTTOM);
            return s;
        }
        return alone != null && !alone.into() ? alone.block() : turned(m, a, half(a), facing);
    }

    /**
     * Une rangée ou un mur d'escaliers, de fours, de citrouilles se tourne en travers de sa longueur, du côté du joueur. À la main, chacun suit le regard : vue de
     * biais, une rangée ferait des dents de scie. Ce qui prolonge un escalier garde son sens, ce qui s'accroche à un mur aussi.
     *
     * @param facing vers où le joueur était tourné quand le jeu a choisi ce sens
     */
    static BlockData across(BlockData d, Aim from, BlockFace facing, WorkZone zone, Location eyes) {
        boolean alongX = zone.side(0) > 1;
        if (alongX == zone.side(2) > 1 || !(d instanceof Directional f) || d instanceof FaceAttachable) {
            return d;
        }
        if (d instanceof Stairs ? from.data() instanceof Stairs : from.face().getModY() == 0) {
            return d;
        }
        double far = alongX ? zone.min[2] + 0.5 - eyes.getZ() : zone.min[0] + 0.5 - eyes.getX();
        if (Math.abs(far) < 0.5) {
            // il est dans l'axe de la rangée : du côté où il penche
            far = alongX ? eyes.getDirection().getZ() : eyes.getDirection().getX();
        }
        BlockFace to = alongX ? far > 0 ? BlockFace.SOUTH : BlockFace.NORTH : far > 0 ? BlockFace.EAST : BlockFace.WEST;
        int now = AROUND.indexOf(f.getFacing()), turns = AROUND.indexOf(to) - AROUND.indexOf(facing);
        if (now < 0 || turns == 0) {
            return d;
        }
        Directional turned = (Directional) d.clone();
        turned.setFacing(AROUND.get(Math.floorMod(now + turns, 4)));
        if (turned instanceof Stairs s) {
            s.setShape(Stairs.Shape.STRAIGHT);
        }
        return turned;
    }

    /** Ce bloc ne tient pas seul dans le vide : un tapis, une torche, un rail. {@code near} : un bloc du monde où l'essayer, tout en haut. */
    boolean leans(Material m, Block near) {
        Boolean known = LEANS.get(m);
        if (known == null) {
            World w = near.getWorld();
            Block top = w.getBlockAt(near.getX(), w.getMaxHeight() - 1, near.getZ());
            if (!top.getType().isAir() || !top.getRelative(BlockFace.DOWN).getType().isAir()) {
                return !m.isSolid();
            }
            LEANS.put(m, known = !m.createBlockData().isSupported(top));
        }
        return known;
    }

    /** Une zone haute de plusieurs blocs se remplit de dalles entières : des moitiés y laisseraient un vide à chaque rangée. */
    static BlockData whole(BlockData d) {
        if (d instanceof Slab s && s.getType() != Slab.Type.DOUBLE) {
            Slab full = (Slab) s.clone();
            full.setType(Slab.Type.DOUBLE);
            return full;
        }
        return d;
    }

    /** Il vise la moitié haute d'un côté. */
    private static boolean half(Aim a) {
        return a.face() == BlockFace.DOWN || a.face().getModY() == 0 && a.point().getY() - a.block().getY() > 0.5;
    }

    private static BlockData like(BlockData d, BlockData v) {
        if (d instanceof Stairs s && v instanceof Stairs w) {
            s.setHalf(w.getHalf());
            s.setFacing(w.getFacing());
        } else if (d instanceof Orientable s && v instanceof Orientable w && s.getAxes().contains(w.getAxis())) {
            s.setAxis(w.getAxis());
        }
        return d;
    }

    /** Sans l'aide du jeu : la moitié et le sens des blocs qui en ont. */
    private static BlockData turned(Material m, Aim a, boolean top, BlockFace facing) {
        BlockData d = m.createBlockData();
        if (d instanceof Slab s) {
            s.setType(top ? Slab.Type.TOP : Slab.Type.BOTTOM);
        } else if (d instanceof Stairs s) {
            s.setHalf(top && a.face() != BlockFace.UP ? Bisected.Half.TOP : Bisected.Half.BOTTOM);
            s.setFacing(facing);
        } else if (d instanceof Directional s && s.getFaces().contains(facing.getOppositeFace())) {
            s.setFacing(facing.getOppositeFace());
        }
        if (d instanceof Orientable s) {
            Axis axis = a.face().getModY() != 0 ? Axis.Y : a.face().getModX() != 0 ? Axis.X : Axis.Z;
            if (s.getAxes().contains(axis)) {
                s.setAxis(axis);
            }
        }
        return like(d, a.data());
    }

    /** Un autre bloc, tourné comme l'était celui-ci. {@code tall} : la zone a plusieurs rangées. */
    static BlockData recast(Material m, BlockData old, boolean tall) {
        BlockData d = like(m.createBlockData(), old);
        if (d instanceof Slab s) {
            s.setType(old instanceof Slab o ? o.getType() : Slab.Type.BOTTOM);
        } else if (!(d instanceof Stairs) && d instanceof Directional s && old instanceof Directional o && s.getFaces().contains(o.getFacing())) {
            s.setFacing(o.getFacing());
        }
        return tall ? whole(d) : d;
    }
}

package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.Cry_Legende.sHWorldEditJoueur.buildstick.Placement.Placed;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.StickSession.Aim;
import org.bukkit.Axis;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Orientable;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.entity.Player;

import java.util.logging.Logger;

/** Dans quel sens un BuildStick met un bloc. Tout fil. */
final class BlockShapes {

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
        boolean into = a.block().isReplaceable();
        Placed p = game.working() ? game.of(who, a.block(), a.face(), a.point(), m) : null;
        if (p == null) {
            return game.working() ? null : new Placed(turned(m, a, half(a), who.getFacing()), into);
        }
        return new Placed(like(p.block(), a.block().getBlockData()), p.into());
    }

    /** À la place du bloc visé, quand rien de lui ne dit dans quel sens : un sol reste au même niveau, une dalle prend la moitié visée. */
    BlockData instead(Material m, Aim a, BlockFace facing) {
        return turned(m, a, a.face() == BlockFace.UP || half(a), facing);
    }

    /**
     * Pour prolonger le bloc visé dans son plan : le même garde son état, une dalle reste au ras de la surface regardée.
     *
     * @param alone comment il se poserait d'un clic, null : il n'y tiendrait pas
     */
    BlockData beside(Material m, Aim a, Placed alone, BlockFace facing) {
        BlockData v = a.block().getBlockData();
        if (v.getPlacementMaterial() == m && !(v instanceof Slab s && s.getType() == Slab.Type.DOUBLE)) {
            return v;
        }
        if (m.createBlockData() instanceof Slab s) {
            s.setType(v instanceof Slab w && w.getType() != Slab.Type.DOUBLE ? w.getType() : a.face() == BlockFace.UP || a.face() != BlockFace.DOWN && half(a) ? Slab.Type.TOP : Slab.Type.BOTTOM);
            return s;
        }
        return alone != null && !alone.into() ? alone.block() : turned(m, a, half(a), facing);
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
        return like(d, a.block().getBlockData());
    }
}

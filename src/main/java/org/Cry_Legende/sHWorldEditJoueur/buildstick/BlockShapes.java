package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.bukkit.Axis;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Orientable;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.util.Vector;


/** Le sens d'un bloc. */
final class BlockShapes {

    private BlockShapes() {
    }

    /**
     * Ce bloc dans le bon sens : comme celui qu'on vise s'il en a un lui aussi, sinon comme à la main.
     *
     * @param side   de quel côté du bloc visé il se pose, null : à sa place
     * @param facing vers où le joueur est tourné
     */
    static BlockData oriented(Material m, Block aimed, BlockFace face, Vector point, BlockFace side, BlockFace facing) {
        BlockData v = aimed.getBlockData(), d = m.createBlockData();
        // la moitié haute : sous un plafond, ou quand on vise le haut d'un côté
        boolean top = side == BlockFace.DOWN || face.getModY() == 0 && point.getY() - aimed.getY() > 0.5;
        if (d instanceof Slab s) s.setType(v instanceof Slab w && w.getType() != Slab.Type.DOUBLE ? w.getType() : side == null && face == BlockFace.UP || top ? Slab.Type.TOP : Slab.Type.BOTTOM);
        if (d instanceof Stairs s) {
            s.setHalf(v instanceof Stairs w ? w.getHalf() : top ? Bisected.Half.TOP : Bisected.Half.BOTTOM);
            s.setFacing(v instanceof Stairs w ? w.getFacing() : facing);
        } else if (d instanceof Directional s) {
            BlockFace f = v instanceof Directional w ? w.getFacing() : facing.getOppositeFace();
            if (s.getFaces().contains(f)) s.setFacing(f);
        }
        if (d instanceof Orientable s) {
            Axis a = v instanceof Orientable w ? w.getAxis() : face.getModY() != 0 ? Axis.Y : face.getModX() != 0 ? Axis.X : Axis.Z;
            if (s.getAxes().contains(a)) s.setAxis(a);
        }
        return d;
    }
}

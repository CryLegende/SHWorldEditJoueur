package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.bukkit.World;
import org.bukkit.block.Block;

/** La place d'un bloc. */
record Cell(int x, int y, int z) {

    static Cell of(Block b) {
        return new Cell(b.getX(), b.getY(), b.getZ());
    }

    Block in(World w) {
        return w.getBlockAt(x, y, z);
    }
}

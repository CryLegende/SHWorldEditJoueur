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

    /** Agrandit cette boîte (le plus petit coin, le plus grand) jusqu'à elle. */
    void stretch(int[] min, int[] max) {
        int[] v = {x, y, z};
        for (int i = 0; i < 3; i++) {
            min[i] = Math.min(min[i], v[i]);
            max[i] = Math.max(max[i], v[i]);
        }
    }
}

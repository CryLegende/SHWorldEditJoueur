package org.Cry_Legende.sHWorldEditJoueur.utils;

import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bxteam.divinemc.block.BlockBatch;

/**
 * Lit les blocs d'une zone, sans jamais charger de chunk. Hors du fil principal aussi : ce qu'il lit là n'est qu'une indication, relue sur le fil principal
 * avant de changer quoi que ce soit.
 *
 * <p>Un objet par parcours, utilisé par un seul fil.
 */
public class Reader {

    private final World world;
    private final int minY, maxY;
    private int chunkX, chunkZ;
    private boolean asked, loaded;

    /** Le plus rapide que ce serveur ait, pour lire toute une zone hors du fil principal. */
    public static Reader of(World world) {
        return Batches.PRESENT ? new Copies(world) : new Reader(world);
    }

    public Reader(World world) {
        this.world = world;
        minY = world.getMinHeight();
        maxY = world.getMaxHeight();
    }

    /** Ce bloc, null hors des hauteurs du monde ou dans un chunk qui n'est pas chargé. */
    public Kind at(int x, int y, int z) {
        return readable(x, y, z) ? Kind.of(world.getBlockAt(x, y, z)) : null;
    }

    /** Lit des copies de morceaux de monde : chacun n'est demandé au serveur qu'une fois. */
    private static final class Copies extends Reader {
        private final BlockBatch copies;

        private Copies(World world) {
            super(world);
            copies = BlockBatch.of(world);
        }

        @Override
        public Kind at(int x, int y, int z) {
            int state = copies.peek(x, y, z);
            return state == BlockBatch.UNKNOWN ? null : Kind.of(state);
        }
    }

    /** Son matériau seulement, plus vite. */
    public Material material(int x, int y, int z) {
        return readable(x, y, z) ? world.getBlockAt(x, y, z).getType() : null;
    }

    /** Un bloc s'y poserait : air, eau, lave, herbe, neige. Faux là où rien ne se lit. */
    public boolean open(int x, int y, int z) {
        return readable(x, y, z) && world.getBlockAt(x, y, z).isReplaceable();
    }

    /** Le bloc du monde, null là où rien ne se lit. */
    public Block block(int x, int y, int z) {
        return readable(x, y, z) ? world.getBlockAt(x, y, z) : null;
    }

    private boolean readable(int x, int y, int z) {
        if (y < minY || y >= maxY) {
            return false;
        }
        int cx = x >> 4, cz = z >> 4;
        if (!asked || cx != chunkX || cz != chunkZ) {
            asked = true;
            chunkX = cx;
            chunkZ = cz;
            loaded = world.isChunkLoaded(cx, cz);
        }
        return loaded;
    }
}

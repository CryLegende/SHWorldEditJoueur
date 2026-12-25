package org.Cry_Legende.sHWorldEditJoueur.utils;

import org.bukkit.Material;
import org.bukkit.World;

/**
 * Lit les blocs d'une zone, sans jamais charger de chunk. Hors du fil principal aussi : ce qu'il lit là n'est qu'une indication, relue sur le fil principal
 * avant de changer quoi que ce soit.
 *
 * <p>Un objet par parcours, utilisé par un seul fil.
 */
public final class Reader {

    private final World world;
    private final int minY, maxY;
    private int chunkX, chunkZ;
    private boolean asked, loaded;

    public Reader(World world) {
        this.world = world;
        minY = world.getMinHeight();
        maxY = world.getMaxHeight();
    }

    /** Ce bloc, null hors des hauteurs du monde ou dans un chunk qui n'est pas chargé. */
    public Kind at(int x, int y, int z) {
        return readable(x, y, z) ? Kind.of(world.getBlockAt(x, y, z)) : null;
    }

    /** Son matériau seulement, plus vite. */
    public Material material(int x, int y, int z) {
        return readable(x, y, z) ? world.getBlockAt(x, y, z).getType() : null;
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

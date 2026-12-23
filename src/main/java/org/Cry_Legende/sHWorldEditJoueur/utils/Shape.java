package org.Cry_Legende.sHWorldEditJoueur.utils;

import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.regions.Region;

import java.util.Locale;

/**
 * Forme d'une pose dans la sélection. Chaque position de la forme est donnée une seule fois : une position donnée deux
 * fois serait payée deux fois.
 */
public enum Shape {

    /** Toute la sélection, dans l'ordre de WorldEdit. */
    FULL,
    /** Ses côtés, sans sol ni plafond, couche par couche en montant. */
    WALLS,
    /** Les blocs qui n'ont rien de la sélection dessous eux : la couche la plus basse d'un cuboïde. */
    FLOOR,
    /** Ses côtés, son sol et son plafond : l'intérieur reste vide. */
    OUTLINE;

    /** Reçoit chaque position de la forme ; faux arrête le parcours. */
    @FunctionalInterface
    public interface Visitor {
        boolean visit(int x, int y, int z);
    }

    /** Nom de la forme dans config.yml et messages.yml. */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Donne à {@code visitor} chaque position de la forme dans la sélection, jusqu'à ce qu'il arrête. */
    public void forEach(Region region, Visitor visitor) {
        // Un cuboïde (presque toutes les sélections) ne parcourt que la forme, pas l'intérieur
        if (this != FULL && region instanceof CuboidRegion) {
            forEachInCuboid(region.getMinimumPoint(), region.getMaximumPoint(), visitor);
            return;
        }
        for (BlockVector3 pt : region) {
            int x = pt.x();
            int y = pt.y();
            int z = pt.z();
            if (contains(region, x, y, z) && !visitor.visit(x, y, z)) {
                return;
            }
        }
    }

    private void forEachInCuboid(BlockVector3 min, BlockVector3 max, Visitor visitor) {
        int topY = this == FLOOR ? min.y() : max.y();
        for (int y = min.y(); y <= topY; y++) {
            boolean layer = this == FLOOR || (this == OUTLINE && (y == min.y() || y == max.y()));
            for (int z = min.z(); z <= max.z(); z++) {
                // Une rangée du bord (ou d'une couche pleine) est entière, les autres n'ont que leurs deux bouts
                boolean row = layer || z == min.z() || z == max.z();
                int step = row ? 1 : Math.max(1, max.x() - min.x());
                for (int x = min.x(); x <= max.x(); x += step) {
                    if (!visitor.visit(x, y, z)) {
                        return;
                    }
                }
            }
        }
    }

    /** La position, prise dans la sélection, fait-elle partie de la forme ? */
    private boolean contains(Region region, int x, int y, int z) {
        return switch (this) {
            case FULL -> true;
            case FLOOR -> !region.contains(x, y - 1, z);
            case WALLS -> onSide(region, x, y, z);
            case OUTLINE -> onSide(region, x, y, z) || !region.contains(x, y - 1, z) || !region.contains(x, y + 1, z);
        };
    }

    private static boolean onSide(Region region, int x, int y, int z) {
        return !region.contains(x - 1, y, z) || !region.contains(x + 1, y, z)
            || !region.contains(x, y, z - 1) || !region.contains(x, y, z + 1);
    }
}

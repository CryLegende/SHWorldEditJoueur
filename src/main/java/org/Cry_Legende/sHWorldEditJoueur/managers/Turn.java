package org.Cry_Legende.sHWorldEditJoueur.managers;

import org.Cry_Legende.sHWorldEditJoueur.utils.Kind;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.structure.Mirror;
import org.bukkit.block.structure.StructureRotation;

/**
 * Comment un modèle est tourné : retourné ou non d'ouest en est, comme dans un miroir, puis tourné de tant de quarts de tour vers la droite. Ses blocs tournent
 * avec lui : un escalier garde sa pente, une porte sa charnière. Tout fil.
 */
public record Turn(int quarters, boolean flipped) {

    public static final Turn NONE = new Turn(0, false);
    private static final StructureRotation[] ROTATIONS = {StructureRotation.NONE, StructureRotation.CLOCKWISE_90, StructureRotation.CLOCKWISE_180, StructureRotation.COUNTERCLOCKWISE_90};

    /** Un quart de tour de plus vers la droite. */
    public Turn right() {
        return new Turn(quarters + 1 & 3, flipped);
    }

    /** Retourné tel qu'on le voit maintenant : d'ouest en est, ou du nord au sud. */
    public Turn flip(boolean eastWest) {
        return new Turn((eastWest ? 4 : 6) - quarters & 3, !flipped);
    }

    /** Ce qui le remet comme avant. */
    Turn back() {
        return flipped ? this : new Turn(-quarters & 3, false);
    }

    /** Sa largeur et sa profondeur se sont échangées. */
    public boolean across() {
        return (quarters & 1) != 0;
    }

    /** Où va la colonne {@code x, z} d'une boîte de cette largeur et de cette profondeur. */
    int x(int x, int z, int sx, int sz) {
        int w = flipped ? sx - 1 - x : x;
        return switch (quarters) {
            case 0 -> w;
            case 1 -> sz - 1 - z;
            case 2 -> sx - 1 - w;
            default -> z;
        };
    }

    int z(int x, int z, int sx, int sz) {
        int w = flipped ? sx - 1 - x : x;
        return switch (quarters) {
            case 0 -> z;
            case 1 -> w;
            case 2 -> sz - 1 - z;
            default -> sx - 1 - w;
        };
    }

    Kind of(Kind block) {
        if (equals(NONE)) {
            return block;
        }
        BlockData turned = block.data.clone();
        if (flipped) {
            turned.mirror(Mirror.FRONT_BACK);
        }
        turned.rotate(ROTATIONS[quarters]);
        return Kind.of(turned);
    }
}

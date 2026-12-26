package org.Cry_Legende.sHWorldEditJoueur.utils;

import org.bukkit.block.data.BlockData;
import org.bxteam.divinemc.block.BlockBatch;

/**
 * Les lots de blocs de notre serveur (DivineMC, {@link BlockBatch}) : des blocs se lisent et se préparent sur un autre fil, puis changent tous d'un coup. Un
 * Paper ordinaire n'en a pas, les blocs y changent un par un : à regarder avant de nommer une de leurs classes.
 */
public final class Batches {

    public static final boolean PRESENT = present();

    private Batches() {
    }

    private static boolean present() {
        try {
            Class.forName("org.bxteam.divinemc.block.ServerBlockBatchProvider", false, Batches.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    /** Le numéro de cet état, -1 sans les lots. */
    static int stateOf(BlockData data) {
        return PRESENT ? BlockBatch.stateOf(data) : -1;
    }

    /** Un lot peut le poser et l'enlever : il n'a ni contenu ni autre donnée que son état. */
    static boolean isPlain(int state) {
        return PRESENT && BlockBatch.isPlain(state);
    }

    static BlockData dataOf(int state) {
        return BlockBatch.dataOf(state);
    }

    static int states() {
        return PRESENT ? BlockBatch.states() : 0;
    }
}

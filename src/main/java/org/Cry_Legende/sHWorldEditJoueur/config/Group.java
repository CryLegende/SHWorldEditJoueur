package org.Cry_Legende.sHWorldEditJoueur.config;

import org.Cry_Legende.sHWorldEditJoueur.utils.Common;

/**
 * Un groupe de config.yml.
 *
 * @param name      sa clé dans le fichier : un joueur y est avec la permission shworldeditjoueur.group.&lt;clé&gt;
 * @param priority  de deux groupes, un joueur reçoit celui qui a la plus haute
 * @param maxBlocks blocs changés au plus en une action, 0 : pas de limite
 */
public record Group(String name, int priority, int maxBlocks) {

    /** Blocs que ce groupe peut changer en une action ; {@link Integer#MAX_VALUE} sans limite. */
    public int limit() {
        return maxBlocks > 0 ? maxBlocks : Integer.MAX_VALUE;
    }

    /** La limite telle qu'on l'écrit au joueur : « 1 000 », ou « ∞ » sans limite. */
    public String limitText() {
        return maxBlocks > 0 ? Common.number(maxBlocks) : "∞";
    }
}

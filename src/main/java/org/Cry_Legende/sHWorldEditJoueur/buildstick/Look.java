package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.bukkit.Material;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Les couleurs d'une zone à l'écran.
 *
 * <p>Un voile cache le verre, la glace et l'eau qu'il entoure, déjà là ou à venir. Celle qu'il dessine en a un : elle ne dure pas. Ce qui reste devant ses yeux, un
 * chantier ou le modèle qu'il tient, n'a que des arêtes de la couleur de son geste.
 *
 * @param veil  la couleur du voile (transparence, rouge, vert, bleu), 0 : elle n'en a pas
 * @param edges la couleur de ses arêtes, {@code lit} : de celles qui sont allumées
 */
record Look(int veil, Material edges, Material lit) {

    private static final Pattern VEIL = Pattern.compile("#?([0-9a-fA-F]{6})\\s+(\\d{1,3})\\s*%?");

    /** Un voile écrit « #RRVVBB 30 » : sa couleur, puis à quel point il cache ce qui est derrière, en %. Null si ce n'en est pas un. */
    static Integer veil(String text) {
        Matcher m = VEIL.matcher(text == null ? "" : text.strip());
        if (!m.matches()) {
            return null;
        }
        int hides = Math.round(Math.min(Integer.parseInt(m.group(2)), 100) * 2.55f);
        return hides == 0 ? 0 : hides << 24 | Integer.parseInt(m.group(1), 16);
    }

    /** La même, dont les arêtes s'allument de cette couleur. */
    Look lit(Material lit) {
        return new Look(veil, edges, lit);
    }
}

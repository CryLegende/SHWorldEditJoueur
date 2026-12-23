package org.Cry_Legende.sHWorldEditJoueur.managers;

/**
 * Combien de blocs un remplacement peut faire avant qu'il manque quelque chose, et ce qui manque. Calcul seul : rien
 * n'est pris ni donné ici.
 *
 * @param count blocs à remplacer, les premiers de la liste
 * @param stop  ce qui empêche d'en faire plus, {@link Stop#NONE} si toute la liste passe
 */
record ReplacePlan(int count, Stop stop) {

    enum Stop {
        NONE,
        /** Le joueur n'a pas plus de blocs à poser. */
        BLOCKS,
        /** Il n'a pas l'argent pour un bloc de plus. */
        MONEY,
        /** Les objets rendus par un bloc de plus ne tiendraient pas chez lui. */
        ROOM
    }

    /**
     * Le remplacement se fait en une fois : les blocs à poser sortent tous de l'inventaire, puis les objets des blocs
     * enlevés y entrent. Seul compte donc l'inventaire à la fin : le plus grand nombre de blocs dont les objets
     * tiennent, sachant que chaque pile de blocs à poser entièrement prise libère sa case.
     *
     * @param returned      objets rendus par chaque bloc enlevé, dans l'ordre du remplacement
     * @param owned         blocs à poser que le joueur possède, autres pages d'inventaire comprises
     * @param worn          piles de ce bloc dans l'inventaire porté, dans l'ordre où elles sont prises (le reste vient
     *                      des autres pages, prises ensuite)
     * @param placedStack   taille d'une pile du bloc à poser
     * @param returnedStack taille d'une pile des objets rendus
     * @param room          objets rendus que le joueur peut recevoir avant de commencer
     * @param money         argent du joueur
     * @param price         prix d'un bloc remplacé
     */
    static ReplacePlan of(int[] returned, int owned, int[] worn, int placedStack, int returnedStack, long room,
                          double money, double price) {
        int fits = 0;
        int stack = 0;
        int leftInStack = worn.length > 0 ? worn[0] : 0;
        int fromPages = 0;
        int i = 0;
        Stop stop = Stop.NONE;
        for (; i < returned.length; i++) {
            if (i >= owned) {
                stop = Stop.BLOCKS;
                break;
            }
            if ((i + 1) * price > money) {
                stop = Stop.MONEY;
                break;
            }
            if (stack < worn.length) {
                if (--leftInStack <= 0) {
                    room += returnedStack;
                    stack++;
                    leftInStack = stack < worn.length ? worn[stack] : 0;
                }
            } else if (++fromPages % placedStack == 0) {
                // Aucune pile ne dépasse placedStack : en prendre autant dans les pages y vide au moins une case
                room += returnedStack;
            }
            room -= returned[i];
            if (room >= 0) {
                fits = i + 1;
            }
        }
        return fits == i ? new ReplacePlan(i, stop) : new ReplacePlan(fits, Stop.ROOM);
    }
}

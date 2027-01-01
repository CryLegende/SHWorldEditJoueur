package org.Cry_Legende.sHWorldEditJoueur.buildstick;

/**
 * À quelle distance se tient le modèle qu'un joueur porte. Un bloc visé l'attire contre lui ; dans le vide, il reste à la distance où il était, et bouge comme le
 * regard. Un trou, ou un bloc lointain croisé en tournant la tête, ne l'envoie pas au fond : il faut que le regard y reste un instant.
 *
 * @param far   cette distance, en blocs
 * @param since depuis quand il voit bien plus loin que lui (ns), 0 : le modèle est là où il regarde
 * @param fresh il n'a encore rien regardé avec ce modèle : où qu'il vise, le modèle y va
 */
record Follow(double far, long since, boolean fresh) {

    /** Bien plus loin : plus que tant de fois la distance, et tant de blocs. */
    private static final double TIMES = 1.6, MORE = 3;
    /** Un instant (ms). */
    static final int WAIT = 250;

    /** Il se tient déjà là. */
    static Follow at(double far) {
        return new Follow(far, 0, false);
    }

    /** Il vient d'être pris dans la fenêtre : il n'était encore nulle part. */
    static Follow ahead(double far) {
        return new Follow(far, 0, true);
    }

    /** Après ce regard. {@code there} : à quelle distance serait le modèle contre le bloc visé, infini s'il ne vise rien. */
    Follow next(double there, long now) {
        if (there == Double.POSITIVE_INFINITY) {
            return at(far);
        }
        if (!fresh && there > far * TIMES + MORE && (since == 0 || now - since < WAIT * 1_000_000L)) {
            return new Follow(far, since == 0 ? now : since, false);
        }
        return at(there);
    }

    /** Il vise un bloc bien plus loin, et le modèle attend de savoir s'il le veut là-bas. */
    boolean waits() {
        return since != 0;
    }
}

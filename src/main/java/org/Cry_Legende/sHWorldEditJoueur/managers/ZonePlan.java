package org.Cry_Legende.sHWorldEditJoueur.managers;

import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneEditor.Stop;

import java.util.BitSet;
import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;

/**
 * Jusqu'où une tranche va dans sa liste de blocs, et ce qui l'arrête. Calcul seul : rien n'est pris ni donné ici.
 *
 * <p>Tout se fait en une fois : les objets posés sortent tous de l'inventaire, puis ceux des blocs enlevés y entrent. Seul
 * compte donc l'inventaire à la fin.
 *
 * @param count blocs à changer, les premiers de la liste
 * @param stop  ce qui empêche d'en changer plus, {@link Stop#NONE} si toute la liste passe
 */
record ZonePlan(int count, Stop stop) {

    /**
     * Objet rendu par un bloc enlevé.
     *
     * @param kind   sa sorte, un numéro dans {@link Room}
     * @param amount combien le bloc en rend
     */
    record Drop(int kind, int amount) {
    }

    /**
     * Ce que le joueur pose.
     *
     * @param owned    objets qu'il possède, autres pages d'inventaire comprises
     * @param worn     ses piles dans l'inventaire porté, dans l'ordre où elles sont prises (le reste vient des autres pages)
     * @param stack    taille d'une pile
     * @param kind     la sorte de cet objet parmi les objets rendus (pierre remplacée par de la pierre taillée : elle est
     *                 posée et rendue), -1 s'il n'est pas rendu
     */
    record Supply(int owned, int[] worn, int stack, int kind) {
        static final Supply NONE = new Supply(0, new int[0], 64, -1);
    }

    /**
     * Ce que le joueur peut recevoir avant de commencer.
     *
     * @param empty   cases vides, autres pages comprises
     * @param partial pour chaque sorte d'objet, ce qui tient encore dans ses piles déjà entamées
     * @param stack   pour chaque sorte d'objet, la taille d'une pile
     */
    record Room(int empty, int[] partial, int[] stack) {
        static final Room NONE = new Room(0, new int[0], new int[0]);
    }

    /**
     * @param blocks   blocs de la liste
     * @param withNext blocs qui ne changent qu'avec le suivant de la liste (les deux moitiés d'une porte)
     * @param limit    blocs que le joueur peut changer en une action
     * @param cost     objets pris pour chaque bloc de la liste : 0 quand rien n'est posé, 2 pour une dalle double, 1 pour en compléter une
     * @param drops    objets rendus par chaque bloc de la liste
     */
    static ZonePlan of(int blocks, BitSet withNext, int limit, Supply supply, IntUnaryOperator cost, IntFunction<Drop[]> drops, Room room) {
        // Pour chaque sorte d'objet, ce qui tient encore dans ses piles, et les cases vides qu'elle a prises
        int[] space = room.partial().clone();
        int[] opened = new int[space.length];
        int openedInAll = 0;
        int empty = room.empty();
        int[] worn = supply.worn();
        int pile = 0;
        int leftInPile = worn.length > 0 ? worn[0] : 0;
        int fromPages = 0;
        long needed = 0;
        int fits = 0;
        int i = 0;
        Stop stop = Stop.NONE;
        for (; i < blocks; i++) {
            if (i >= limit) {
                stop = Stop.LIMIT;
                break;
            }
            int price = cost.applyAsInt(i);
            if (needed + price > supply.owned()) {
                stop = Stop.BLOCKS;
                break;
            }
            needed += price;
            for (int taken = 0; taken < price; taken++) {
                if (pile < worn.length) {
                    if (supply.kind() >= 0) space[supply.kind()]++;
                    if (--leftInPile <= 0) {
                        // Pile finie : sa case redevient vide, elle n'est plus une pile entamée
                        empty++;
                        if (supply.kind() >= 0) space[supply.kind()] -= supply.stack();
                        pile++;
                        leftInPile = pile < worn.length ? worn[pile] : 0;
                    }
                } else if (++fromPages % supply.stack() == 0) {
                    // Aucune pile ne dépasse cette taille : en prendre autant dans les pages y vide au moins une case
                    empty++;
                }
            }
            if (supply.kind() >= 0) {
                openedInAll += settle(supply.kind(), space, opened, room.stack());
            }
            for (Drop drop : drops.apply(i)) {
                space[drop.kind()] -= drop.amount();
                openedInAll += settle(drop.kind(), space, opened, room.stack());
            }
            if (openedInAll <= empty && !withNext.get(i)) {
                fits = i + 1;
            }
        }
        // Il reste de la place mais le dernier bloc va avec le suivant : c'est la limite qui tombe entre les deux
        return fits == i || openedInAll <= empty ? new ZonePlan(fits, stop) : new ZonePlan(fits, Stop.ROOM);
    }

    /**
     * Donne à cette sorte d'objet les cases vides qu'il lui faut pour tout ce qu'elle a reçu, et reprend celles dont elle n'a
     * plus besoin.
     *
     * @return les cases prises en plus, négatif si elle en laisse
     */
    private static int settle(int kind, int[] space, int[] opened, int[] stack) {
        int slots = space[kind] < 0 ? (stack[kind] - 1 - space[kind]) / stack[kind]
            : -Math.min(opened[kind], space[kind] / stack[kind]);
        space[kind] += slots * stack[kind];
        opened[kind] += slots;
        return slots;
    }
}

package org.Cry_Legende.sHWorldEditJoueur.managers;

import org.Cry_Legende.sHWorldEditJoueur.managers.ReplacePlan.Stop;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ReplacePlanTest {

    private static final double PRICE = 68;
    private static final double RICH = 1_000_000;

    private static int[] each(int blocks, int returned) {
        int[] all = new int[blocks];
        Arrays.fill(all, returned);
        return all;
    }

    private static ReplacePlan plan(int[] returned, int owned, int[] worn, long room, double money) {
        return ReplacePlan.of(returned, owned, worn, 64, 64, room, money, PRICE);
    }

    @Test
    void everythingFits() {
        assertEquals(new ReplacePlan(100, Stop.NONE), plan(each(100, 1), 128, new int[]{64, 64}, 640, RICH));
    }

    @Test
    void stopsAtTheLastBlockOwned() {
        assertEquals(new ReplacePlan(30, Stop.BLOCKS), plan(each(100, 1), 30, new int[]{30}, 640, RICH));
        assertEquals(new ReplacePlan(0, Stop.BLOCKS), plan(each(100, 1), 0, new int[0], 640, RICH));
    }

    @Test
    void stopsAtTheLastBlockPaid() {
        assertEquals(new ReplacePlan(10, Stop.MONEY), plan(each(100, 1), 128, new int[]{64, 64}, 640, 10 * PRICE));
        assertEquals(new ReplacePlan(9, Stop.MONEY), plan(each(100, 1), 128, new int[]{64, 64}, 640, 10 * PRICE - 1));
        assertEquals(new ReplacePlan(0, Stop.MONEY), plan(each(100, 1), 128, new int[]{64, 64}, 640, 0));
    }

    @Test
    void stopsWhenTheOldBlocksNoLongerFit() {
        // 10 places libres et aucune pile vidée en entier
        assertEquals(new ReplacePlan(10, Stop.ROOM), plan(each(50, 1), 64, new int[]{64}, 10, RICH));
        // Quatre boules d'argile par bloc
        assertEquals(new ReplacePlan(2, Stop.ROOM), plan(each(50, 4), 64, new int[]{64}, 10, RICH));
        assertEquals(new ReplacePlan(0, Stop.ROOM), plan(each(50, 1), 64, new int[]{64}, 0, RICH));
    }

    @Test
    void anEmptiedStackMakesRoomForTheOldBlocks() {
        // Inventaire plein : la pile de 64 blocs posés laisse sa case aux 64 blocs enlevés
        assertEquals(new ReplacePlan(64, Stop.NONE), plan(each(64, 1), 64, new int[]{64}, 0, RICH));
        // 100 blocs à remplacer : les 64 premiers tiennent, pas le 65e
        assertEquals(new ReplacePlan(64, Stop.ROOM), plan(each(100, 1), 128, new int[]{64, 64}, 0, RICH));
        assertEquals(new ReplacePlan(128, Stop.NONE), plan(each(128, 1), 128, new int[]{64, 64}, 0, RICH));
    }

    @Test
    void blocksTakenFromOtherPagesFreeTheirSlotsToo() {
        // 64 sur soi, 640 dans les autres pages, tout le reste plein
        assertEquals(new ReplacePlan(704, Stop.NONE), plan(each(704, 1), 704, new int[]{64}, 0, RICH));
    }

    @Test
    void blocksThatGiveNothingNeedNoRoom() {
        assertEquals(new ReplacePlan(50, Stop.NONE), plan(each(50, 0), 64, new int[]{64}, 0, RICH));
    }

    @Test
    void freeForAGroupWithoutPrice() {
        assertEquals(new ReplacePlan(50, Stop.NONE), ReplacePlan.of(each(50, 1), 64, new int[]{64}, 64, 64, 640, 0, 0));
    }
}

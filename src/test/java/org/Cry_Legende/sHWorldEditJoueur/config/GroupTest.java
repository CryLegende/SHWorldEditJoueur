package org.Cry_Legende.sHWorldEditJoueur.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** max-blocks: 0 veut dire « pas de limite », pour /place comme pour /cut. */
class GroupTest {

    @Test
    void zeroMeansNoLimitEverywhere() {
        Group unlimited = new Group("staff", 9, 0, 0, 0);
        assertEquals(Integer.MAX_VALUE, unlimited.limit());
        assertEquals("∞", unlimited.limitText());
    }

    @Test
    void aLimitIsWrittenLikeAPlayerReadsIt() {
        Group vip = new Group("vip", 2, 1000, 32, 32);
        assertEquals(1000, vip.limit());
        assertEquals("1 000", vip.limitText());
    }
}

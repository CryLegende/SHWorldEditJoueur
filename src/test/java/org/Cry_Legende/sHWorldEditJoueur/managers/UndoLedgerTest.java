package org.Cry_Legende.sHWorldEditJoueur.managers;

import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Une façon de dupliquer des blocs ou de l'argent avec [Défaire] par test. */
class UndoLedgerTest {

    private static final UUID WORLD = UUID.randomUUID();
    private static final UUID NETHER = UUID.randomUUID();
    private static final UUID ALICE = UUID.randomUUID();
    private static final UUID BOB = UUID.randomUUID();

    private final UndoLedger<String> ledger = new UndoLedger<>();

    private static long at(int x) {
        return Positions.pack(x, 64, 0);
    }

    private UndoLedger.Pose<String> place(UUID owner, int... xs) {
        long[] positions = new long[xs.length];
        for (int i = 0; i < xs.length; i++) positions[i] = at(xs[i]);
        return ledger.record(owner, WORLD, positions, "pierre");
    }

    @Test
    void untouchedPoseComesBackWhole() {
        UndoLedger.Pose<String> pose = place(ALICE, 0, 1, 2);
        assertArrayEquals(new int[]{0, 1, 2}, ledger.claim(pose));
        assertEquals(0, ledger.trackedBlocks());
        assertTrue(ledger.isEmpty());
    }

    @Test
    void secondClickGetsNothing() {
        UndoLedger.Pose<String> pose = place(ALICE, 0, 1);
        assertNotNull(ledger.claim(pose));
        assertNull(ledger.claim(pose), "deux clics rendraient deux fois les blocs et l'argent");
        assertNull(ledger.find(ALICE, pose.id));
    }

    @Test
    void twoClicksAtTheSameTime() throws InterruptedException {
        for (int round = 0; round < 200; round++) {
            UndoLedger.Pose<String> pose = place(ALICE, 0, 1, 2, 3);
            CountDownLatch start = new CountDownLatch(1);
            AtomicInteger given = new AtomicInteger();
            Thread[] clicks = new Thread[4];
            for (int i = 0; i < clicks.length; i++) {
                clicks[i] = new Thread(() -> {
                    try {
                        start.await();
                    } catch (InterruptedException e) {
                        return;
                    }
                    int[] still = ledger.claim(pose);
                    if (still != null) given.addAndGet(still.length);
                });
                clicks[i].start();
            }
            start.countDown();
            for (Thread click : clicks) click.join();
            assertEquals(4, given.get());
        }
    }

    @Test
    void brokenThenPutBackByHand() {
        UndoLedger.Pose<String> pose = place(ALICE, 0, 1, 2);
        ledger.touch(WORLD, at(1));   // casse : le joueur a déjà l'objet
        ledger.touch(WORLD, at(1));   // même bloc reposé à la main au même endroit
        assertArrayEquals(new int[]{0, 2}, ledger.claim(pose));
    }

    @Test
    void pushedByAPiston() {
        // 0 1 2 poussés d'une case : 1 et 2 portent encore de la pierre, mais ce n'est plus la même
        UndoLedger.Pose<String> pose = place(ALICE, 0, 1, 2);
        for (int x = 0; x <= 2; x++) {
            ledger.touch(WORLD, at(x));
            ledger.touch(WORLD, at(x + 1));
        }
        assertArrayEquals(new int[0], ledger.claim(pose));
    }

    @Test
    void samePlaceFilledByAnotherPlayer() {
        UndoLedger.Pose<String> alice = place(ALICE, 0, 1);
        // Le bloc 1 a disparu sans événement (explosion), Bob l'a rempli avec son propre /place
        UndoLedger.Pose<String> bob = place(BOB, 1, 2);
        assertArrayEquals(new int[]{0}, ledger.claim(alice));
        assertArrayEquals(new int[]{0, 1}, ledger.claim(bob), "les blocs de Bob ne sont rendus qu'à Bob");
    }

    @Test
    void onlyTheLastPlaceOfAPlayer() {
        UndoLedger.Pose<String> first = place(ALICE, 0, 1);
        UndoLedger.Pose<String> second = place(ALICE, 5);
        assertNull(ledger.claim(first));
        assertNull(ledger.find(ALICE, first.id), "l'ancien bouton du chat ne défait pas la nouvelle pose");
        assertSame(second, ledger.find(ALICE, second.id));
        assertSame(second, ledger.find(ALICE, 0));
        assertEquals(1, ledger.trackedBlocks());
    }

    @Test
    void samePlaceAgainByTheSamePlayer() {
        // Pose, blocs retirés sans événement, nouvelle pose au même endroit : une seule pose les rend
        UndoLedger.Pose<String> first = place(ALICE, 0, 1);
        UndoLedger.Pose<String> second = place(ALICE, 0, 1);
        assertNull(ledger.claim(first));
        assertArrayEquals(new int[]{0, 1}, ledger.claim(second));
    }

    @Test
    void expiredOrGone() {
        UndoLedger.Pose<String> pose = place(ALICE, 0, 1);
        ledger.forget(ALICE, pose.id);
        assertNull(ledger.claim(pose));
        UndoLedger.Pose<String> other = place(ALICE, 0, 1);
        ledger.forget(ALICE, 0);
        assertNull(ledger.claim(other));
        assertEquals(0, ledger.trackedBlocks());
    }

    @Test
    void endOfDelayOfAnOldPoseKeepsTheNewOne() {
        UndoLedger.Pose<String> first = place(ALICE, 0);
        UndoLedger.Pose<String> second = place(ALICE, 1);
        ledger.forget(ALICE, first.id);
        assertArrayEquals(new int[]{0}, ledger.claim(second));
    }

    @Test
    void othersCannotUndoIt() {
        UndoLedger.Pose<String> pose = place(ALICE, 0);
        assertNull(ledger.find(BOB, pose.id));
        assertNull(ledger.find(BOB, 0));
    }

    @Test
    void lookingAtAPoseDoesNotTakeIt() {
        UndoLedger.Pose<String> pose = place(ALICE, 0, 1, 2);
        ledger.touch(WORLD, at(1));
        assertArrayEquals(new int[]{0, 2}, ledger.still(pose));
        assertArrayEquals(new int[]{0, 2}, ledger.still(pose));
        assertArrayEquals(new int[]{0, 2}, ledger.claim(pose), "regarder ne prend rien");
        assertArrayEquals(new int[0], ledger.still(pose));
    }

    @Test
    void sameCoordinatesInAnotherWorld() {
        UndoLedger.Pose<String> pose = place(ALICE, 0);
        ledger.touch(NETHER, at(0));
        assertArrayEquals(new int[]{0}, ledger.claim(pose));
    }

    @Test
    void oneNumberPerBlockOfAnIsland() {
        assertTrue(Positions.pack(-1, 64, 0) != Positions.pack(0, 64, -1));
        assertTrue(Positions.pack(0, -64, 0) != Positions.pack(0, 64, 0));
        assertTrue(Positions.pack(100_000, 319, -100_000) != Positions.pack(100_000, 318, -100_000));
        assertTrue(Positions.pack(1, 0, 0) != Positions.pack(0, 0, 1));
    }
}

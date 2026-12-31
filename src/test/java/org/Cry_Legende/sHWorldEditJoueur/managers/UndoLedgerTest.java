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

/** Une façon de dupliquer des blocs en défaisant, par test. */
class UndoLedgerTest {

    private static final UUID WORLD = UUID.randomUUID();
    private static final UUID NETHER = UUID.randomUUID();
    private static final UUID ALICE = UUID.randomUUID();
    private static final UUID BOB = UUID.randomUUID();

    private final UndoLedger<String> ledger = new UndoLedger<>(Runnable::run);

    private static long at(int x) {
        return Positions.pack(x, 64, 0);
    }

    private UndoLedger.Pose<String> place(UUID owner, int... xs) {
        return ledger.record(owner, WORLD, places(xs), "pierre", false);
    }

    /** La suite de sa pose précédente : une zone remplie en plusieurs clics. */
    private UndoLedger.Pose<String> goOn(UUID owner, int... xs) {
        return ledger.record(owner, WORLD, places(xs), "pierre", true);
    }

    /** Défait toute la pose : les blocs encore à elle, null si elle n'est plus défaisable. */
    private int[] take(UndoLedger.Pose<String> pose) {
        int[] still = ledger.still(pose, 0);
        return ledger.claim(pose, 0) ? still : null;
    }

    private static long[] places(int... xs) {
        return java.util.Arrays.stream(xs).mapToLong(UndoLedgerTest::at).toArray();
    }

    /** Une grande zone se pose en plusieurs tranches, et se défait d'un coup. */
    @Test
    void aPoseMadeInSlicesIsOnePose() {
        UndoLedger.Pose<String> pose = place(ALICE, 0, 1);
        ledger.extend(pose, places(2, 3));
        ledger.touch(WORLD, at(2));
        assertSame(pose, ledger.find(ALICE, 0));
        assertEquals(4, ledger.size(pose));
        assertArrayEquals(new int[]{0, 1, 3}, take(pose));
        assertEquals(0, ledger.trackedBlocks());
    }

    /** Une torche posée contre un de ses blocs se regarde quand elle se défait ; une autre, plus loin ou contre une pose oubliée, non. */
    @Test
    void whatWasHungSinceIsKnown() {
        UndoLedger.Pose<String> wall = place(ALICE, 0, 1), more = goOn(ALICE, 2);
        ledger.hang(WORLD, 0, 65, 0);
        ledger.hang(WORLD, 2, 64, 1);
        ledger.hang(WORLD, 9, 64, 0);
        ledger.hang(NETHER, 0, 63, 0);
        assertArrayEquals(new long[]{Positions.pack(0, 65, 0), Positions.pack(2, 64, 1)}, java.util.Arrays.stream(ledger.hung(more)).sorted().toArray());
        assertArrayEquals(new long[]{Positions.pack(0, 65, 0)}, ledger.hung(wall));
        UndoLedger.Pose<String> other = place(ALICE, 5);
        ledger.hang(WORLD, 1, 65, 0);
        assertEquals(0, ledger.hung(other).length);
    }

    /** Elle se défait en partant de la fin : ce qui est pris ne l'est qu'une fois, le début attend. */
    @Test
    void undoneInSlicesFromTheEnd() {
        UndoLedger.Pose<String> pose = place(ALICE, 0, 1, 2, 3, 4);
        assertArrayEquals(new int[]{0, 1}, ledger.still(pose, 3));
        assertTrue(ledger.claim(pose, 3));
        assertArrayEquals(new int[0], ledger.still(pose, 3), "les deux derniers sont déjà rendus");
        assertEquals(3, ledger.trackedBlocks());
        assertArrayEquals(new int[]{0, 1, 2}, take(pose));
        assertNull(take(pose));
    }

    /** Une tranche qui arrive trop tard : le joueur a déjà fait autre chose, elle ne rejoint pas une pose oubliée. */
    @Test
    void aSliceForAForgottenPoseIsNotKept() {
        UndoLedger.Pose<String> old = place(ALICE, 0);
        place(ALICE, 5);
        ledger.extend(old, places(1));
        assertEquals(1, ledger.trackedBlocks());
        assertNull(take(old));
    }

    /** Une zone remplie en trois clics se défait du dernier au premier, chaque bloc une seule fois. */
    @Test
    void aZoneFilledInSeveralClicksIsUndoneWhole() {
        UndoLedger.Pose<String> first = place(ALICE, 0, 1), second = goOn(ALICE, 2, 3), third = goOn(ALICE, 4);
        assertEquals(5, ledger.trackedBlocks());
        assertNull(take(first), "la dernière d'abord");
        assertArrayEquals(new int[]{0}, take(third));
        assertSame(second, ledger.find(ALICE, 0));
        assertArrayEquals(new int[]{0, 1}, take(second));
        assertArrayEquals(new int[]{0, 1}, take(first));
        assertNull(ledger.find(ALICE, 0));
        assertEquals(0, ledger.trackedBlocks());
    }

    /** Une tour géante se remplit pendant dix minutes : seule la fin se défait, et le reste ne se retient pas. */
    @Test
    void aGiantTowerKeepsOnlyItsEnd() {
        int half = UndoLedger.LONGEST / 2;
        for (int y = 0; y < 2; y++) {
            int h = y;
            ledger.record(ALICE, WORLD, java.util.stream.IntStream.range(0, half).mapToLong(i -> Positions.pack(i % 512, h, i / 512)).toArray(), "pierre", y > 0);
        }
        assertEquals(2 * half, ledger.trackedBlocks());
        UndoLedger.Pose<String> next = goOn(ALICE, 1, 2);
        assertNull(next.before);
        assertEquals(2, ledger.trackedBlocks());
        assertSame(next, goOn(ALICE, 3).before);
    }

    /** Un bloc de la première fois, cassé puis reposé par la seconde, n'est qu'à la seconde. */
    @Test
    void aBlockPutAgainByTheNextClickIsGivenBackOnce() {
        UndoLedger.Pose<String> first = place(ALICE, 0, 1);
        ledger.touch(WORLD, at(1));
        UndoLedger.Pose<String> second = goOn(ALICE, 1, 2);
        assertArrayEquals(new int[]{0, 1}, take(second));
        assertArrayEquals(new int[]{0}, take(first));
    }

    /** Les torches d'un mur enlevé reviennent juste après lui, et avant ce qu'il continuait. */
    @Test
    void whatFellWithAPoseComesBackRightAfterIt() {
        UndoLedger.Pose<String> first = place(ALICE, 0, 1), second = goOn(ALICE, 2);
        UndoLedger.Pose<String> fell = ledger.join(second, places(3), "torche");
        assertTrue(ledger.extend(fell, places(4)), "une canne à sucre tombe étage par étage");
        assertSame(second, ledger.find(ALICE, 0));
        assertNull(take(fell), "jamais avant le mur");
        assertArrayEquals(new int[]{0}, take(second));
        assertArrayEquals(new int[]{0, 1}, take(fell));
        assertArrayEquals(new int[]{0, 1}, take(first));
        assertEquals(0, ledger.trackedBlocks());
        assertTrue(ledger.isEmpty());
    }

    /** Ce qui tombe d'une action déjà oubliée ne se défera pas tout seul, et s'oublie avec elle sinon. */
    @Test
    void whatFellIsForgottenWithItsPose() {
        UndoLedger.Pose<String> old = place(ALICE, 0), last = place(ALICE, 1);
        assertNull(ledger.join(old, places(2), "torche"));
        UndoLedger.Pose<String> fell = ledger.join(last, places(3), "torche");
        place(ALICE, 9);
        assertNull(take(fell));
        assertTrue(!ledger.extend(fell, places(4)));
        assertEquals(1, ledger.trackedBlocks());
        UndoLedger.Pose<String> wall = place(BOB, 5);
        ledger.join(wall, places(6), "torche");
        ledger.forget(BOB, wall.id);
        assertNull(ledger.find(BOB, 0));
        assertEquals(1, ledger.trackedBlocks());
    }

    @Test
    void somethingElseForgetsTheWholeZone() {
        UndoLedger.Pose<String> first = place(ALICE, 0, 1), second = goOn(ALICE, 2);
        // le délai de la première fois ne coupe pas la zone en deux
        ledger.forget(ALICE, first.id);
        assertSame(second, ledger.find(ALICE, 0));
        place(ALICE, 9);
        assertNull(take(second));
        assertNull(take(first));
        assertEquals(1, ledger.trackedBlocks());
        goOn(ALICE, 10);
        ledger.forget(ALICE, 0);
        assertEquals(0, ledger.trackedBlocks());
        assertTrue(ledger.isEmpty());
        // rien avant elle, ou dans un autre monde : elle est seule
        assertNull(goOn(BOB, 5).before);
        assertNull(ledger.record(BOB, NETHER, places(6), "pierre", true).before);
    }

    @Test
    void untouchedPoseComesBackWhole() {
        UndoLedger.Pose<String> pose = place(ALICE, 0, 1, 2);
        assertArrayEquals(new int[]{0, 1, 2}, take(pose));
        assertEquals(0, ledger.trackedBlocks());
        assertTrue(ledger.isEmpty());
    }

    @Test
    void secondClickGetsNothing() {
        UndoLedger.Pose<String> pose = place(ALICE, 0, 1);
        assertNotNull(take(pose));
        assertNull(take(pose), "deux clics rendraient deux fois les blocs");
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
                    int[] still = take(pose);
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
        assertArrayEquals(new int[]{0, 2}, take(pose));
    }

    @Test
    void pushedByAPiston() {
        // 0 1 2 poussés d'une case : 1 et 2 portent encore de la pierre, mais ce n'est plus la même
        UndoLedger.Pose<String> pose = place(ALICE, 0, 1, 2);
        for (int x = 0; x <= 2; x++) {
            ledger.touch(WORLD, at(x));
            ledger.touch(WORLD, at(x + 1));
        }
        assertArrayEquals(new int[0], take(pose));
    }

    @Test
    void samePlaceFilledByAnotherPlayer() {
        UndoLedger.Pose<String> alice = place(ALICE, 0, 1);
        // Le bloc 1 a disparu sans événement (explosion), Bob l'a rempli à son tour
        UndoLedger.Pose<String> bob = place(BOB, 1, 2);
        assertArrayEquals(new int[]{0}, take(alice));
        assertArrayEquals(new int[]{0, 1}, take(bob), "les blocs de Bob ne sont rendus qu'à Bob");
    }

    @Test
    void onlyTheLastPlaceOfAPlayer() {
        UndoLedger.Pose<String> first = place(ALICE, 0, 1);
        UndoLedger.Pose<String> second = place(ALICE, 5);
        assertNull(take(first));
        assertNull(ledger.find(ALICE, first.id), "une pose remplacée ne se défait plus");
        assertSame(second, ledger.find(ALICE, second.id));
        assertSame(second, ledger.find(ALICE, 0));
        assertEquals(1, ledger.trackedBlocks());
    }

    @Test
    void samePlaceAgainByTheSamePlayer() {
        // Pose, blocs retirés sans événement, nouvelle pose au même endroit : une seule pose les rend
        UndoLedger.Pose<String> first = place(ALICE, 0, 1);
        UndoLedger.Pose<String> second = place(ALICE, 0, 1);
        assertNull(take(first));
        assertArrayEquals(new int[]{0, 1}, take(second));
    }

    @Test
    void expiredOrGone() {
        UndoLedger.Pose<String> pose = place(ALICE, 0, 1);
        ledger.forget(ALICE, pose.id);
        assertNull(take(pose));
        UndoLedger.Pose<String> other = place(ALICE, 0, 1);
        ledger.forget(ALICE, 0);
        assertNull(take(other));
        assertEquals(0, ledger.trackedBlocks());
    }

    @Test
    void endOfDelayOfAnOldPoseKeepsTheNewOne() {
        UndoLedger.Pose<String> first = place(ALICE, 0);
        UndoLedger.Pose<String> second = place(ALICE, 1);
        ledger.forget(ALICE, first.id);
        assertArrayEquals(new int[]{0}, take(second));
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
        assertArrayEquals(new int[]{0, 2}, ledger.still(pose, 0));
        assertArrayEquals(new int[]{0, 2}, ledger.still(pose, 0));
        assertArrayEquals(new int[]{0, 2}, take(pose), "regarder ne prend rien");
        assertArrayEquals(new int[0], ledger.still(pose, 0));
    }

    @Test
    void sameCoordinatesInAnotherWorld() {
        UndoLedger.Pose<String> pose = place(ALICE, 0);
        ledger.touch(NETHER, at(0));
        assertArrayEquals(new int[]{0}, take(pose));
    }

    @Test
    void oneNumberPerBlockOfAnIsland() {
        assertTrue(Positions.pack(-1, 64, 0) != Positions.pack(0, 64, -1));
        assertTrue(Positions.pack(0, -64, 0) != Positions.pack(0, 64, 0));
        assertTrue(Positions.pack(100_000, 319, -100_000) != Positions.pack(100_000, 318, -100_000));
        assertTrue(Positions.pack(1, 0, 0) != Positions.pack(0, 0, 1));
    }
}

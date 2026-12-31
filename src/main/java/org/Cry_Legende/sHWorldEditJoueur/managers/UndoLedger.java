package org.Cry_Legende.sHWorldEditJoueur.managers;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

/**
 * Les poses qu'on peut encore défaire, et la pose à laquelle chaque bloc appartient.
 *
 * <p>Un bloc appartient à la dernière pose qui l'a mis, et à elle seule. Tout ce qui change cette position ensuite
 * (casse, bloc reposé à la main, piston, autre pose) l'en retire pour de bon ({@link #touch}) : un bloc identique remis au
 * même endroit n'est plus « de cette pose » et ne sera jamais rendu.
 *
 * <p>Une pose grandit pendant qu'elle se fait ({@link #extend}), et se défait en partant de la fin, chaque bloc une seule
 * fois : {@link #claim} les retire en les rendant. Un joueur n'a qu'une pose à défaire, la dernière ; si elle en continue une
 * autre (une zone remplie en plusieurs clics), celle-là vient ensuite. Rien n'est écrit sur disque : une déconnexion ou un
 * redémarrage oublie tout.
 *
 * <p>Concurrent : les événements de blocs arrivent des threads des mondes. Le suivi bloc par bloc se fait dans l'ordre sur un autre fil, juste après :
 * {@link #followed} dit s'il est à jour. Un bloc changé dans cet instant-là reste à la pose, et ne se défait que s'il est toujours tel qu'elle l'a laissé.
 *
 * @param <T> ce que le plugin garde avec la pose
 */
final class UndoLedger<T> {

    /** Une suite de poses n'en retient pas plus : au-delà, les plus anciennes ne se défont plus. Une tour géante se remplit pendant dix minutes. */
    static final int LONGEST = 65_536;

    /** Une pose encore défaisable. Comparée par identité : deux poses au même endroit restent deux poses. */
    static final class Pose<T> {
        final int id;
        final UUID owner;
        final UUID world;
        final T data;
        /** Celle qu'elle continue, ou ce qui se défait avec elle ({@link #join}) : elle redevient la dernière quand celle-ci est défaite. Null : aucune. Fil principal. */
        Pose<T> before;
        private volatile long[] positions;
        /** Où quelque chose s'est accroché à ses blocs depuis ({@link #hang}). */
        private final Set<Long> hung = ConcurrentHashMap.newKeySet();
        /** Combien de fois le suivi de ses blocs est encore en retard. */
        private final AtomicInteger late = new AtomicInteger();

        private Pose(int id, UUID owner, UUID world, long[] positions, T data, Pose<T> before) {
            this.id = id;
            this.owner = owner;
            this.world = world;
            this.positions = positions;
            this.data = data;
            this.before = before;
        }
    }

    private final AtomicInteger ids = new AtomicInteger();
    private final Map<UUID, Pose<T>> lastOf = new ConcurrentHashMap<>();
    private final Map<UUID, Map<Long, Pose<T>>> blocks = new ConcurrentHashMap<>();
    /** Un seul fil, dans l'ordre. */
    private final Executor follower;

    UndoLedger(Executor follower) {
        this.follower = follower;
    }

    /**
     * Note une pose qui vient d'être faite, à la place de la précédente du joueur (elle ne pourra plus être défaite).
     *
     * @param positions une position par bloc posé ({@link Positions#pack})
     * @param more      elle continue la précédente, qui se défera juste après elle, tant que la suite n'est pas trop longue ({@link #LONGEST})
     */
    Pose<T> record(UUID owner, UUID world, long[] positions, T data, boolean more) {
        Pose<T> previous = lastOf.get(owner);
        Pose<T> pose = new Pose<>(ids.incrementAndGet(), owner, world, positions, data, more && previous != null && previous.world.equals(world) && length(previous) < LONGEST ? previous : null);
        previous = lastOf.put(owner, pose);
        follow(pose, positions);
        if (pose.before == null) {
            releaseAll(previous);
        }
        return pose;
    }

    /**
     * Des blocs partis à cause de la dernière pose, alors que le joueur ne les avait pas choisis : ils se défont juste après elle, et avant ce qu'elle continuait.
     *
     * @return null si elle n'est plus la dernière
     */
    Pose<T> join(Pose<T> pose, long[] positions, T data) {
        if (lastOf.get(pose.owner) != pose) {
            return null;
        }
        Pose<T> with = new Pose<>(ids.incrementAndGet(), pose.owner, pose.world, positions, data, pose.before);
        pose.before = with;
        follow(with, positions);
        return with;
    }

    /** Combien de blocs elle a, avec toutes celles qu'elle continue. */
    private int length(Pose<T> pose) {
        int n = 0;
        for (Pose<T> p = pose; p != null; p = p.before) {
            n += p.positions.length;
        }
        return n;
    }

    /** Ni elle ni celles qu'elle continue ne se défont plus. */
    private void releaseAll(Pose<T> pose) {
        for (Pose<T> p = pose; p != null; p = p.before) {
            release(p, p.positions, 0);
        }
    }

    /** Ces blocs suivent ceux de cette pose : ils en font partie. Rend faux si elle n'est plus défaisable. */
    boolean extend(Pose<T> pose, long[] positions) {
        Pose<T> last = lastOf.get(pose.owner);
        if (last != pose && (last == null || last.before != pose)) {
            return false;
        }
        long[] before = pose.positions, all = Arrays.copyOf(before, before.length + positions.length);
        System.arraycopy(positions, 0, all, before.length, positions.length);
        pose.positions = all;
        follow(pose, positions);
        return true;
    }

    private void follow(Pose<T> pose, long[] positions) {
        pose.late.incrementAndGet();
        follower.execute(() -> {
            Map<Long, Pose<T>> index = blocks.computeIfAbsent(pose.world, w -> new ConcurrentHashMap<>());
            for (long position : positions) {
                index.put(position, pose);
            }
            pose.late.decrementAndGet();
        });
    }

    /** Le suivi de ses blocs est à jour : {@link #still} répond juste. */
    boolean followed(Pose<T> pose) {
        return pose.late.get() == 0;
    }

    /** Vrai quand aucune pose n'est défaisable : les événements de blocs n'ont rien à faire. */
    boolean isEmpty() {
        return lastOf.isEmpty();
    }

    /** Quelque chose a changé le bloc de cette position : il n'appartient plus à aucune pose. */
    void touch(UUID world, long position) {
        Map<Long, Pose<T>> index = blocks.get(world);
        if (index != null) {
            index.remove(position);
        }
    }

    /** La pose défaisable du joueur, ou null. {@code id} différent de 0 : seulement si c'est bien cette pose. */
    Pose<T> find(UUID owner, int id) {
        Pose<T> pose = lastOf.get(owner);
        return pose == null || (id != 0 && pose.id != id) ? null : pose;
    }

    /**
     * Les blocs qui appartiennent encore à cette pose, du numéro {@code from} jusqu'au dernier, sans les prendre : de quoi voir s'ils
     * peuvent se défaire avant {@link #claim}.
     *
     * @return leurs numéros, comptés depuis {@code from}
     */
    int[] still(Pose<T> pose, int from) {
        Map<Long, Pose<T>> index = blocks.getOrDefault(pose.world, Map.of());
        long[] positions = pose.positions;
        return IntStream.range(0, positions.length - from).filter(i -> index.get(positions[from + i]) == pose).toArray();
    }

    /**
     * Un joueur vient de mettre là un bloc qui demande un appui : si c'est celui d'une pose, il faudra le regarder quand elle se défera.
     */
    void hang(UUID world, int x, int y, int z) {
        Map<Long, Pose<T>> index = blocks.get(world);
        for (int[] d : index == null ? new int[0][] : Falls.AROUND) {
            Pose<T> pose = index.get(Positions.pack(x + d[0], y + d[1], z + d[2]));
            if (pose != null) {
                pose.hung.add(Positions.pack(x, y, z));
            }
        }
    }

    /** Où quelque chose s'est accroché aux blocs de cette pose, ou de celles qu'elle continue. */
    long[] hung(Pose<T> pose) {
        Set<Long> all = new HashSet<>();
        for (Pose<T> p = pose; p != null; p = p.before) {
            all.addAll(p.hung);
        }
        return all.stream().mapToLong(Long::longValue).toArray();
    }

    /** Combien de blocs cette pose a encore à défaire. */
    int size(Pose<T> pose) {
        return pose.positions.length;
    }

    /**
     * Prend les blocs de cette pose à partir du numéro {@code from}, pour les défaire : elle s'arrête désormais juste avant. À 0, il n'en reste rien, et celle
     * qu'elle continuait devient la dernière.
     *
     * @return faux si elle n'est plus défaisable (remplacée, expirée, joueur parti)
     */
    boolean claim(Pose<T> pose, int from) {
        boolean last = from > 0 ? lastOf.get(pose.owner) == pose : pose.before == null ? lastOf.remove(pose.owner, pose) : lastOf.replace(pose.owner, pose, pose.before);
        if (!last) {
            return false;
        }
        long[] positions = pose.positions;
        pose.positions = Arrays.copyOf(positions, from);
        release(pose, positions, from);
        return true;
    }

    /**
     * La pose du joueur ne se défait plus : délai passé ({@code id} de la pose : sans effet si elle a déjà été défaite ou
     * remplacée) ou joueur parti ({@code id} 0).
     */
    void forget(UUID owner, int id) {
        Pose<T> pose = find(owner, id);
        if (pose != null && lastOf.remove(owner, pose)) {
            releaseAll(pose);
        }
    }

    /** Ces positions, à partir du numéro {@code from}, ne lui appartiennent plus. */
    private void release(Pose<T> pose, long[] positions, int from) {
        follower.execute(() -> {
            Map<Long, Pose<T>> index = blocks.get(pose.world);
            if (index == null) {
                return;
            }
            for (int i = from; i < positions.length; i++) {
                index.remove(positions[i], pose);
            }
        });
    }

    /** Blocs suivis, toutes poses comprises (contrôle : rien ne doit rester après la dernière pose). */
    int trackedBlocks() {
        return blocks.values().stream().mapToInt(Map::size).sum();
    }
}

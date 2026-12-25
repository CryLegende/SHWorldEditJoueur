package org.Cry_Legende.sHWorldEditJoueur.managers;

import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

/**
 * Les poses qu'on peut encore défaire, et la pose à laquelle chaque bloc appartient.
 *
 * <p>Un bloc appartient à la dernière pose qui l'a mis, et à elle seule. Tout ce qui change cette position ensuite
 * (casse, bloc reposé à la main, piston, autre pose, /cut, remplacement) l'en retire pour de bon ({@link #touch}) : un
 * bloc identique remis au même endroit n'est plus « de cette pose » et ne sera jamais rendu.
 *
 * <p>Une pose se défait une seule fois : {@link #claim} la retire en rendant ses blocs. Un joueur n'a qu'une pose à
 * défaire, la dernière. Rien n'est écrit sur disque : une déconnexion ou un redémarrage oublie tout.
 *
 * <p>Concurrent : les événements de blocs arrivent des threads des mondes.
 *
 * @param <T> ce que le plugin garde avec la pose
 */
final class UndoLedger<T> {

    /** Une pose encore défaisable. Comparée par identité : deux poses au même endroit restent deux poses. */
    static final class Pose<T> {
        final int id;
        final UUID owner;
        final UUID world;
        final T data;
        private final long[] positions;

        private Pose(int id, UUID owner, UUID world, long[] positions, T data) {
            this.id = id;
            this.owner = owner;
            this.world = world;
            this.positions = positions;
            this.data = data;
        }
    }

    private final AtomicInteger ids = new AtomicInteger();
    private final Map<UUID, Pose<T>> lastOf = new ConcurrentHashMap<>();
    private final Map<UUID, Map<Long, Pose<T>>> blocks = new ConcurrentHashMap<>();

    /**
     * Note une pose qui vient d'être faite, à la place de la précédente du joueur (elle ne pourra plus être défaite).
     *
     * @param positions une position par bloc posé ({@link Positions#pack})
     */
    Pose<T> record(UUID owner, UUID world, long[] positions, T data) {
        Pose<T> pose = new Pose<>(ids.incrementAndGet(), owner, world, positions, data);
        Map<Long, Pose<T>> index = blocks.computeIfAbsent(world, w -> new ConcurrentHashMap<>());
        for (long position : positions) {
            index.put(position, pose);
        }
        Pose<T> previous = lastOf.put(owner, pose);
        if (previous != null) {
            release(previous);
        }
        return pose;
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
     * Numéro (dans l'ordre de {@link #record}) des blocs qui appartiennent encore à cette pose, sans la prendre : de quoi voir
     * si elle peut se défaire avant {@link #claim}.
     */
    int[] still(Pose<T> pose) {
        Map<Long, Pose<T>> index = blocks.getOrDefault(pose.world, Map.of());
        return IntStream.range(0, pose.positions.length).filter(i -> index.get(pose.positions[i]) == pose).toArray();
    }

    /**
     * Prend la pose pour la défaire. Un seul appel réussit, même avec deux clics en même temps.
     *
     * @return numéro (dans l'ordre de {@link #record}) des blocs qui appartiennent encore à cette pose, ou null si elle
     * n'est plus défaisable (déjà défaite, remplacée, expirée, joueur parti)
     */
    int[] claim(Pose<T> pose) {
        if (!lastOf.remove(pose.owner, pose)) {
            return null;
        }
        int[] still = new int[pose.positions.length];
        int count = 0;
        Map<Long, Pose<T>> index = blocks.get(pose.world);
        for (int i = 0; index != null && i < pose.positions.length; i++) {
            if (index.remove(pose.positions[i], pose)) {
                still[count++] = i;
            }
        }
        return Arrays.copyOf(still, count);
    }

    /**
     * La pose du joueur ne se défait plus : délai passé ({@code id} de la pose : sans effet si elle a déjà été défaite ou
     * remplacée) ou joueur parti ({@code id} 0).
     */
    void forget(UUID owner, int id) {
        Pose<T> pose = find(owner, id);
        if (pose != null && lastOf.remove(owner, pose)) {
            release(pose);
        }
    }

    private void release(Pose<T> pose) {
        Map<Long, Pose<T>> index = blocks.get(pose.world);
        if (index == null) {
            return;
        }
        for (long position : pose.positions) {
            index.remove(position, pose);
        }
    }

    /** Blocs suivis, toutes poses comprises (contrôle : rien ne doit rester après la dernière pose). */
    int trackedBlocks() {
        return blocks.values().stream().mapToInt(Map::size).sum();
    }
}

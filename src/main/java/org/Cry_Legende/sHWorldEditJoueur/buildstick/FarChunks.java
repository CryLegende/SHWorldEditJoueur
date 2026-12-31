package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.bukkit.World;
import org.bukkit.plugin.Plugin;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Les morceaux de monde d'une zone que son joueur remplit de loin. Ils se chargent quelques-uns à la fois, sans retenir le serveur, et restent là jusqu'à la fin
 * du travail. Fil principal.
 */
final class FarChunks {

    private static final int AT_ONCE = 8;

    private record Place(UUID world, int x, int z) {
    }

    private final Plugin plugin;
    /** Combien de zones tiennent chaque morceau : pour le serveur, un plugin le tient ou non. */
    private final Map<Place, Integer> held = new HashMap<>();

    FarChunks(Plugin plugin) {
        this.plugin = plugin;
    }

    /** Les morceaux de cette zone. {@code then} vient quand ils sont tous là, sauf s'ils sont rendus avant. */
    Hold hold(World world, WorkZone zone, Runnable then) {
        return hold(world, zone.min, zone.max, then);
    }

    Hold hold(World world, int[] min, int[] max, Runnable then) {
        Hold hold = new Hold(world, then);
        for (int x = min[0] >> 4; x <= max[0] >> 4; x++) {
            for (int z = min[2] >> 4; z <= max[2] >> 4; z++) {
                hold.wanted.add(new Place(world.getUID(), x, z));
            }
        }
        hold.next();
        return hold;
    }

    final class Hold {
        private final World world;
        private final Deque<Place> wanted = new ArrayDeque<>();
        private final List<Place> mine = new ArrayList<>();
        private int loading;
        private boolean released;
        private Runnable then;

        private Hold(World world, Runnable then) {
            this.world = world;
            this.then = then;
        }

        /** Il en manque encore. */
        boolean loading() {
            return then != null;
        }

        private void next() {
            while (loading < AT_ONCE && !wanted.isEmpty()) {
                Place p = wanted.poll();
                if (world.isChunkLoaded(p.x, p.z)) {
                    keep(p);
                    continue;
                }
                loading++;
                world.getChunkAtAsync(p.x, p.z).whenComplete((chunk, failure) -> {
                    // la réponse peut venir du fil d'un monde
                    if (plugin.isEnabled()) {
                        plugin.getServer().getScheduler().runTask(plugin, () -> {
                            loading--;
                            if (!released) {
                                if (world.isChunkLoaded(p.x, p.z)) {
                                    keep(p);
                                }
                                next();
                            }
                        });
                    }
                });
            }
            if (loading == 0 && wanted.isEmpty() && then != null) {
                Runnable all = then;
                then = null;
                all.run();
            }
        }

        private void keep(Place p) {
            mine.add(p);
            if (held.merge(p, 1, Integer::sum) == 1) {
                world.addPluginChunkTicket(p.x, p.z, plugin);
            }
        }

        void release() {
            released = true;
            then = null;
            for (Place p : mine) {
                if (held.merge(p, -1, (a, b) -> a + b == 0 ? null : a + b) == null) {
                    world.removePluginChunkTicket(p.x, p.z, plugin);
                }
            }
            mine.clear();
        }
    }
}

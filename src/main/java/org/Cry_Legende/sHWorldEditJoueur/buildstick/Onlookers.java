package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import net.kyori.adventure.text.Component;
import org.Cry_Legende.sHWorldEditJoueur.utils.Message;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Ceux qui voient la zone d'un autre : les membres de son île et le staff ({@link StickManager#onlookers}). Chacun a la sienne, dessinée pour ses yeux, avec le
 * nom de celui qui travaille et ce qu'il fait. Elle suit la vraie de près, sans que chaque pas de son regard leur soit envoyé.
 *
 * <p>Au fil des aperçus seulement, comme {@link StickSight}.
 */
final class Onlookers {

    /** Le temps entre deux images (ms), et leur glissement (ticks). */
    private static final int PACE = 150, GLIDE = 3;
    /** Une étiquette plus haute que cela au-dessus de ses yeux (blocs) ne se lit plus : elle descend devant lui. */
    private static final double TALL = 12;

    private final class Onlooker {
        final Player player;
        final User user;
        final ZoneDisplay display = new ZoneDisplay(false);
        final List<PacketWrapper<?>> batch = new ArrayList<>();

        Onlooker(Player player, User user) {
            this.player = player;
            this.user = user;
            manager.reads(player.getUniqueId(), display, true);
        }

        void send() {
            manager.untangle(player, batch);
            StickSight.send(player, user, batch);
        }
    }

    private final StickManager manager;
    private final StickSight sight;
    private final Map<UUID, Onlooker> all = new HashMap<>();
    /** La zone à montrer, null : aucune. */
    private int[] min, max;
    private Look look;
    private Supplier<Message> says;
    private Component text = Component.empty();
    /** Une image est déjà demandée. */
    private boolean asked;

    Onlookers(StickManager manager, StickSight sight) {
        this.manager = manager;
        this.sight = sight;
    }

    /** Ceux qui la voient maintenant. Les autres ne la voient plus. */
    void watch(List<Player> players) {
        Set<UUID> now = new HashSet<>();
        for (Player player : players) {
            UUID id = player.getUniqueId();
            Onlooker o = all.get(id);
            if (o == null || o.player != player) {
                User user = PacketEvents.getAPI().getPlayerManager().getUser(player);
                if (user == null) {
                    continue;
                }
                all.put(id, o = new Onlooker(player, user));
            }
            now.add(id);
        }
        all.values().removeIf(o -> !now.contains(o.player.getUniqueId()) && hide(o));
        // il a pu avancer : l'étiquette et l'épaisseur des arêtes sont pour ses yeux
        draw();
    }

    /** Son jeu a tout effacé, ou va le faire. */
    void leave(UUID id) {
        Onlooker o = all.remove(id);
        if (o != null) {
            hide(o);
        }
    }

    void zone(int[] min, int[] max, Look look) {
        this.min = min;
        this.max = max;
        this.look = look;
        soon();
    }

    void say(Supplier<Message> says) {
        this.says = says;
        soon();
    }

    /** Le travail est fait : elle se retire vers ce coin. */
    void close(int[] corner, Look look, int ticks) {
        min = null;
        for (Onlooker o : all.values()) {
            o.display.close(corner, look, ticks, o.player.getEyeLocation(), o.batch);
            o.send();
        }
    }

    void hide() {
        min = null;
        all.values().forEach(this::hide);
        // celui qui s'est éloigné ou n'a plus le droit de regarder ne doit pas voir la prochaine
        all.clear();
    }

    private boolean hide(Onlooker o) {
        o.display.hide(o.batch);
        manager.reads(o.player.getUniqueId(), o.display, false);
        o.send();
        return true;
    }

    private void soon() {
        if (!asked && !all.isEmpty()) {
            asked = true;
            sight.later(() -> {
                asked = false;
                draw();
            }, PACE);
        }
    }

    private void draw() {
        if (min == null || all.isEmpty()) {
            return;
        }
        if (says != null) {
            text = says.get().text();
            says = null;
        }
        for (Onlooker o : all.values()) {
            Location eyes = o.player.getEyeLocation();
            o.display.show(min, max, look, GLIDE, eyes, o.batch);
            double[] p = spot(eyes, min, max);
            o.display.say(text, p[0], p[1], p[2], Math.sqrt(Math.pow(p[0] - eyes.getX(), 2) + Math.pow(p[1] - eyes.getY(), 2) + Math.pow(p[2] - eyes.getZ(), 2)), o.batch);
            o.send();
        }
    }

    /** Où lire l'étiquette : au-dessus de la zone, du côté de celui qui regarde ; devant elle quand elle monte trop haut pour lui. */
    static double[] spot(Location eyes, int[] min, int[] max) {
        double top = max[1] + 1.35, x = (min[0] + max[0] + 1) / 2.0, z = (min[2] + max[2] + 1) / 2.0;
        double dx = x - eyes.getX(), dz = z - eyes.getZ(), far = Math.max(1e-6, Math.hypot(dx, dz)), step = Math.min(far, 5) / far;
        boolean high = top - eyes.getY() > TALL;
        double out = high ? 0.6 : -0.5;
        return new double[] {Math.clamp(eyes.getX() + dx * step, min[0] - out, max[0] + 1 + out), high ? Math.clamp(eyes.getY() + 1, min[1] + 0.5, top) : top,
            Math.clamp(eyes.getZ() + dz * step, min[2] - out, max[2] + 1 + out)};
    }
}

package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import io.github.retrooper.packetevents.util.SpigotReflectionUtil;
import net.kyori.adventure.text.Component;
import org.Cry_Legende.sHWorldEditJoueur.managers.Model.Piece;
import org.Cry_Legende.socle.Numeros;
import org.bukkit.Location;
import org.bukkit.block.data.type.Slab;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Un chantier tel que son joueur le voit : un cadre autour de ce qui reste, chaque bloc à venir plus petit qu'un vrai, et une étiquette. Rien n'existe sur le serveur.
 *
 * <p>Au fil des aperçus seulement, comme {@link StickSight}.
 */
final class SiteView {

    /** Ce qui manque de chaque côté d'un bloc à venir, comme dans une zone qu'il dessine. Un bloc à changer est dans un verre, un rien plus grand que lui. */
    private static final float SMALL = 0.25f, OVER = -0.007f;
    /** Deux chantiers qui se croisent n'ont pas tout à fait la même taille : au même endroit, leurs textures clignoteraient. */
    private static final float APART = 0.006f;
    private static final int SIZES = 8;
    private static final float SEEN_FROM = 2;
    /** Ses six côtés. */
    private static final int ALL = 63;
    /** L'étiquette de ceux qu'il ne vise pas est plus petite, et ne grandit plus au-delà de tant de blocs : dix étiquettes au loin cacheraient l'île. */
    private static final double BRIEF = 0.75, FAR = 16;

    final ZoneDisplay display = new ZoneDisplay(false);
    final Onlookers others;
    private final Map<Piece, Integer> pieces = new HashMap<>();
    private int[] min, max;
    private Component brief = Component.empty(), full = Component.empty();
    /** Il le vise ; un clic changerait son bloc. */
    private boolean aimed, changes;
    private Look look;
    private final float small;
    private final StickManager manager;

    SiteView(StickManager manager, StickSight sight, int id) {
        this.manager = manager;
        others = new Onlookers(manager, sight);
        small = SMALL + APART * (1 + id % SIZES);
    }

    void show(int[] min, int[] max, Look look, int ticks, Location eyes, List<PacketWrapper<?>> batch) {
        this.min = min;
        this.max = max;
        this.look = look;
        display.show(min, max, colours(), ticks, eyes, batch);
        others.zone(min, max, look);
        say(eyes, batch);
    }

    /** Seuls ses blocs à venir se montrent : ni cadre, ni étiquette. */
    void bare(List<PacketWrapper<?>> batch) {
        aimed = false;
        display.hide(batch);
        others.hide();
    }

    /**
     * @param brief   ce qui s'y lit de loin, {@code full} : quand il le vise
     * @param changes un clic changerait son bloc
     */
    void say(Component brief, Component full, boolean changes, Location eyes, List<PacketWrapper<?>> batch) {
        this.brief = brief;
        this.full = full;
        this.changes = changes;
        display.tint(colours(), batch);
        say(eyes, batch);
    }

    /** Celui dont un clic changerait le bloc s'allume de la couleur de « Remplacer ». */
    private Look colours() {
        return changes ? look.lit(manager.config().getSticks().colours.get(StickSession.Mode.REPLACE).site().edges()) : look;
    }

    /** Il le vise : tout s'allume, un clic est pour lui. */
    void aimed(boolean aimed, Location eyes, List<PacketWrapper<?>> batch) {
        this.aimed = aimed;
        display.light(aimed ? ALL : 0, batch);
        display.through(aimed, batch);
        say(eyes, batch);
    }

    private void say(Location eyes, List<PacketWrapper<?>> batch) {
        double[] p = Onlookers.spot(eyes, min, max);
        double far = Math.sqrt(Math.pow(p[0] - eyes.getX(), 2) + Math.pow(p[1] - eyes.getY(), 2) + Math.pow(p[2] - eyes.getZ(), 2));
        display.say(aimed ? full : brief, p[0], p[1], p[2], aimed ? far : Math.min(far, FAR) * BRIEF, batch);
    }

    /**
     * Ses blocs, comptés depuis ce coin. Ceux qui y sont déjà ne repartent pas.
     *
     * @param over ils recouvrent des blocs du monde, qui vont changer
     * @param walls où écrire aussi ce qui part, pour ne rien dessiner derrière un mur
     */
    void pieces(List<Piece> wanted, int[] corner, boolean over, List<PacketWrapper<?>> batch, List<PacketWrapper<?>> walls) {
        Set<Piece> now = new HashSet<>(wanted);
        List<PacketWrapper<?>> sent = new ArrayList<>();
        remove(p -> !now.contains(p), sent);
        for (Piece p : now) {
            if (!pieces.containsKey(p)) {
                int id = SpigotReflectionUtil.generateEntityId();
                pieces.put(p, id);
                spawn(id, p, corner, over ? OVER : small, sent);
            }
        }
        batch.addAll(sent);
        walls.addAll(sent);
    }

    private void remove(Predicate<Piece> which, List<PacketWrapper<?>> sent) {
        List<Integer> gone = new ArrayList<>();
        pieces.entrySet().removeIf(e -> which.test(e.getKey()) && gone.add(e.getValue()));
        if (!gone.isEmpty()) {
            sent.add(new WrapperPlayServerDestroyEntities(gone.stream().mapToInt(i -> i).toArray()));
        }
    }

    /** Sa place est au milieu de sa base : c'est de là que le jeu compte sa taille, pour ne pas le dessiner hors de l'écran. */
    private static void spawn(int id, Piece p, int[] corner, float gap, List<PacketWrapper<?>> sent) {
        boolean over = gap < 0;
        float side = Math.max(p.lx(), p.lz());
        // une dalle se réduit depuis son milieu à elle
        float up = p.ly() > 1 || !(p.block() instanceof Slab s) || s.getType() == Slab.Type.DOUBLE ? gap : s.getType() == Slab.Type.TOP ? gap * 1.5f : gap * 0.5f;
        sent.add(new WrapperPlayServerSpawnEntity(id, Optional.of(UUID.randomUUID()), EntityTypes.BLOCK_DISPLAY,
            new Vector3d(corner[0] + p.x() + p.lx() / 2.0, corner[1] + p.y(), corner[2] + p.z() + p.lz() / 2.0), 0f, 0f, 0f, 0, Optional.empty()));
        sent.add(new WrapperPlayServerEntityMetadata(id, List.of(
            new EntityData<>(Numeros.BLOC, EntityDataTypes.BLOCK_STATE, GhostBlocks.state(p.block())),
            new EntityData<>(Numeros.DECALAGE, EntityDataTypes.VECTOR3F, new Vector3f(gap - p.lx() / 2f, up, gap - p.lz() / 2f)),
            new EntityData<>(Numeros.ECHELLE, EntityDataTypes.VECTOR3F, new Vector3f(p.lx() - 2 * gap, p.ly() - 2 * gap, p.lz() - 2 * gap)),
            new EntityData<>(Numeros.LUMIERE, EntityDataTypes.INT, 15 << 4 | 15 << 20),
            new EntityData<>(Numeros.PORTEE, EntityDataTypes.FLOAT, SEEN_FROM),
            // autour d'un vrai bloc, il dépasse un peu : ce bloc-là n'est pas un mur qui le cache
            new EntityData<>(Numeros.LARGEUR, EntityDataTypes.FLOAT, over ? side + 1 : side),
            new EntityData<>(Numeros.HAUTEUR, EntityDataTypes.FLOAT, over ? p.ly() + 0.5f : p.ly()))));
    }

    /** Il est fini : ses blocs s'en vont, et son cadre se retire vers ce coin. {@link #hide} vient ensuite. */
    void close(int[] corner, int ticks, Location eyes, List<PacketWrapper<?>> batch, List<PacketWrapper<?>> walls) {
        pieces(List.of(), corner, false, batch, walls);
        display.light(0, batch);
        display.close(corner, look, ticks, eyes, batch);
        others.close(corner, look, ticks);
    }

    void hide(List<PacketWrapper<?>> batch, List<PacketWrapper<?>> walls) {
        pieces(List.of(), new int[3], false, batch, walls);
        display.hide(batch);
        others.hide();
    }
}

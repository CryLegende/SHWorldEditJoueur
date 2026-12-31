package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.util.Quaternion4f;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import io.github.retrooper.packetevents.util.SpigotReflectionUtil;
import net.kyori.adventure.text.Component;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.WorkZone.Grip;
import org.Cry_Legende.socle.Numeros;
import org.bukkit.Location;
import org.bukkit.Material;
import org.joml.Quaternionf;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Une zone telle que la voit un joueur : un voile de couleur sur ses six faces, si son {@link Look} en a un, ses douze arêtes, et une étiquette. Le côté qui
 * bougerait s'il maintenait le bouton s'allume, voile et contour. Dix-neuf affichages au plus, quelle que soit sa taille, envoyés à lui seul ; rien n'existe sur le
 * serveur.
 */
final class ZoneDisplay implements Labels.Text {

    private static final int VEILS = 6, EDGES = 12, LABEL = VEILS + EDGES;
    /** Un rien plus grand que les blocs : sinon les deux surfaces clignotent. */
    private static final double GAP = 0.012;
    /** Le fond d'une espace, dans un texte du jeu, fait un huitième de bloc sur un quart, un peu décalé. */
    private static final float WIDE = 8, HIGH = 4, SHIFT = 0.4f;

    private final int[] ids = new int[LABEL + 1];
    private boolean shown;
    private Look look = new Look(0, Material.WHITE_CONCRETE, Material.YELLOW_CONCRETE);
    /** Ses voiles existent chez lui : une zone qui n'en a jamais eu ne les envoie pas. */
    private boolean veiled;
    /** Son étiquette se lit à travers les blocs. */
    private boolean through;
    /** Les voiles éclairés, un bit chacun. */
    private int lit;
    /** Les arêtes allumées, un bit chacune, et de combien elles sont plus épaisses. */
    private int litEdges;
    private static final double THICK = 2.4;
    /** Où sont ses pièces : près de lui, quelle que soit la taille de la zone. Un affichage dans un morceau de monde que son jeu ne montre plus ne se dessine pas. */
    private double x, y, z;
    private static final double AWAY = 48;
    /** La boîte montrée, vue depuis {@code x, y, z}, et l'épaisseur de ses arêtes. */
    private double x0, y0, z0, lx, ly, lz, edge;
    /** Ce que chaque pièce a reçu : où elle est, sa taille, et le temps de son glissement. Rien ne repart pour ce qui n'a pas changé. */
    private final float[][] sent = new float[LABEL][];
    private final int[] slid = new int[LABEL];
    private Component said;
    private double labelX, labelY, labelZ;
    private float labelSize;
    /** Une autre étiquette passe devant la sienne : elle est effacée. */
    private boolean mute;
    /** La place qu'elle prend, null : à recalculer. */
    private Labels.Label label;

    /** @param through son étiquette se lit à travers les blocs */
    ZoneDisplay(boolean through) {
        this.through = through;
        Arrays.setAll(ids, i -> SpigotReflectionUtil.generateEntityId());
    }

    boolean shown() {
        return shown;
    }

    /** Comment chaque voile est tourné. */
    private static final Quaternionf[] TURNED = {new Quaternionf(), new Quaternionf().rotateY((float) Math.PI), new Quaternionf().rotateY((float) Math.PI / 2),
        new Quaternionf().rotateY((float) -Math.PI / 2), new Quaternionf().rotateX((float) -Math.PI / 2), new Quaternionf().rotateX((float) Math.PI / 2)};

    /** Le voile de chaque face, dans l'ordre de {@link WorkZone#face}. */
    private static final int[] VEIL_OF = {2, 3, 4, 5, 0, 1};

    /** Allume les côtés de la zone qui bougeraient s'il la tirait par là, et que son clic changerait ; null : il ne la regarde pas. */
    void light(Grip grip, List<PacketWrapper<?>> batch) {
        light(grip == null ? 0 : grip.moves(), batch);
    }

    /** Allume ces faces, un bit chacune, dans l'ordre de {@link WorkZone#face}. */
    void light(int faces, List<PacketWrapper<?>> batch) {
        int veils = 0, edges = 0;
        for (int face = 0; face < VEILS; face++) {
            if ((faces >> face & 1) != 0) {
                veils |= 1 << VEIL_OF[face];
                edges |= outline(face);
            }
        }
        int tinted = veils ^ lit, changed = edges ^ litEdges;
        lit = veils;
        litEdges = edges;
        if (!shown) return;
        for (int i = 0; veiled && i < VEILS; i++) if ((tinted >> i & 1) != 0) veil(i, batch);
        if (changed == 0) return;
        paint(changed, batch);
        edges(2, batch);
    }

    /** Ces arêtes, un bit chacune, prennent leur couleur. */
    private void paint(int which, List<PacketWrapper<?>> batch) {
        for (int i = 0; i < EDGES; i++) {
            if ((which >> i & 1) != 0) {
                batch.add(new WrapperPlayServerEntityMetadata(ids[VEILS + i], List.of(new EntityData<>(Numeros.BLOC, EntityDataTypes.BLOCK_STATE, state(i)))));
            }
        }
    }

    private int state(int edge) {
        return GhostBlocks.state(((litEdges >> edge & 1) != 0 ? look.lit() : look.edges()).createBlockData());
    }

    /** Les quatre arêtes de cette face : son voile se cache parfois derrière la zone, elles jamais. */
    private static int outline(int face) {
        int bars = 0;
        for (int k = 0; k < 3; k++) if (k != face / 2) bars |= bar(face, k, -1) | bar(face, k, 1);
        return bars;
    }

    /** L'arête de cette face du côté {@code side} de l'axe {@code k}. Leur ordre est celui de {@link #edges}. */
    private static int bar(int face, int k, int side) {
        int i = face / 2, along = 3 - i - k, high = face % 2 == 0 ? 1 : 0, far = side > 0 ? 1 : 0;
        // les deux axes qu'elle ne suit pas, dans l'ordre
        int u = i < k ? high : far, v = i < k ? far : high;
        return 1 << (u | v << 1) * 3 + along;
    }

    /** Elle prend ces couleurs. */
    void tint(Look look, List<PacketWrapper<?>> batch) {
        Look before = this.look;
        this.look = look;
        if (!shown || look.equals(before)) return;
        for (int i = 0; veiled && look.veil() != before.veil() && i < VEILS; i++) veil(i, batch);
        paint((look.edges() != before.edges() ? ~litEdges : 0) | (look.lit() != before.lit() ? litEdges : 0), batch);
    }

    private void veil(int veil, List<PacketWrapper<?>> batch) {
        batch.add(new WrapperPlayServerEntityMetadata(ids[veil], List.of(new EntityData<>(Numeros.FOND, EntityDataTypes.INT, shade(veil)))));
    }

    /** Sa couleur, presque deux fois moins transparente s'il est éclairé. */
    private int shade(int veil) {
        int color = look.veil();
        return (lit >> veil & 1) != 0 && color != 0 ? Math.min(0xC0, (color >>> 24) * 9 / 5) << 24 | color & 0xFFFFFF : color;
    }

    /** Montre cette boîte, ou la fait glisser jusqu'à sa nouvelle taille en {@code ticks}. */
    void show(int[] min, int[] max, Look look, int ticks, Location eyes, List<PacketWrapper<?>> batch) {
        boolean far = shown && Math.abs(eyes.getX() - x) + Math.abs(eyes.getY() - y) + Math.abs(eyes.getZ() - z) > AWAY;
        if (!shown || far) {
            x = Math.floor(eyes.getX());
            y = Math.floor(eyes.getY());
            z = Math.floor(eyes.getZ());
            ticks = 0;
        }
        tint(look, batch);
        if (!shown) {
            shown = true;
            for (int i = VEILS; i < ids.length; i++) spawn(i, batch);
        }
        if (!veiled && look.veil() != 0) {
            veiled = true;
            for (int i = 0; i < VEILS; i++) spawn(i, batch);
        }
        if (far) {
            // elles le rejoignent, et se remettent d'un coup là où elles se voyaient
            for (int i = veiled ? 0 : VEILS; i < LABEL; i++) {
                sent[i] = null;
                batch.add(new WrapperPlayServerEntityTeleport(ids[i], new Vector3d(x, y, z), 0, 0, false));
            }
        }
        x0 = min[0] - x - GAP;
        y0 = min[1] - y - GAP;
        z0 = min[2] - z - GAP;
        lx = max[0] - min[0] + 1 + 2 * GAP;
        ly = max[1] - min[1] + 1 + 2 * GAP;
        lz = max[2] - min[2] + 1 + 2 * GAP;
        double x1 = x0 + lx, y1 = y0 + ly, z1 = z0 + lz;
        if (veiled) {
            veil(0, x0, y0, z1, lx, ly, ticks, batch);
            veil(1, x1, y0, z0, lx, ly, ticks, batch);
            veil(2, x1, y0, z1, lz, ly, ticks, batch);
            veil(3, x0, y0, z0, lz, ly, ticks, batch);
            veil(4, x0, y1, z1, lx, lz, ticks, batch);
            veil(5, x0, y0, z0, lx, lz, ticks, batch);
        }
        // des arêtes qui restent visibles de loin, au centième près : un pas de côté ne les renvoie pas toutes
        double most = Math.max(Math.abs(eyes.getX() - (x + (x0 + x1) / 2)) + lx / 2, Math.abs(eyes.getZ() - (z + (z0 + z1) / 2)) + lz / 2);
        edge = Math.round(Math.clamp(0.030 + most * 0.0028, 0.05, 0.20) * 100) / 100.0;
        edges(ticks, batch);
    }

    private void edges(int ticks, List<PacketWrapper<?>> batch) {
        for (int i = 0; i < EDGES; i++) {
            double u = i / 3 & 1, v = i / 6, e = (litEdges >> i & 1) != 0 ? edge * THICK : edge, m = e / 2;
            switch (i % 3) {
                case 0 -> move(VEILS + i, x0 - m, y0 + ly * u - m, z0 + lz * v - m, lx + e, e, e, ticks, batch);
                case 1 -> move(VEILS + i, x0 + lx * u - m, y0 - m, z0 + lz * v - m, e, ly + e, e, ticks, batch);
                default -> move(VEILS + i, x0 + lx * u - m, y0 + ly * v - m, z0 - m, e, e, lz + e, ticks, batch);
            }
        }
    }

    /** Le travail est fait : elle se retire vers ce coin, comme un rideau, et l'étiquette s'efface. */
    void close(int[] corner, Look look, int ticks, Location eyes, List<PacketWrapper<?>> batch) {
        if (!shown) return;
        said = Component.empty();
        label = null;
        batch.add(new WrapperPlayServerEntityMetadata(ids[LABEL], List.of(new EntityData<>(Numeros.TEXTE, EntityDataTypes.ADV_COMPONENT, said))));
        show(corner, corner, look, ticks, eyes, batch);
    }

    /** Son étiquette se lit à travers les blocs à partir de maintenant, ou non. */
    void through(boolean on, List<PacketWrapper<?>> batch) {
        if (on != through) {
            through = on;
            if (shown) {
                batch.add(new WrapperPlayServerEntityMetadata(ids[LABEL], List.of(style())));
            }
        }
    }

    /** Une ombre ; le deuxième bit : à travers les blocs. */
    private EntityData<?> style() {
        return new EntityData<>(Numeros.STYLE_TEXTE, EntityDataTypes.BYTE, (byte) (through ? 3 : 1));
    }

    private void spawn(int i, List<PacketWrapper<?>> batch) {
        boolean text = i < VEILS || i == LABEL;
        batch.add(new WrapperPlayServerSpawnEntity(ids[i], Optional.of(UUID.randomUUID()), text ? EntityTypes.TEXT_DISPLAY : EntityTypes.BLOCK_DISPLAY, new Vector3d(x, y, z), 0f, 0f, 0f, 0, Optional.empty()));
        List<EntityData<?>> d = new ArrayList<>(List.of(new EntityData<>(Numeros.LUMIERE, EntityDataTypes.INT, 15 << 4 | 15 << 20), new EntityData<>(Numeros.PORTEE, EntityDataTypes.FLOAT, 10f)));
        if (i < LABEL) {
            sent[i] = null;
            slid[i] = 0;
        }
        if (i < VEILS) {
            Quaternionf r = TURNED[i];
            d.add(new EntityData<>(Numeros.ROTATION_GAUCHE, EntityDataTypes.QUATERNION, new Quaternion4f(r.x, r.y, r.z, r.w)));
            d.add(new EntityData<>(Numeros.TEXTE, EntityDataTypes.ADV_COMPONENT, Component.text(" ")));
            d.add(new EntityData<>(Numeros.FOND, EntityDataTypes.INT, shade(i)));
        } else if (i == LABEL) {
            said = Component.empty();
            mute = false;
            label = null;
            labelX = labelY = labelZ = Double.NaN;
            labelSize = Float.NaN;
            d.add(new EntityData<>(Numeros.TEXTE, EntityDataTypes.ADV_COMPONENT, said));
            d.add(new EntityData<>(Numeros.FOND, EntityDataTypes.INT, 0));
            d.add(new EntityData<>(Numeros.LARGEUR_LIGNE, EntityDataTypes.INT, 600));
            d.add(style());
            d.add(new EntityData<>(Numeros.FACE_AU_JOUEUR, EntityDataTypes.BYTE, (byte) 3));
            d.add(new EntityData<>(Numeros.DUREE_DEPLACEMENT, EntityDataTypes.INT, 2));
        } else {
            d.add(new EntityData<>(Numeros.BLOC, EntityDataTypes.BLOCK_STATE, state(i - VEILS)));
        }
        batch.add(new WrapperPlayServerEntityMetadata(ids[i], d));
    }

    private void veil(int i, double px, double py, double pz, double wide, double high, int ticks, List<PacketWrapper<?>> batch) {
        org.joml.Vector3f p = TURNED[i].transform(new org.joml.Vector3f((float) wide * SHIFT, 0, 0)).add((float) px, (float) py, (float) pz);
        move(i, p.x, p.y, p.z, wide * WIDE, high * HIGH, 1, ticks, batch);
    }

    /** Fait glisser cette pièce jusqu'à cette place et cette taille : seulement ce qui change, rien si elle y est déjà. */
    private void move(int i, double px, double py, double pz, double sx, double sy, double sz, int ticks, List<PacketWrapper<?>> batch) {
        float[] now = {(float) px, (float) py, (float) pz, (float) sx, (float) sy, (float) sz}, before = sent[i];
        if (Arrays.equals(now, before)) return;
        sent[i] = now;
        List<EntityData<?>> d = new ArrayList<>(4);
        d.add(new EntityData<>(Numeros.DELAI_FONDU, EntityDataTypes.INT, 0));
        if (slid[i] != ticks) {
            slid[i] = ticks;
            d.add(new EntityData<>(Numeros.DUREE_FONDU, EntityDataTypes.INT, ticks));
        }
        if (before == null || !Arrays.equals(now, 0, 3, before, 0, 3)) {
            d.add(new EntityData<>(Numeros.DECALAGE, EntityDataTypes.VECTOR3F, new Vector3f(now[0], now[1], now[2])));
        }
        if (before == null || !Arrays.equals(now, 3, 6, before, 3, 6)) {
            d.add(new EntityData<>(Numeros.ECHELLE, EntityDataTypes.VECTOR3F, new Vector3f(now[3], now[4], now[5])));
        }
        batch.add(new WrapperPlayServerEntityMetadata(ids[i], d));
    }

    /** L'étiquette : à ce point, de la même taille à l'écran où qu'elle soit. */
    void say(Component text, double px, double py, double pz, double distance, List<PacketWrapper<?>> batch) {
        if (!shown) return;
        List<EntityData<?>> d = new ArrayList<>();
        if (!text.equals(said)) {
            said = text;
            label = null;
            if (!mute) d.add(new EntityData<>(Numeros.TEXTE, EntityDataTypes.ADV_COMPONENT, text));
        }
        float s = (float) Math.clamp(distance * 0.21, 0.7, 90);
        if (s != labelSize) {
            labelSize = s;
            label = null;
            d.add(new EntityData<>(Numeros.ECHELLE, EntityDataTypes.VECTOR3F, new Vector3f(s, s, s)));
        }
        if (!d.isEmpty()) batch.add(new WrapperPlayServerEntityMetadata(ids[LABEL], d));
        if (px != labelX || py != labelY || pz != labelZ) {
            labelX = px;
            labelY = py;
            labelZ = pz;
            label = null;
            batch.add(new WrapperPlayServerEntityTeleport(ids[LABEL], new Vector3d(px, py, pz), 0, 0, false));
        }
    }

    /** La place que prend son étiquette, null : elle n'en a pas. */
    @Override
    public Labels.Label label() {
        if (!shown || said.equals(Component.empty())) return null;
        return label != null ? label : (label = Labels.Label.of(said, labelX, labelY, labelZ, labelSize));
    }

    /** Efface son étiquette, ou la remet. */
    @Override
    public void mute(boolean on, List<PacketWrapper<?>> batch) {
        if (on == mute) return;
        mute = on;
        if (shown) batch.add(new WrapperPlayServerEntityMetadata(ids[LABEL], List.of(new EntityData<>(Numeros.TEXTE, EntityDataTypes.ADV_COMPONENT, on ? Component.empty() : said))));
    }

    @Override
    public boolean mute() {
        return mute;
    }

    void hide(List<PacketWrapper<?>> batch) {
        if (!shown) return;
        shown = veiled = false;
        lit = 0;
        litEdges = 0;
        batch.add(new WrapperPlayServerDestroyEntities(ids.clone()));
    }
}

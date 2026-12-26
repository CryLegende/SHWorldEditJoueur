package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import com.github.retrooper.packetevents.netty.channel.ChannelHelper;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBundle;
import net.kyori.adventure.text.Component;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.StickSession.Aim;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.StickSession.Mode;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.StickSession.Step;
import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneEditor;
import org.Cry_Legende.sHWorldEditJoueur.utils.Message;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.logging.Level;

/**
 * Tout ce que le porteur d'un BuildStick voit et lit : le bloc qu'un clic poserait là où il regarde (ou un verre sur celui qui s'en irait), sa zone, son
 * étiquette, et les textes au-dessus de sa barre.
 *
 * <p>Cela se calcule et s'envoie sur un fil à part, dans l'ordre où {@link StickSession} le demande : le fil principal n'y passe pas de temps. Le bloc montré
 * suit son regard dès que son jeu le dit, sans attendre le tick suivant. Ce n'est qu'une image : au clic, la session relit tout avant de changer un bloc.
 *
 * <p>Les demandes d'un tick partent ensemble ({@link StickManager#sight}). {@link #scene} dit quoi montrer là où il regarde, null : rien de nouveau. Lui aussi
 * ne change que sur ce fil, à son tour : une image demandée avant une autre se montre avant elle.
 */
final class StickSight {

    /**
     * Ce dont dépend l'image, en plus du regard.
     *
     * @param chosen le bloc choisi, null : celui qu'il vise
     * @param zone   sa zone, si elle est montrée ; {@code drawn} : d'où et vers où il regardait en la finissant, tant que son clic est pour elle
     * @param area   les bords de son île, null s'il n'en a pas dans ce monde
     */
    record Scene(World world, Mode mode, Material chosen, WorkZone zone, Location drawn, int[] area, double reach) {
    }

    /** Où se tient le joueur et où il regarde, comme son jeu vient de le dire. */
    private record View(double x, double y, double z, float yaw, float pitch) {
    }

    /** Jusqu'à combien de blocs une zone les montre un par un ; au-delà, son voile suffit. */
    private static final int ONE_BY_ONE = 64;
    /** Les quatre côtés, dans l'ordre du lacet. */
    private static final BlockFace[] SIDES = {BlockFace.SOUTH, BlockFace.WEST, BlockFace.NORTH, BlockFace.EAST};

    private final StickManager manager;
    private final ZoneEditor editor;
    private final Player player;
    private final User user;
    private final ScheduledExecutorService thread;

    private volatile Scene scene;
    private volatile View view;
    private final AtomicBoolean asked = new AtomicBoolean();

    /** Ce que le fil principal en apprend, avec la scène où c'est vrai : l'objet du bloc montré, et le bloc que lui seul peut ouvrir. */
    private volatile Shown shown;
    private volatile Unsure unsure;

    private record Shown(Scene in, Material item) {
    }

    private record Unsure(Scene in, Aim aim) {
    }

    /** La scène où il a détourné les yeux de la zone qu'il venait de finir. */
    private volatile Scene turned;

    // à ce fil seulement
    private final List<PacketWrapper<?>> batch = new ArrayList<>();
    /** Le bloc qu'il vise, et ceux d'une petite zone. */
    private final GhostBlocks ghosts = new GhostBlocks(batch), filled = new GhostBlocks(batch);
    private final ZoneDisplay display = new ZoneDisplay();
    private Component hint = Component.empty();
    private Scene seenIn;
    private Aim seen;
    private boolean sneaking;
    private long readAt;

    StickSight(StickManager manager, Player player, User user) {
        this.manager = manager;
        this.editor = manager.editor();
        this.player = player;
        this.user = user;
        this.thread = manager.sights();
        Location l = player.getLocation();
        view = new View(l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch());
    }

    // ------------------------------------------------------------------ de n'importe quel fil

    /** Il a bougé ou tourné la tête. NaN : comme avant. */
    void moved(double x, double y, double z, float yaw, float pitch) {
        View v = view;
        view = new View(Double.isNaN(x) ? v.x : x, Double.isNaN(x) ? v.y : y, Double.isNaN(x) ? v.z : z, Float.isNaN(yaw) ? v.yaw : yaw, Float.isNaN(yaw) ? v.pitch : pitch);
        refresh();
    }

    /** À regarder de nouveau : le monde a pu changer devant lui. */
    void refresh() {
        if (scene != null && asked.compareAndSet(false, true)) {
            run(this::see);
        }
    }

    /** Montre cela à partir de maintenant. */
    void show(Scene next) {
        run(() -> {
            scene = next;
            see();
        });
    }

    /** L'image reste comme elle est, sans suivre son regard. */
    void hold() {
        run(() -> scene = null);
    }

    /** Plus rien ne se montre. */
    void clear() {
        run(() -> {
            scene = null;
            ghosts.clear();
        });
    }

    /** Ce clic-là, entier : son bouton s'enfonce. */
    void press(Step step) {
        run(() -> {
            scene = null;
            show(step, GhostBlocks.WHOLE);
        });
    }

    /** Un bloc que le fil principal a dû regarder lui-même. */
    void sure(Scene in, Step step) {
        run(() -> {
            if (scene == in) {
                show(step, GhostBlocks.NEW);
            }
        });
    }

    /** Le bloc a changé : son image s'efface quand le vrai est arrivé chez lui ; un verre se referme sur celui qui s'en va. */
    void vanish(boolean shrink) {
        run(() -> {
            scene = null;
            List<Integer> gone = ghosts.leave(shrink);
            if (!gone.isEmpty()) {
                later(() -> ghosts.remove(gone), shrink ? 100 : 50);
            }
        });
    }

    /** L'objet du bloc montré dans cette scène, null : aucun, ou pas encore. */
    Material item(Scene in) {
        Shown s = shown;
        return s != null && s.in == in ? s.item : null;
    }

    /** Un bloc de cette scène que seul le fil principal peut ouvrir, null : aucun. Une seule fois. */
    Aim unsure(Scene in) {
        Unsure u = unsure;
        if (u == null) {
            return null;
        }
        unsure = null;
        return u.in == in ? u.aim : null;
    }

    /** Dans cette scène, il a détourné les yeux de la zone qu'il venait de finir. */
    boolean turned(Scene s) {
        return s != null && turned == s;
    }

    // ------------------------------------------------------------------ sa zone

    /** Sa zone, à cette taille : son voile y glisse en tant de ticks. */
    void zone(WorkZone zone, int veil, int ticks, Location eyes) {
        int[] min = zone.min.clone(), max = zone.max.clone();
        run(() -> display.show(min, max, veil, ticks, eyes, batch));
    }

    /** Ses blocs, un par un si elle est petite. {@code over} : le numéro de ceux qui en remplacent un autre. */
    void fill(long[] cells, BitSet over, BlockData block, World world) {
        run(() -> {
            if (cells.length > ONE_BY_ONE) {
                filled.clear();
                return;
            }
            Map<Cell, Double> sizes = new HashMap<>();
            for (int i = 0; i < cells.length; i++) {
                sizes.put(StickSession.cell(cells[i]), over.get(i) ? GhostBlocks.OVER : GhostBlocks.NEW);
            }
            filled.show(sizes, block, world);
        });
    }

    /** Son étiquette, à ce point, vue d'aussi loin. */
    void label(Supplier<Message> text, double[] at, double far) {
        run(() -> display.say(text.get().text(), at[0], at[1], at[2], far, batch));
    }

    /** Le travail est fait : le voile se retire vers ce coin. */
    void closeZone(int[] corner, int veil, int ticks, Location eyes) {
        run(() -> display.close(corner, veil, ticks, eyes, batch));
    }

    void hideZone() {
        run(() -> {
            filled.clear();
            display.hide(batch);
        });
    }

    /** Ses blocs montrés s'effacent quand les vrais sont arrivés chez lui ; un verre se referme sur celui qui s'en va. */
    void vanishZone(boolean shrink) {
        run(() -> {
            List<Integer> gone = filled.leave(shrink);
            if (!gone.isEmpty()) {
                later(() -> filled.remove(gone), shrink ? 100 : 50);
            }
        });
    }

    // ------------------------------------------------------------------ ce qu'il lit et entend

    /** Un texte au-dessus de sa barre. */
    void say(Message text) {
        run(() -> player.sendActionBar(text.text()));
    }

    /** Un texte qui reste : {@link #hintAgain} le remet avant qu'il ne s'efface. */
    void hint(Message text) {
        run(() -> player.sendActionBar(hint = text.text()));
    }

    void hintAgain() {
        run(() -> player.sendActionBar(hint));
    }

    void silence() {
        run(() -> player.sendActionBar(Component.empty()));
    }

    void sound(String name, float volume, float pitch) {
        run(() -> player.playSound(player, name, SoundCategory.PLAYERS, volume, pitch));
    }

    // ------------------------------------------------------------------ son fil

    private void run(Runnable what) {
        manager.sight(() -> guarded(what));
    }

    private void later(Runnable what, int ms) {
        if (!thread.isShutdown()) {
            thread.schedule(() -> guarded(what), ms, TimeUnit.MILLISECONDS);
        }
    }

    private void guarded(Runnable what) {
        try {
            what.run();
            send();
        } catch (RuntimeException | LinkageError e) {
            batch.clear();
            scene = null;
            manager.plugin().getLogger().log(Level.WARNING, "BuildStick : quelque chose n'a pas pu se montrer", e);
        }
    }

    /** Tout ce qui a été préparé part d'un bloc : son jeu l'applique dans la même image. */
    private void send() {
        if (batch.isEmpty()) {
            return;
        }
        List<PacketWrapper<?>> all = List.copyOf(batch);
        batch.clear();
        if (user == null || !player.isConnected()) {
            return;
        }
        ChannelHelper.runInEventLoop(user.getChannel(), () -> {
            if (all.size() > 1) {
                user.writePacketSilently(new WrapperPlayServerBundle());
            }
            all.forEach(user::writePacketSilently);
            if (all.size() > 1) {
                user.writePacketSilently(new WrapperPlayServerBundle());
            }
            user.flushPackets();
        });
    }

    // ------------------------------------------------------------------ là où il regarde

    private void see() {
        asked.set(false);
        Scene s = scene;
        View v = view;
        if (s == null || !player.isConnected()) {
            return;
        }
        // en bateau ou à cheval, son jeu ne dit plus où il est
        Location feet = player.isInsideVehicle() ? player.getLocation() : new Location(s.world, v.x, v.y, v.z);
        Location eyes = new Location(s.world, feet.getX(), feet.getY() + player.getEyeHeight(), feet.getZ(), v.yaw, v.pitch);
        Aim a = aim(s.world, eyes, s.reach);
        int f = zoneFace(s, eyes, a);
        if (f >= 0) {
            a = null;
        }
        boolean sneak = player.isSneaking();
        long now = System.nanoTime();
        display.light(f, batch);
        if (s == seenIn && sneak == sneaking && (a == null ? seen == null : a.same(seen)) && now - readAt < 900_000_000L) {
            return;
        }
        seenIn = s;
        seen = a;
        sneaking = sneak;
        readAt = now;
        Step step = a == null ? null : step(s, a, sneak, SIDES[Math.round(v.yaw / 90) & 3]);
        if (step == null) {
            ghosts.clear();
            return;
        }
        if (step.item() != null && item(s) != step.item()) {
            shown = new Shown(s, step.item());
        }
        show(step, GhostBlocks.NEW);
    }

    private void show(Step step, double size) {
        ghosts.follow(step.cell(), step.over() ? GhostBlocks.OVER : size, step.shown(), step.aim().block().getWorld());
    }

    static Aim aim(World world, Location eyes, double reach) {
        RayTraceResult r = world.rayTraceBlocks(eyes, eyes.getDirection(), reach, FluidCollisionMode.NEVER, false);
        return r == null || r.getHitBlock() == null || r.getHitBlockFace() == null ? null : new Aim(r.getHitBlock(), r.getHitBlockFace(), r.getHitPosition());
    }

    private int zoneFace(Scene s, Location eyes, Aim a) {
        if (s.zone == null) {
            return -1;
        }
        double[] eye = WorkZone.eye(eyes), look = WorkZone.look(eyes);
        if (s.drawn != null && turned != s) {
            if (stillThere(s.drawn, eyes)) {
                int f = s.zone.face(eye, look, Double.POSITIVE_INFINITY);
                return f >= 0 ? f : s.zone.front(eye);
            }
            turned = s;
        }
        return s.zone.face(eye, look, a == null ? Double.POSITIVE_INFINITY : a.point().distance(eyes.toVector()) + 0.2);
    }

    /** Il n'a presque pas bougé, et regarde toujours par là. */
    static boolean stillThere(Location then, Location now) {
        return then.getWorld() == now.getWorld() && then.distanceSquared(now) < 4 && then.getDirection().dot(now.getDirection()) > 0.9945;
    }

    /** Ce qu'un clic ferait là ; null : rien, ou bien un bloc à contenu que seul le fil principal peut ouvrir ({@link #unsure}). */
    private Step step(Scene s, Aim a, boolean sneak, BlockFace facing) {
        Step step = StickSession.step(editor, a, s.mode, s.chosen, sneak, facing);
        if (step == null) {
            return null;
        }
        return switch (editor.preview(player, s.area, s.mode.action, step.cell().in(s.world), step.item())) {
            case YES -> step;
            case NO -> null;
            case UNSURE -> {
                unsure = new Unsure(s, a);
                yield null;
            }
        };
    }
}

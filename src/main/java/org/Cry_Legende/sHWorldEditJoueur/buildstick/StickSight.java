package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import com.github.retrooper.packetevents.netty.channel.ChannelHelper;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBundle;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.StickSession.Aim;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.StickSession.Mode;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.StickSession.Step;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.WorkZone.Grip;
import org.Cry_Legende.sHWorldEditJoueur.managers.Model;
import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneEditor;
import org.Cry_Legende.sHWorldEditJoueur.utils.Message;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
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
     * @param chosen le bloc choisi ; peut manquer s'il enlève
     * @param zone   sa zone, si elle est montrée : un clic est alors pour elle, et aucun bloc ne se montre ailleurs
     * @param area   les bords de son île, null s'il n'en a pas dans ce monde
     */
    record Scene(World world, Mode mode, Material chosen, WorkZone zone, int[] area, double reach) {
    }

    /** Où se tient le joueur et où il regarde, comme son jeu vient de le dire. */
    private record View(double x, double y, double z, float yaw, float pitch) {
    }

    /** Jusqu'à combien de blocs une zone les montre un par un ; au-delà, son voile suffit. */
    private static final int ONE_BY_ONE = 64;
    /** Une consigne reste d'un envoi à l'autre ({@link Lesson}), sans fondu. */
    private static final Title.Times GUIDE = Title.Times.times(Duration.ZERO, Duration.ofMillis(2600), Duration.ofMillis(300));

    private final StickManager manager;
    private final ZoneEditor editor;
    private final Player player;
    private final User user;
    private final ScheduledExecutorService thread;

    private volatile Scene scene;
    private volatile View view;
    private final AtomicBoolean asked = new AtomicBoolean();

    /** Le bloc que seul le fil principal peut ouvrir, avec la scène où c'est vrai. */
    private volatile Unsure unsure;

    private record Unsure(Scene in, Aim aim) {
    }

    // à ce fil seulement
    private final List<PacketWrapper<?>> batch = new ArrayList<>();
    /** Le bloc qu'il vise, et ceux d'une petite zone. */
    private final GhostBlocks ghosts = new GhostBlocks(batch), filled = new GhostBlocks(batch);
    private final ZoneDisplay display = new ZoneDisplay(true);
    private final ModelDisplay model = new ModelDisplay();
    private final Onlookers others = new Onlookers(this);
    /** Le modèle qu'il tient, null : aucun. */
    private volatile Carried carried;
    /** Le coin où il se montre. */
    private volatile int[] corner;
    private Carried placed;
    private Component carriedText = Component.empty();
    private Component hint = Component.empty();
    private Scene seenIn;
    private Aim seen;
    /** De quel côté il était tourné : un escalier, un four en dépendent. */
    private int seenSide;
    private long readAt;

    StickSight(StickManager manager, Player player, User user) {
        this.manager = manager;
        this.editor = manager.editor();
        this.player = player;
        this.user = user;
        this.thread = manager.sights();
        here();
    }

    // ------------------------------------------------------------------ de n'importe quel fil

    /** Il a bougé ou tourné la tête. NaN : comme avant. */
    void moved(double x, double y, double z, float yaw, float pitch) {
        View v = view;
        view = new View(Double.isNaN(x) ? v.x : x, Double.isNaN(x) ? v.y : y, Double.isNaN(x) ? v.z : z, Float.isNaN(yaw) ? v.yaw : yaw, Float.isNaN(yaw) ? v.pitch : pitch);
        refresh();
    }

    /**
     * Ses yeux, tels que son jeu vient de les dire. Le serveur les sait au tick suivant, et ignore son premier mouvement après une téléportation : un clic lu avec
     * ce qu'il en croit partirait dans l'ancienne direction.
     */
    Location eyes() {
        View v = view;
        World world = player.getWorld();
        // en bateau ou à cheval, son jeu ne dit plus où il est
        Location feet = player.isInsideVehicle() ? player.getLocation() : new Location(world, v.x, v.y, v.z);
        return new Location(world, feet.getX(), feet.getY() + player.getEyeHeight(), feet.getZ(), v.yaw, v.pitch);
    }

    /** Il prend un BuildStick en main : jusque là, ses mouvements ne se suivaient peut-être pas. */
    void here() {
        Location l = player.getLocation();
        view = new View(l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch());
    }

    /** À regarder de nouveau : le monde a pu changer devant lui. */
    void refresh() {
        if ((scene != null || carried != null) && asked.compareAndSet(false, true)) {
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

    /** Un bloc de cette scène que seul le fil principal peut ouvrir, null : aucun. Une seule fois. */
    Aim unsure(Scene in) {
        Unsure u = unsure;
        if (u == null) {
            return null;
        }
        unsure = null;
        return u.in == in ? u.aim : null;
    }

    // ------------------------------------------------------------------ sa zone

    /** Sa zone, à cette taille : son voile y glisse en tant de ticks. */
    void zone(WorkZone zone, int veil, int ticks, Location eyes) {
        int[] min = zone.min.clone(), max = zone.max.clone();
        run(() -> {
            display.show(min, max, veil, ticks, eyes, batch);
            others.zone(min, max, veil);
        });
    }

    /** Ceux qui voient sa zone, en plus de lui. */
    void others(List<Player> players) {
        run(() -> others.watch(players));
    }

    /** Le jeu de cet autre joueur vient de tout effacer. */
    void leave(UUID other) {
        run(() -> others.leave(other));
    }

    /** Ce qu'il tient d'elle s'allume. */
    void light(Grip grip) {
        run(() -> display.light(grip, batch));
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

    /** Ses blocs ne se montrent plus d'avance. */
    void unfill() {
        run(filled::clear);
    }

    /** Son étiquette, à ce point, vue d'aussi loin. {@code seen} : ce que les autres y lisent. */
    void label(Supplier<Message> text, double[] at, double far, Supplier<Message> seen) {
        run(() -> {
            display.say(text.get().text(), at[0], at[1], at[2], far, batch);
            others.say(seen);
        });
    }

    /** Le travail est fait : le voile se retire vers ce coin. */
    void closeZone(int[] corner, int veil, int ticks, Location eyes) {
        run(() -> {
            display.close(corner, veil, ticks, eyes, batch);
            others.close(corner, veil, ticks);
        });
    }

    void hideZone() {
        run(() -> {
            filled.clear();
            display.hide(batch);
            others.hide();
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

    // ------------------------------------------------------------------ le modèle qu'il tient

    /** Il le tient maintenant ainsi : sa boîte suit son regard, ses blocs avec elle dès qu'ils sont là ({@link #pieces}). */
    void carry(Carried next) {
        run(() -> {
            carried = next;
            // plus aucun côté ne se tire
            display.light(null, batch);
            place();
        });
    }

    void pieces(List<Model.Piece> pieces, Carried of) {
        run(() -> {
            // il l'a lâché ou tourné entre-temps
            if (carried != null && carried.sx() == of.sx() && carried.sz() == of.sz()) {
                model.show(pieces, corner, batch);
            }
        });
    }

    /** Son étiquette, et ce que les autres y lisent. */
    void carriedLabel(Supplier<Message> text, Supplier<Message> seen) {
        run(() -> {
            carriedText = text.get().text();
            others.say(seen);
            if (carried != null) {
                sayCarried();
            }
        });
    }

    /** Il ne le tient plus. */
    void uncarry() {
        run(() -> {
            carried = placed = null;
            corner = null;
            model.hide(batch);
            display.hide(batch);
            others.hide();
        });
    }

    /** Où il se montre maintenant, null : pas encore. */
    int[] corner() {
        return corner;
    }

    private void place() {
        Carried c = carried;
        Location eyes = eyes();
        if (eyes.getWorld() != c.world()) {
            return;
        }
        int[] at = c.corner(eyes);
        if (c != placed || !Arrays.equals(at, corner)) {
            placed = c;
            corner = at;
            int[] end = c.end(at);
            display.show(at, end, c.veil(), 2, eyes, batch);
            model.move(at, batch);
            others.zone(at, end, c.veil());
        }
        sayCarried();
    }

    private void sayCarried() {
        Location eyes = eyes();
        double[] p = Onlookers.spot(eyes, corner, carried.end(corner));
        display.say(carriedText, p[0], p[1], p[2], Math.sqrt(Math.pow(p[0] - eyes.getX(), 2) + Math.pow(p[1] - eyes.getY(), 2) + Math.pow(p[2] - eyes.getZ(), 2)), batch);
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

    /** Une consigne au viseur, le temps que la suivante vienne la remplacer. */
    void guide(Message text) {
        run(() -> player.showTitle(Title.title(Component.empty(), text.text(), GUIDE)));
    }

    void unguide() {
        run(player::clearTitle);
    }

    void sound(String name, float volume, float pitch) {
        run(() -> player.playSound(player, name, SoundCategory.PLAYERS, volume, pitch));
    }

    // ------------------------------------------------------------------ son fil

    private void run(Runnable what) {
        manager.sight(() -> guarded(what));
    }

    void later(Runnable what, int ms) {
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
            carried = null;
            manager.plugin().getLogger().log(Level.WARNING, "BuildStick : quelque chose n'a pas pu se montrer", e);
        }
    }

    private void send() {
        send(player, user, batch);
    }

    /** Tout ce qui a été préparé pour ce joueur part d'un bloc : son jeu l'applique dans la même image. */
    static void send(Player player, User user, List<PacketWrapper<?>> batch) {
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
        if (carried != null && player.isConnected()) {
            place();
            return;
        }
        if (s == null || !player.isConnected()) {
            return;
        }
        Location eyes = eyes();
        if (eyes.getWorld() != s.world) {
            return;
        }
        Aim a = aim(s.world, eyes, s.reach);
        if (s.zone != null) {
            display.light(grip(s.zone, eyes, a, s.reach), batch);
            a = null;
        }
        long now = System.nanoTime();
        int side = Math.round(v.yaw / 90) & 3;
        if (s == seenIn && (a == null ? seen == null : a.same(seen) && side == seenSide) && now - readAt < 900_000_000L) {
            return;
        }
        seenIn = s;
        seen = a;
        seenSide = side;
        readAt = now;
        Step step = a == null ? null : step(s, a);
        if (step == null) {
            ghosts.clear();
            return;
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

    /** Ce qu'il prendrait de cette zone en regardant là, null : il regarde ailleurs, ou un bloc la cache. De l'herbe devant elle ne la cache pas. */
    static Grip grip(WorkZone zone, Location eyes, Aim a, double reach) {
        double before = Double.POSITIVE_INFINITY;
        if (a != null) {
            Vector hit = a.point();
            if (a.block().isPassable()) {
                RayTraceResult r = eyes.getWorld().rayTraceBlocks(eyes, eyes.getDirection(), reach, FluidCollisionMode.NEVER, true);
                hit = r == null ? null : r.getHitPosition();
            }
            before = hit == null ? before : hit.distance(eyes.toVector()) + 0.2;
        }
        return zone.grip(WorkZone.eye(eyes), WorkZone.look(eyes), before);
    }

    /** Ce qu'un clic ferait là ; null : rien, ou bien un bloc à contenu que seul le fil principal peut ouvrir ({@link #unsure}). */
    private Step step(Scene s, Aim a) {
        Step step = StickSession.step(editor, manager.shapes(), player, a, s.mode, s.chosen);
        if (step == null) {
            return null;
        }
        return switch (editor.preview(player, s.area, s.mode.action, step.cell().in(s.world), step.block())) {
            case YES -> step;
            case NO -> null;
            case UNSURE -> {
                unsure = new Unsure(s, a);
                yield null;
            }
        };
    }
}

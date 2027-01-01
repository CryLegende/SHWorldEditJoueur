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
import org.Cry_Legende.socle.RideauPaquets;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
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

    /** Jusqu'à combien de blocs une zone les montre un par un ; au-delà, son cadre suffit. */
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
    /** Où il était à la fin du tick d'avant de son jeu. */
    private volatile View last;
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
    private final KeysDisplay keys = new KeysDisplay();
    private final Onlookers others;
    private final Guide guide = new Guide();
    /** Le modèle qu'il tient, null : aucun. */
    private volatile Carried carried;
    /** Le coin où il se montre, et à quelle distance il se tient. */
    private volatile int[] corner;
    private volatile Follow follow = Follow.at(0);
    private Carried placed;
    /** Ses chantiers proches, par numéro. */
    private final Map<Integer, SiteView> sites = new HashMap<>();
    /** Ceux que son regard peut toucher, vide sans BuildStick en main ; et le numéro de celui qu'il touche, 0 : aucun. */
    private volatile List<Target> targets = List.of();
    private volatile int aimed;
    /** Son bouton est enfoncé : ce qui est allumé le reste. */
    private boolean still;
    /** Une étiquette a changé de texte ou de place : deux se recouvrent peut-être. */
    private boolean tangled;
    /** Ce qui vient de partir et qu'un mur peut cacher. */
    private final List<PacketWrapper<?>> walls = new ArrayList<>();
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
        this.others = new Onlookers(manager, this);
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
        return eyes(view);
    }

    /**
     * Son jeu finit un tick : d'où il a cherché le bloc visé au début de ce tick. Il était encore là où il l'avait dit au tick d'avant, mais il avait déjà tourné la tête. Fil réseau.
     */
    Location ticked() {
        View now = view, before = last;
        last = now;
        return eyes(new View(before.x, before.y, before.z, now.yaw, now.pitch));
    }

    private Location eyes(View v) {
        World world = player.getWorld();
        // en bateau ou à cheval, son jeu ne dit plus où il est
        Location feet = player.isInsideVehicle() ? player.getLocation() : new Location(world, v.x, v.y, v.z);
        return new Location(world, feet.getX(), feet.getY() + player.getEyeHeight(), feet.getZ(), v.yaw, v.pitch);
    }

    /** Il prend un BuildStick en main : jusque là, ses mouvements ne se suivaient peut-être pas. */
    void here() {
        Location l = player.getLocation();
        view = last = new View(l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch());
    }

    /** Il vise l'un de ses chantiers. */
    boolean aiming() {
        return aimed != 0;
    }

    /** À regarder de nouveau : le monde a pu changer devant lui. */
    void refresh() {
        if ((scene != null || carried != null || !targets.isEmpty()) && asked.compareAndSet(false, true)) {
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
        run(() -> {
            scene = null;
            still = true;
        });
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

    /** Sa zone, à cette taille et dans ces couleurs : elle y glisse en tant de ticks. */
    void zone(WorkZone zone, Look look, int ticks, Location eyes) {
        int[] min = zone.min.clone(), max = zone.max.clone();
        run(() -> {
            display.show(min, max, look, ticks, eyes, batch);
            others.zone(min, max, look);
        });
    }

    /** Ceux qui voient sa zone, en plus de lui. */
    void others(List<Player> players) {
        run(() -> others.watch(players));
    }

    /** Le jeu de cet autre joueur vient de tout effacer. */
    void leave(UUID other) {
        run(() -> {
            others.leave(other);
            sites.values().forEach(site -> site.others.leave(other));
        });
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
            tangled = true;
            display.say(text.get().text(), at[0], at[1], at[2], far, batch);
            others.say(seen);
        });
    }

    /** Le travail est fait : elle se retire vers ce coin. */
    void closeZone(int[] corner, Look look, int ticks, Location eyes) {
        run(() -> {
            tangled = true;
            display.close(corner, look, ticks, eyes, batch);
            others.close(corner, look, ticks);
        });
    }

    void hideZone() {
        run(() -> {
            tangled = true;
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

    // ------------------------------------------------------------------ ses chantiers

    /** Ceux que son regard peut toucher à partir de maintenant : celui qu'il vise s'allume. */
    void targets(List<Target> next) {
        run(() -> {
            targets = next;
            still = false;
            if (next.isEmpty()) {
                aim(0, eyes());
                if (carried != null) {
                    place();
                }
            } else {
                see();
            }
        });
    }

    /** Ce chantier, là où il en est. */
    void site(int id, int[] min, int[] max, Look look, int ticks, Location eyes) {
        run(() -> {
            tangled = true;
            sites.computeIfAbsent(id, i -> new SiteView(manager, this, i)).show(min, max, look, ticks, eyes, batch);
        });
    }

    /** Ce chantier dort : seuls ses blocs se montrent. */
    void siteAsleep(int id) {
        run(() -> {
            tangled = true;
            aimed = aimed == id ? 0 : aimed;
            sites.computeIfAbsent(id, i -> new SiteView(manager, this, i)).bare(batch);
        });
    }

    /** Ses blocs, comptés depuis ce coin. {@code over} : ils recouvrent ceux du monde. */
    void sitePieces(int id, List<Model.Piece> pieces, int[] corner, boolean over) {
        run(() -> {
            SiteView site = sites.get(id);
            if (site != null) {
                site.pieces(pieces, corner, over, batch, walls);
            }
        });
    }

    /**
     * Ce qui s'y lit de loin, puis quand il le vise, et ce que les autres y lisent, null : rien.
     *
     * @param changes un clic changerait son bloc
     */
    void siteLabel(int id, Supplier<Message> brief, Supplier<Message> full, Supplier<Message> seen, boolean changes, Location eyes) {
        run(() -> {
            SiteView site = sites.get(id);
            if (site != null) {
                tangled = true;
                site.say(brief.get().text(), full.get().text(), changes, eyes, batch);
                if (seen != null) {
                    site.others.say(seen);
                }
            }
        });
    }

    void siteOthers(int id, List<Player> players) {
        run(() -> {
            SiteView site = sites.get(id);
            if (site != null) {
                site.others.watch(players);
            }
        });
    }

    /** Il est fini : son cadre se retire vers ce coin, puis plus rien n'en reste. */
    void closeSite(int id, int[] corner, Location eyes) {
        run(() -> {
            SiteView site = sites.remove(id);
            if (site != null) {
                aimed = aimed == id ? 0 : aimed;
                tangled = true;
                site.close(corner, 3, eyes, batch, walls);
                later(() -> site.hide(batch, walls), 200);
            }
        });
    }

    void hideSite(int id) {
        run(() -> {
            SiteView site = sites.remove(id);
            if (site != null) {
                aimed = aimed == id ? 0 : aimed;
                tangled = true;
                site.hide(batch, walls);
            }
        });
    }

    /** Il vise ce chantier maintenant. 0 : aucun. */
    private void aim(int id, Location eyes) {
        if (id == aimed) {
            return;
        }
        SiteView before = sites.get(aimed), now = sites.get(id);
        aimed = id;
        tangled = true;
        if (before != null) {
            before.aimed(false, eyes, batch);
        }
        if (now != null) {
            now.aimed(true, eyes, batch);
        }
    }

    /**
     * Deux textes au même endroit de l'écran : l'étiquette de ce qu'il fait d'abord, puis la consigne au viseur, l'étiquette du chantier qu'il vise, celles des
     * autres chantiers, et celles des autres joueurs.
     */
    void untangle(List<PacketWrapper<?>> batch) {
        tangled = false;
        List<ZoneDisplay> theirs = manager.theirs(player.getUniqueId());
        if (sites.isEmpty() && theirs.isEmpty() && guide.text == null) {
            return;
        }
        // sans BuildStick en main, son regard ne se suit pas
        Location eyes = guide.text == null ? player.getEyeLocation() : eyes();
        SiteView first = sites.get(aimed);
        List<Labels.Text> all = new ArrayList<>();
        all.add(display);
        all.add(guide);
        if (first != null) {
            all.add(first.display);
        }
        all.addAll(Labels.nearest(eyes, sites.values().stream().filter(site -> site != first).map(site -> site.display).toList()));
        all.addAll(Labels.nearest(eyes, theirs));
        Labels.untangle(eyes, all, batch);
    }

    // ------------------------------------------------------------------ le modèle qu'il tient

    /** Il le tient maintenant ainsi : sa boîte suit son regard, ses blocs avec elle dès qu'ils sont là ({@link #pieces}). {@code root} : le coin d'où il vient, null : aucun. */
    void carry(Carried next, int[] root) {
        run(() -> {
            // là où il se tient d'abord, puis la distance suit son regard
            int[] from = next.fixed() != null ? next.fixed() : carried == null ? root : carried.fixed();
            if (from != null || carried == null) {
                follow = next.start(from, eyes());
            }
            carried = next;
            if (next.claims()) {
                aim(0, eyes());
            }
            // plus aucun côté ne se tire
            display.light(null, batch);
            if (aimed == 0) {
                place();
            }
        });
    }

    void pieces(List<Model.Piece> pieces, Carried of) {
        run(() -> {
            // il l'a lâché ou tourné entre-temps
            if (carried != null && carried.sx() == of.sx() && carried.sz() == of.sz()) {
                model.show(pieces, corner != null ? corner : away(), batch);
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

    /** Où il serait pour ces yeux-là, ceux d'un clic : son jeu les dit plus tôt que son mouvement. */
    int[] corner(Carried c, Location eyes) {
        return c.fixed() != null ? c.fixed() : c.spot(follow, corner, eyes, System.nanoTime()).corner();
    }

    /** Les touches qui bougent ce qu'il tient, chacune à ce point ; null : elles ne bougent que lui. */
    void keys(double[][] at) {
        run(() -> {
            if (at == null) {
                keys.hide(batch);
            } else {
                keys.show(at, eyes(), manager.config(), batch);
            }
        });
    }

    /** Là-haut, rien de lui ne se voit. */
    private int[] away() {
        Location eyes = eyes();
        return new int[] {eyes.getBlockX(), 3000, eyes.getBlockZ()};
    }

    /** Il vise un chantier : ce qu'il tient s'efface, un clic n'est pas pour lui. */
    private void putAside() {
        if (corner != null) {
            corner = null;
            placed = null;
            model.move(away(), batch);
            display.hide(batch);
            others.hide();
        }
    }

    private void place() {
        Carried c = carried;
        Location eyes = eyes();
        if (eyes.getWorld() != c.world()) {
            return;
        }
        int[] at = c.fixed();
        if (at == null) {
            Carried.Spot spot = c.spot(follow, corner, eyes, System.nanoTime());
            if (spot.follow().waits() && !follow.waits()) {
                // s'il ne bouge plus, rien d'autre ne le ferait regarder de nouveau
                later(this::see, Follow.WAIT + 10);
            }
            follow = spot.follow();
            at = spot.corner();
        }
        if (c != placed || !Arrays.equals(at, corner)) {
            placed = c;
            corner = at;
            int[] end = c.end(at);
            display.show(at, end, c.look(), 2, eyes, batch);
            model.move(at, batch);
            others.zone(at, end, c.look());
        }
        sayCarried();
    }

    private void sayCarried() {
        if (corner == null) {
            return;
        }
        tangled = true;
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
        run(() -> guide.say(text.text()));
    }

    void unguide() {
        run(guide::clear);
    }

    /** La consigne au viseur. L'étiquette de sa zone dit la même chose, avec les nombres : quand elle passe par là, c'est elle qui se lit. */
    private final class Guide implements Labels.Text {
        private Component text;
        private boolean mute;

        void say(Component next) {
            text = next;
            tangled = true;
            if (!mute) {
                show();
            }
        }

        void clear() {
            text = null;
            mute = false;
            tangled = true;
            player.clearTitle();
        }

        private void show() {
            player.showTitle(Title.title(Component.empty(), text, GUIDE));
        }

        @Override
        public Labels.Label label() {
            return text == null ? null : Labels.guide(eyes(), text);
        }

        @Override
        public boolean mute() {
            return mute;
        }

        @Override
        public void mute(boolean on, List<PacketWrapper<?>> batch) {
            if (on == mute || text == null) {
                return;
            }
            mute = on;
            if (on) {
                player.clearTitle();
            } else {
                show();
            }
        }
    }

    /** {@code volume} et {@code pitch} : de combien ils changent ceux de buildsticks.yml. */
    void sound(Cue cue, float volume, float pitch) {
        run(() -> manager.config().getSticks().play(player, cue, volume, pitch));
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
            walls.clear();
            scene = null;
            carried = null;
            manager.plugin().getLogger().log(Level.WARNING, "BuildStick : quelque chose n'a pas pu se montrer", e);
        }
    }

    private void send() {
        if (tangled) {
            untangle(batch);
        }
        send(player, user, batch);
        if (!walls.isEmpty()) {
            List<PacketWrapper<?>> gone = List.copyOf(walls);
            walls.clear();
            RideauPaquets.voir(player, gone);
        }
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
        Carried c = carried;
        List<Target> near = targets;
        if (s == null && c == null && near.isEmpty() || !player.isConnected()) {
            return;
        }
        // la consigne suit son regard, les étiquettes non
        tangled |= guide.text != null;
        Location eyes = eyes();
        if (s != null && eyes.getWorld() != s.world || c != null && eyes.getWorld() != c.world()) {
            return;
        }
        double reach = manager.config().getSticks().reach;
        Aim a = s == null && near.isEmpty() ? null : aim(eyes.getWorld(), eyes, reach);
        double before = before(eyes, a, reach);
        Grip grip = s == null || s.zone == null ? null : s.zone.grip(WorkZone.eye(eyes), WorkZone.look(eyes), before);
        if (!still && !near.isEmpty()) {
            Target t = grip != null || c != null && c.claims() ? null : Target.aimed(near, WorkZone.eye(eyes), WorkZone.look(eyes), Math.min(before, reach));
            aim(t == null ? 0 : t.id(), eyes);
        }
        if (c != null) {
            if (aimed == 0) {
                place();
            } else {
                putAside();
            }
            return;
        }
        if (s == null) {
            return;
        }
        if (s.zone != null) {
            display.light(grip, batch);
        }
        if (s.zone != null || aimed != 0) {
            // un clic est pour elle, ou pour lui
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
        return zone.grip(WorkZone.eye(eyes), WorkZone.look(eyes), before(eyes, a, reach));
    }

    /** Jusqu'où porte son regard avant le bloc plein qui l'arrête, l'entrée de ce bloc comprise. L'herbe et les torches n'arrêtent rien. */
    static double before(Location eyes, Aim a, double reach) {
        if (a == null) {
            return Double.POSITIVE_INFINITY;
        }
        Vector hit = a.point();
        if (a.block().isPassable()) {
            RayTraceResult r = eyes.getWorld().rayTraceBlocks(eyes, eyes.getDirection(), reach, FluidCollisionMode.NEVER, true);
            hit = r == null ? null : r.getHitPosition();
        }
        return hit == null ? Double.POSITIVE_INFINITY : hit.distance(eyes.toVector()) + 0.2;
    }

    /** Ce qu'un clic ferait là ; null : rien, ou bien un bloc à contenu que seul le fil principal peut ouvrir ({@link #unsure}). */
    private Step step(Scene s, Aim a) {
        Step step = StickSession.step(editor, manager.shapes(), manager.config().getSticks(), player, a, s.mode, s.chosen);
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

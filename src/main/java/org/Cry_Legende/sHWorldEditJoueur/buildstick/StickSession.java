package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.netty.channel.ChannelHelper;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBundle;
import net.kyori.adventure.text.Component;
import org.Cry_Legende.sHWorldEditJoueur.api.BuildSticks;
import org.Cry_Legende.sHWorldEditJoueur.api.PlayerBuildStickEvent;
import org.Cry_Legende.sHWorldEditJoueur.api.PlayerBuildStickEvent.Moment;
import org.Cry_Legende.sHWorldEditJoueur.config.ConfigManager;
import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneEditor;
import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneEditor.Action;
import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneEditor.Result;
import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneEditor.Stop;
import org.Cry_Legende.sHWorldEditJoueur.utils.Common;
import org.Cry_Legende.sHWorldEditJoueur.utils.Message;
import org.Cry_Legende.sHWorldEditJoueur.utils.Kind;
import org.bukkit.Bukkit;
import org.bukkit.EntityEffect;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.SoundCategory;
import org.bukkit.SoundGroup;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.logging.Level;

/**
 * Ce que fait un BuildStick dans la main d'un joueur. Un clic change le bloc visé ; bouton tenu, le joueur dessine une zone du regard, qu'un clic
 * remplit ou vide ensuite. Il montre toujours d'avance ce qu'un clic ferait.
 *
 * <p>Une zone dessinée n'est jamais perdue : elle attend le joueur, même s'il change d'objet, de monde, ou n'a pas encore les blocs. Il la revoit dès
 * qu'il revient près d'elle avec un BuildStick en main.
 *
 * <p>Rien ne le fait attendre : un clic agit dans le tick où il arrive. {@link ZoneEditor} lit les zones sur un autre fil et change leurs blocs par
 * tranches ; le reste se passe sur le fil principal ({@link #tick}), où les clics, qui arrivent d'ailleurs, attendent leur tour. Ce qui est montré n'existe
 * que chez ce joueur.
 */
final class StickSession {

    enum Mode {
        SET(Action.SET, 0x4860E07C, null),
        REMOVE(Action.REMOVE, 0x58FF9A3C, Material.ORANGE_STAINED_GLASS);

        final Action action;
        /** La couleur du voile sur la zone (transparence, rouge, vert, bleu), et le verre qui l'annonce. */
        final int veil;
        final Material glass;
        /** Son nom dans messages.yml et buildsticks.yml. */
        final String key = name().toLowerCase(Locale.ROOT);

        Mode(Action action, int veil, Material glass) {
            this.action = action;
            this.veil = veil;
            this.glass = glass;
        }

        Mode other() {
            return this == SET ? REMOVE : SET;
        }
    }

    /** Jusqu'à combien de blocs une zone les montre un par un ; au-delà, son voile suffit. */
    private static final int ONE_BY_ONE = 64;
    /** Bouton tenu moins longtemps (ticks), c'est un clic, même un peu lent sur une zone qui n'a pas bougé. */
    private static final int CLICK = 4, SLOW_CLICK = 12;
    /** Des clics plus rapprochés que cela (ticks) sont le même élan : ceux qui suivent la fin d'une zone n'y ajoutent rien. */
    private static final int BURST = 6;
    /** Au bout de combien de ticks on relit le monde devant un regard immobile. */
    private static final int REREAD = 20;
    /** Demandes qui attendent au plus, et combien passent par tick : un jeu modifié peut en envoyer des centaines. */
    private static final int WAITING = 16, PER_TICK = 4;
    /** Cases changées à la fois : moins d'une milliseconde. */
    private static final int SLICE = 1024;
    /** D'aussi loin qu'on touche un bloc sans BuildStick, créatif compris. */
    private static final double TOUCH = 5.2;
    /** Deux coups de bras si proches sont le même clic (ns). */
    private static final long SAME_CLICK = 130_000_000L;

    /** Ce qu'il vise. */
    private record Aim(Block block, BlockFace face, Vector point) {
        /** Le même bloc, par la même face et la même moitié : un clic y ferait la même chose. */
        boolean same(Aim o) {
            return o != null && face == o.face && block.equals(o.block) && point.getY() - block.getY() > 0.5 == o.point.getY() - o.block.getY() > 0.5;
        }
    }

    /**
     * Ce qu'un simple clic ferait.
     *
     * @param cell  la case changée
     * @param over  elle a déjà un bloc, qui s'en va
     * @param block celui qui viendra, null : aucun, il s'enlève
     * @param item  son objet, et combien il en faut
     */
    private record Step(Aim aim, Cell cell, boolean over, BlockData block, Material item, int each) {
    }

    /** Une zone et ce qu'elle deviendra. */
    record Plan(WorkZone zone, Aim from, Mode mode, BlockData block, Material item, int each) {
    }

    private final StickManager manager;
    private final ConfigManager config;
    private final ZoneEditor editor;
    private final Player player;
    private final User user;
    /** Son jeu dit quand il relâche le bouton. Sinon (joueur Bedrock, jeu d'avant la 1.21.2), une zone se dessine d'un clic à l'autre. */
    private final boolean canHold;

    private final List<PacketWrapper<?>> batch = new ArrayList<>();
    /** Les blocs montrés : celui qu'il vise, et ceux d'une petite zone. */
    private final GhostBlocks aimed = new GhostBlocks(batch), filled = new GhostBlocks(batch);
    private final ZoneDisplay display = new ZoneDisplay();
    /** Ce que ses clics demandent, dans l'ordre, et dans quelle case était alors son BuildStick : il a pu changer d'objet juste après, son clic compte. */
    private final Queue<Request> requests = new ArrayBlockingQueue<>(WAITING);

    private record Request(int slot, Runnable what) {
    }
    /** Les grandes zones de plusieurs joueurs ne se recomptent pas toutes au même tick. */
    private final int phase;

    // ce que dit son jeu, écrit par le fil réseau (StickPackets)
    /** La case qu'il a en main, et celles de sa barre où il y a un BuildStick. */
    private volatile int hand;
    private volatile int carries;
    /** Il tient le bouton droit. */
    private volatile boolean using;
    /** Combien de fois il l'a relâché, et combien l'étaient déjà à son dernier clic de près, que le serveur annonce un peu plus tard. */
    private volatile int releases, releasesBefore;
    /** Son jeu a tout effacé (il est réapparu, son skin a changé) : ce qu'on lui montrait n'existe plus. */
    private volatile boolean wiped;
    /** Son dernier coup de bras (ns). */
    private volatile long swungAt = System.nanoTime() - 1_000_000_000L;
    /** Son dernier clic sur un bloc de près, sur un bloc de loin, sur une créature (ns). Pour le seul fil réseau. */
    long closeAt = swungAt, farAt = swungAt, touchedAt = swungAt;

    private volatile Mode mode = Mode.SET;
    /** Celui qu'il a en main, null : aucun. Relu quand sa main change, et de temps en temps. */
    private volatile StickItems.Stick stick;
    private volatile boolean dirty = true;
    private int slot = -1;
    private boolean out, allowed;
    /** Une erreur l'a arrêtée ({@link #stop}). */
    private boolean stopped;
    private int allowedUntil;
    /** Le bloc qu'il poserait : celui qu'il a choisi, sinon le dernier visé. */
    private Material carried;

    // au repos
    private Step step;
    private Aim looked;
    private int readAt, plannedAt;
    private Location eyes;
    private boolean sneaking;
    /** La face de sa zone qu'il regarde, -1 : aucune. */
    private int hovered = -1;
    /** Il vient de la dessiner : d'où, et vers où il regardait en relâchant. Tant qu'il ne détourne pas les yeux, son clic est pour elle. */
    private Location drawnFrom;

    // le bouton
    private boolean held, onZone, drawing, pulling, moved;
    private int pressedAt, face;
    private WorkZone trace;
    private int[] traceFrom;
    private Aim pressed;

    // la zone
    private Plan plan;
    /** Ce que la dernière lecture y a trouvé, null : pas encore lue ; celles qui ont déjà un bloc, et combien. */
    private long[] cells;
    private BitSet over;
    private int replaced;
    /** La lecture qu'on attend : son numéro, quand elle est partie, et quoi faire quand elle arrivera (null : aucune). */
    private int reading, readingSince;
    private Runnable whenRead;

    /** Des blocs en train de changer. */
    private static final class Work {
        final ZoneEditor.Edit edit;
        final World world;
        /** Sa zone, null pour un simple clic ou pour défaire. */
        final Plan zone;
        final Material item;
        final boolean removes, undoes;
        /** Les clôtures, murets, vitres et escaliers autour se relient à ce qui change. */
        final boolean joins;
        final GhostBlocks ghosts;
        /** Combien de cases en tout, combien sont faites, et ce que le BuildStick n'a pas encore payé. */
        final int wanted;
        /** La case du BuildStick qui paie : il peut prendre autre chose en main, tant qu'il ne la vide pas. */
        final int slot;
        /** Ce qu'il lui reste à payer, au moins, tant que c'est le même. */
        int left;
        int changed, owed;
        Result last;

        Work(ZoneEditor.Edit edit, World world, Plan zone, Material item, boolean removes, boolean undoes, boolean joins, GhostBlocks ghosts, int wanted, int slot, int left) {
            this.edit = edit;
            this.world = world;
            this.zone = zone;
            this.item = item;
            this.removes = removes;
            this.undoes = undoes;
            this.joins = joins;
            this.ghosts = ghosts;
            this.wanted = wanted;
            this.slot = slot;
            this.left = left;
        }
    }

    private Work work;
    /** Une zone finie : son voile se retire une fois les vrais blocs arrivés chez lui. */
    private record Curtain(WorkZone zone, int color, int at) {
    }

    private Curtain curtain;
    private Component hint;
    private int hintUntil, explainedAt = -1000, changedAt = -1000, clickedAt = -1000, blindUntil;
    /** Jusqu'à quand un simple clic n'est que la suite de ceux qui ont fini une zone (à droite) ou qui l'ont effacée (à gauche), et s'il en est un. */
    private int burstUntil = -1000, erasedUntil = -1000;
    private boolean burst;
    /** Ce que la dernière fois a coûté au BuildStick, et qu'il n'a pas retrouvé : la défaire ne lui rend jamais plus. */
    private int charged;

    StickSession(StickManager manager, Player player, Plan kept) {
        this.manager = manager;
        this.config = manager.config();
        this.editor = manager.editor();
        this.player = player;
        this.plan = kept;
        if (kept != null) {
            mode = kept.mode;
        }
        user = PacketEvents.getAPI().getPlayerManager().getUser(player);
        // un compte Bedrock lié à un compte Java porte l'identité du second : seule la marque de son jeu le trahit
        canHold = user != null && player.getUniqueId().getMostSignificantBits() != 0 && !"Geyser".equalsIgnoreCase(player.getClientBrandName())
            && user.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_2);
        phase = player.getEntityId() & 0xFFFF;
        hand = player.getInventory().getHeldItemSlot();
    }

    // ------------------------------------------------------------------ ce que demandent ses clics (de n'importe quel fil)

    /** Il change de case. */
    void hand(int slot) {
        hand = slot;
        dirty = true;
    }

    /** La case qu'il a en main, telle que son jeu vient de la dire. */
    int hand() {
        return hand;
    }

    /** Il a un BuildStick en main, maintenant : le serveur ne le sait qu'au tick suivant. */
    boolean holds() {
        return (carries >> hand & 1) != 0;
    }

    private void request(int slot, Runnable what) {
        requests.offer(new Request(slot, what));
    }

    /** Ce point est plus loin que la main ne porte. */
    boolean far(Vector point) {
        return point.distanceSquared(player.getEyeLocation().toVector()) > TOUCH * TOUCH;
    }

    /** De près, le clic passe par le serveur, qui l'annonce ensuite ({@link #press(Block, BlockFace, Vector)}). */
    void near() {
        releasesBefore = releases;
    }

    /** Le clic droit sur un bloc, avec le BuildStick de cette case. */
    void press(int slot, Block block, BlockFace face, Vector point) {
        Aim a = new Aim(block, face, point);
        boolean close = !far(point);
        request(slot, () -> {
            press(a, null);
            // il a déjà relâché le bouton pendant que le serveur annonçait ce clic
            if (close && held && canHold && !using && releases != releasesBefore) {
                letGo();
            }
        });
    }

    /** Le clic droit dans le vide, en regardant par là. */
    void pressAir(float yaw, float pitch) {
        request(hand, () -> {
            Location now = player.getEyeLocation();
            now.setYaw(yaw);
            now.setPitch(pitch);
            press(null, now);
        });
    }

    void hold() {
        using = canHold;
    }

    void release() {
        if (!canHold) {
            return;
        }
        using = false;
        releases++;
        request(hand, () -> {
            if (held) {
                letGo();
            }
        });
    }

    /** Un autre plugin garde ce bloc : hors de son île, ou protégé. */
    void denied(int slot) {
        request(slot, () -> {
            if (!held) {
                refuse("stick-bar-denied", null);
            } else if (!canHold) {
                // ce clic-là finissait sa zone
                letGo();
            }
        });
    }

    /** Un clic gauche. Bouton tenu, son jeu le redit à chaque bloc qu'il croise, et le serveur l'annonce parfois encore dans le vide : seul le premier compte. */
    boolean newLeftClick() {
        long last = swungAt;
        swung();
        return swungAt - last >= SAME_CLICK;
    }

    /** Son bras bouge : son jeu le redit à chaque tick tant que le bouton gauche est tenu. */
    void swung() {
        swungAt = System.nanoTime();
    }

    void left(int slot) {
        request(slot, this::eraseOrSwitch);
    }

    void pick(int slot, Block block) {
        Material material = block.getBlockData().getPlacementMaterial();
        request(slot, () -> choose(material, false));
    }

    /** Son jeu a tout effacé : dans un instant, on lui montre tout de nouveau. */
    void wiped() {
        wiped = true;
    }

    Player player() {
        return player;
    }

    void ask(int slot, Runnable request) {
        request(slot, request);
    }

    /** Ce qu'il a en main a peut-être changé. */
    void dirty() {
        dirty = true;
    }

    Mode mode() {
        return mode;
    }

    StickItems.Stick stick() {
        return stick;
    }

    // ------------------------------------------------------------------ un tick

    void tick(int tick) {
        if (stopped) {
            requests.clear();
            readHand(tick);
            return;
        }
        // ce qu'il a demandé avant de changer de case ; et s'il en change le bouton encore enfoncé, son clic compte quand même
        serve(false);
        if (held && player.getInventory().getHeldItemSlot() != slot) {
            letGo();
        }
        readHand(tick);
        if (wiped) {
            wiped = false;
            hideZone();
            aimed.clear();
            again();
            // le temps que son jeu ait de nouveau le monde autour de lui
            blindUntil = tick + 20;
        }
        if (curtain != null) {
            close(tick);
        }
        if (stick == null) {
            requests.clear();
            putAway();
        } else {
            if (!out) {
                takeOut(tick);
            }
            watchZone(tick);
            serve(true);
            if (stick == null) {
                held = false;
            } else if (held) {
                hold(tick);
            } else if (work == null) {
                if (display.shown() && curtain == null) {
                    refresh(tick);
                }
                if (tick >= blindUntil) {
                    rest(tick);
                }
            }
            if (hint != null && tick % 20 == 0) {
                if (tick > hintUntil) {
                    hint = null;
                } else {
                    player.sendActionBar(hint);
                }
            }
        }
        send();
    }

    /**
     * Fait ce que demandent les clics donnés avec le BuildStick de cette case. Une grande zone se finit avant le clic d'après. {@code others} : ceux donnés
     * avec une autre case s'oublient.
     */
    private void serve(boolean others) {
        for (int i = 0; i < PER_TICK && work == null && stick != null && requests.peek() instanceof Request r && (others || r.slot == slot); i++) {
            requests.poll();
            // l'objet a pu quitter la case depuis ; et sur sa dernière utilisation, il disparaît
            reread();
            if (stick != null && r.slot == slot) {
                r.what.run();
            }
        }
    }

    // ------------------------------------------------------------------ ce qu'on en dit aux autres plugins

    BuildSticks.Work work() {
        return stick == null ? null : new BuildSticks.Work(carried, mode == Mode.REMOVE);
    }

    private PlayerBuildStickEvent tell(Moment moment, int amount) {
        // il a déjà autre chose en main : son geste n'est plus celui d'un BuildStick
        if (!PlayerBuildStickEvent.hasListeners() || player.getInventory().getHeldItemSlot() != slot) {
            return null;
        }
        PlayerBuildStickEvent event = new PlayerBuildStickEvent(player, moment, new BuildSticks.Work(carried, mode == Mode.REMOVE), amount);
        Bukkit.getPluginManager().callEvent(event);
        return event;
    }

    private void tell(Moment moment) {
        tell(moment, 0);
    }

    // ------------------------------------------------------------------ ce qu'il a en main

    /** Relit l'objet qu'il a en main, juste avant d'écrire dessus. */
    private void reread() {
        if (stick != null) {
            stick = manager.items().read(player.getInventory().getItem(slot));
        }
    }

    /** Relit ce qu'il a en main, s'il le faut. */
    private void readHand(int tick) {
        int s = player.getInventory().getHeldItemSlot();
        if (!dirty && s == slot && tick % 10 != 0) {
            return;
        }
        dirty = false;
        slot = s;
        int all = 0;
        for (int i = 0; i < 9; i++) {
            all |= manager.items().read(player.getInventory().getItem(i)) == null ? 0 : 1 << i;
        }
        carries = all;
        GameMode g = player.getGameMode();
        StickItems.Stick read = player.isDead() || g == GameMode.SPECTATOR || g == GameMode.ADVENTURE ? null : manager.items().read(player.getInventory().getItemInMainHand());
        if (read != null && tick >= allowedUntil) {
            allowed = player.hasPermission(StickManager.PERMISSION);
            allowedUntil = tick + 100;
        }
        stick = read != null && allowed ? read : null;
    }

    /** Le voile d'une zone finie se retire vers son dernier coin. */
    private void close(int tick) {
        if (tick == curtain.at) {
            display.close(curtain.zone.last(), curtain.color, 3, player.getEyeLocation(), batch);
        } else if (tick > curtain.at + 3) {
            curtain = null;
            display.hide(batch);
        }
    }

    /** Il vient de le prendre en main. */
    private void takeOut(int tick) {
        out = true;
        carried = null;
        dress(stick.block() != null ? stick.block() : Material.STONE_BRICKS);
        hint(tick);
    }

    /** Il a autre chose en main : plus rien ne se voit. Sa zone l'attend. */
    private void putAway() {
        if (!out) {
            return;
        }
        out = false;
        using = false;
        if (held) {
            held = drawing = pulling = false;
        }
        hideZone();
        aimed.clear();
        again();
        if (hint != null) {
            player.sendActionBar(Component.empty());
        }
        hint = null;
    }

    // ------------------------------------------------------------------ montrer, cacher, oublier la zone

    private boolean besideZone() {
        return plan.zone.world.equals(player.getWorld().getUID()) && plan.zone.distance(WorkZone.eye(player.getEyeLocation())) <= config.getSticks().visible;
    }

    /** Il s'est approché de sa zone, ou éloigné. */
    private void watchZone(int tick) {
        if (plan == null || held || work != null || curtain != null || tick < blindUntil || besideZone() == display.shown()) {
            return;
        }
        if (display.shown()) {
            hideZone();
        } else if (whenRead != null && tick - readingSince < 2 * REREAD) {
            // elle est en train de se lire
            return;
        } else if (plan.mode != mode) {
            adapt();
        } else {
            read(this::settleOrForget);
        }
    }

    private void hideZone() {
        drawnFrom = null;
        cells = null;
        whenRead = null;
        reading++;
        hovered = -1;
        curtain = null;
        filled.clear();
        display.hide(batch);
    }

    private void forget() {
        plan = null;
        hideZone();
        again();
    }

    /** La lit sur un autre fil ; {@code then} vient au tick suivant, quand {@link #cells} dit ce qu'on y a trouvé. Seule la dernière demande compte. */
    private void read(Runnable then) {
        Plan p = plan;
        int n = ++reading;
        whenRead = then;
        readingSince = Bukkit.getCurrentTick();
        editor.scan(player, p.mode.action, world(), p.zone.first(), p.zone.last(), p.item, WorkZone.CELLS, found -> manager.guarded(this, () -> {
            if (n != reading || plan != p) {
                return;
            }
            // rangé entre-temps : il la reverra, et elle se relira, quand il le reprendra
            if (stick == null) {
                whenRead = null;
                return;
            }
            cells = found.cells();
            over = found.over();
            replaced = p.mode == Mode.SET ? over.cardinality() : 0;
            Runnable next = whenRead;
            whenRead = null;
            next.run();
            send();
        }));
    }

    /** {@link #cells} est ce que la zone contient maintenant. */
    private boolean known() {
        return cells != null && whenRead == null;
    }

    /** Elle vient d'être lue. S'il n'y reste rien à faire, elle a été finie autrement : l'oublier. */
    private void settleOrForget() {
        if (cells.length == 0) {
            forget();
        } else {
            settle();
        }
    }

    /** La montrer telle quelle, même s'il n'y a rien à y faire pour l'instant. */
    private void settle() {
        display.show(plan.zone.min, plan.zone.max, mode.veil, 0, player.getEyeLocation(), batch);
        ghosts();
        label(true);
    }

    /** Une fois par seconde, ce qui a changé dans la zone ; deux fois, son étiquette. */
    private void refresh(int tick) {
        int t = (tick + phase) % 20;
        if (t == 0 && (known() || tick - readingSince > 2 * REREAD)) {
            boolean busy = cells != null && cells.length > 0;
            read(busy ? this::settleOrForget : this::settle);
        } else if (t == 10 && known()) {
            label(true);
        }
    }

    // ------------------------------------------------------------------ au repos : ce qu'un clic ferait

    private Aim aim(Location eyes) {
        AttributeInstance reach = player.getAttribute(Attribute.BLOCK_INTERACTION_RANGE);
        RayTraceResult r = player.rayTraceBlocks(reach == null ? StickItems.HAND : reach.getValue(), FluidCollisionMode.NEVER);
        return r == null || r.getHitBlock() == null || r.getHitBlockFace() == null ? null : new Aim(r.getHitBlock(), r.getHitBlockFace(), r.getHitPosition());
    }

    /** La face de sa zone qu'il regarde, -1 : il regarde à côté, ou un bloc la cache. */
    private int zoneFace(Location eyes, Aim a) {
        if (!display.shown() || plan == null || curtain != null) {
            return -1;
        }
        if (drawnFrom != null) {
            if (drawnFrom.getWorld() == eyes.getWorld() && drawnFrom.distanceSquared(eyes) < 4 && drawnFrom.getDirection().dot(eyes.getDirection()) > 0.9945) {
                int f = plan.zone.face(WorkZone.eye(eyes), WorkZone.look(eyes), Double.POSITIVE_INFINITY);
                return f >= 0 ? f : plan.zone.front(WorkZone.eye(eyes));
            }
            drawnFrom = null;
        }
        return plan.zone.face(WorkZone.eye(eyes), WorkZone.look(eyes), a == null ? Double.POSITIVE_INFINITY : a.point.distance(eyes.toVector()) + 0.2);
    }

    /** Bouton relâché : ce qu'un clic ferait se montre tout de suite, et suit son regard. */
    private void rest(int tick) {
        Location now = player.getEyeLocation();
        boolean sneak = player.isSneaking();
        if (now.equals(eyes) && sneak == sneaking && tick - readAt < REREAD) {
            return;
        }
        Aim a = aim(now);
        int f = zoneFace(now, a);
        if (f != hovered) {
            hovered = f;
            display.light(f, batch);
        }
        if (f >= 0) {
            a = null;
        }
        boolean moved = sneak != sneaking || (a == null ? looked != null : !a.same(looked));
        looked = a;
        eyes = now;
        sneaking = sneak;
        readAt = tick;
        if (moved || tick - plannedAt >= REREAD) {
            plannedAt = tick;
            step = a == null ? null : plan(a);
            if (step == null) {
                aimed.clear();
            } else {
                if (step.item != null) {
                    dress(step.item);
                }
                showStep(GhostBlocks.NEW);
            }
        }
    }

    /** Ce qu'il vise est à relire. */
    private void again() {
        step = null;
        looked = null;
        eyes = null;
    }

    /** Montre ce qu'un clic ferait : le bloc qui viendra, ou un verre sur celui qui s'en va. */
    private void showStep(double size) {
        aimed.follow(step.cell, step.over ? GhostBlocks.OVER : size, step.block == null ? mode.glass.createBlockData() : step.block, step.aim.block.getWorld());
    }

    /** Ce qu'un clic ferait là ; null : rien. */
    private Step plan(Aim a) {
        Block b = a.block;
        if (mode == Mode.REMOVE) {
            return editor.changes(player, Action.REMOVE, b, null) ? new Step(a, Cell.of(b), true, null, null, 0) : null;
        }
        boolean against = against(a);
        BlockData block = block(a, against);
        int each = block == null ? 0 : editor.itemsPerBlock(block);
        if (each == 0) {
            return null;
        }
        Block at = against ? b.getRelative(a.face) : b;
        Material item = block.getPlacementMaterial();
        return editor.changes(player, Action.SET, at, item) ? new Step(a, Cell.of(at), !at.isReplaceable(), block, item, each) : null;
    }

    /** Contre la face visée, comme un bloc posé à la main : quand il est accroupi, ou quand le bloc visé est déjà celui qu'il pose. */
    private boolean against(Aim a) {
        return player.isSneaking() || stick.block() == null || a.block.getBlockData().getPlacementMaterial() == stick.block();
    }

    /** Le bloc à poser : celui qu'il a choisi, tourné comme à la main, sinon une copie du bloc visé. Null : il ne se pose pas. */
    private BlockData block(Aim a, boolean against) {
        if (stick.block() != null) {
            return BlockShapes.oriented(stick.block(), a.block, a.face, a.point, against ? a.face : null, player);
        }
        return editor.placeable(a.block.getType()) ? a.block.getBlockData() : null;
    }

    static Cell cell(long c) {
        return new Cell(ZoneEditor.x(c), ZoneEditor.y(c), ZoneEditor.z(c));
    }

    private void dress(Material block) {
        if (block == carried) {
            return;
        }
        carried = block;
        tell(Moment.READY);
    }

    // ------------------------------------------------------------------ le bouton droit

    private void press(Aim a, Location now) {
        int tick = Bukkit.getCurrentTick();
        if (!canHold) {
            // un vieux jeu dit parfois deux fois le même clic, et pas toujours sur le même bloc
            if (tick - clickedAt < 2) {
                return;
            }
            clickedAt = tick;
        }
        if (held) {
            // le serveur croit parfois à un second clic, sur ce que son propre regard lui dit : le premier est le bon
            if (!canHold) {
                letGo();
            }
            return;
        }
        if (now == null) {
            now = player.getEyeLocation();
            // vers ce qu'il a cliqué, au plus juste : le serveur a parfois un tick de retard sur son regard
            Vector to = a.point.clone().subtract(now.toVector());
            if (to.lengthSquared() > 1e-4) {
                now.setDirection(to);
            }
        }
        face = zoneFace(now, a);
        onZone = face >= 0;
        // il clique plus vite que la zone ne se referme : un bloc de plus, là, serait de trop. Maintenu, il en dessine quand même une autre
        burst = !onZone && tick < burstUntil;
        if (burst) {
            burstUntil = tick + BURST;
        }
        if (!onZone) {
            if (a == null) {
                tell(Moment.STOP);
                return;
            }
            if (!begin(a, now)) {
                return;
            }
        }
        held = true;
        drawing = pulling = moved = false;
        pressedAt = tick;
        tell(Moment.DRAW);
        if (!canHold) {
            // d'un clic à l'autre : accroupi, il commence une zone ou prend une face
            if (player.isSneaking()) {
                pressedAt -= CLICK;
            } else {
                letGo();
            }
        }
    }

    /** Le bouton s'enfonce sur un bloc : ce qu'un simple clic ferait, et la zone qui en part s'il reste enfoncé. Rend faux si rien n'est possible ici. */
    private boolean begin(Aim a, Location now) {
        Component refusal = editor.refusal(player, a.block.getWorld());
        if (refusal != null) {
            explain(refusal);
            return false;
        }
        if (mode == Mode.SET) {
            BlockData b = block(a, against(a));
            if (b == null || editor.itemsPerBlock(b) == 0) {
                refuse("stick-bar-not-placeable", stick.block() != null ? stick.block() : a.block.getType());
                return false;
            }
            dress(b.getPlacementMaterial());
        }
        pressed = a;
        step = plan(a);
        if (step == null) {
            aimed.clear();
        } else {
            showStep(GhostBlocks.WHOLE);
        }
        trace = new WorkZone(a.block.getWorld().getUID(), a.block, a.face, false, new WorkZone.Limits(config.getSticks().side, config.getSticks().reach,
            a.block.getWorld().getMinHeight(), a.block.getWorld().getMaxHeight() - 1, editor.area(player, a.block.getWorld())));
        traceFrom = trace.aimed(WorkZone.eye(now), WorkZone.look(now));
        return true;
    }

    /** Le bouton reste enfoncé : il dessine une zone, ou tire une face de la sienne. */
    private void hold(int tick) {
        // son jeu ne tient plus rien : un bloc qui a répondu à sa place, une fenêtre ouverte
        if (canHold && !using && tick - pressedAt >= 2) {
            letGo();
            return;
        }
        if (tick - pressedAt < CLICK) {
            return;
        }
        Location now = player.getEyeLocation();
        double[] eye = WorkZone.eye(now), look = WorkZone.look(now);
        if (onZone) {
            if (!pulling) {
                pulling = true;
                plan.zone.grab(face, eye, look);
                hint(tick);
            }
            boolean changed = plan.zone.pull(eye, look);
            moved |= changed;
            if (changed) {
                resized();
            }
            return;
        }
        boolean against = canHold && mode == Mode.SET && player.isSneaking(), first = !drawing;
        BlockData b = mode == Mode.SET && (first || against != sneaking) ? block(pressed, against) : null;
        if (mode == Mode.SET && (first || against != sneaking) && (b == null || editor.itemsPerBlock(b) == 0)) {
            // le bloc qu'il copie a disparu sous ses yeux : il n'y a plus rien à poser
            held = drawing = false;
            aimed.clear();
            if (!first) {
                forget();
            }
            tell(Moment.STOP);
            return;
        }
        if (first) {
            if (Arrays.equals(trace.aimed(eye, look), traceFrom) && !trace.raised(look)) {
                return;
            }
            // celle d'avant laisse sa place
            hideZone();
            drawing = true;
            aimed.clear();
        }
        boolean changed = trace.draw(eye, look, against);
        if (first || against != sneaking) {
            sneaking = against;
            plan = new Plan(trace, pressed, mode, b, b == null ? null : b.getPlacementMaterial(), b == null ? 0 : editor.itemsPerBlock(b));
            changed = true;
        }
        if (first) {
            hint(tick);
        }
        if (changed) {
            resized();
        }
    }

    /** La zone vient de changer de taille : son voile suit le regard, et ce qu'elle contient s'écrit au tick suivant. */
    private void resized() {
        display.show(plan.zone.min, plan.zone.max, mode.veil, 2, player.getEyeLocation(), batch);
        int before = cells == null ? 0 : cells.length, longest = plan.zone.longest();
        read(() -> {
            ghosts();
            label(false);
        });
        tell(Moment.DRAW, longest);
        player.playSound(player, "minecraft:block.mud.place", SoundCategory.PLAYERS, plan.zone.cells() > before ? 0.28f : 0.16f, 1.0f + 0.03f * Math.min(longest, 26));
    }

    /** Le bouton est relâché. */
    private void letGo() {
        int tick = Bukkit.getCurrentTick();
        held = false;
        if (!drawing && !moved) {
            if (pulling) {
                plan.zone.drop();
                pulling = false;
                // il l'a tenue sans la bouger : un clic un peu lent, ou il a changé d'avis
                if (tick - pressedAt > SLOW_CLICK) {
                    tell(Moment.STOP);
                    hint(tick);
                    return;
                }
            }
            if (onZone) {
                launchZone();
            } else if (burst) {
                again();
                tell(Moment.STOP);
            } else {
                launchStep();
            }
            return;
        }
        drawing = pulling = false;
        plan.zone.drop();
        tell(Moment.STOP);
        drawnFrom = player.getEyeLocation();
        if (known()) {
            drawn();
        } else {
            whenRead = this::drawn;
        }
    }

    /** Sa zone est dessinée, et lue : elle attend un clic. */
    private void drawn() {
        if (cells.length == 0) {
            forget();
            refuse("stick-bar-nothing-" + mode.key, null);
            return;
        }
        ghosts();
        label(true);
        hint(Bukkit.getCurrentTick());
    }

    // ------------------------------------------------------------------ changer de mode ou de bloc

    /** Clic gauche : efface la zone qu'il regarde, sinon passe de poser à enlever. */
    private void eraseOrSwitch() {
        if (held) {
            return;
        }
        Location now = player.getEyeLocation();
        int tick = Bukkit.getCurrentTick();
        if (zoneFace(now, aim(now)) >= 0) {
            forget();
            erasedUntil = tick + BURST;
            sound("minecraft:ui.button.click", 0.25f, 0.8f);
            hint(tick);
        } else if (tick < erasedUntil) {
            erasedUntil = tick + BURST;
        } else {
            change(mode.other());
        }
    }

    /** Pose, ou enlève. Une zone déjà dessinée le suit. */
    void change(Mode m) {
        if (m == mode || held || stick == null || tooSoon()) {
            return;
        }
        mode = m;
        again();
        aimed.clear();
        tell(Moment.READY);
        tell(Moment.CHOICE);
        sound("minecraft:ui.button.click", 0.25f, 1.0f);
        // une zone finie garde son voile encore un instant, mais il n'y a plus rien à y faire
        if (plan != null && display.shown()) {
            adapt();
        }
        hint(Bukkit.getCurrentTick());
    }

    /** Deux changements dans le même souffle : personne ne clique si vite, et chacun recompte la zone. */
    private boolean tooSoon() {
        int tick = Bukkit.getCurrentTick();
        if (tick - changedAt < 2) {
            return true;
        }
        changedAt = tick;
        return false;
    }

    /** Il pose ce bloc à partir de maintenant ; null : de nouveau celui qu'il vise. {@code told} : la fenêtre a déjà répondu à un refus. */
    void choose(Material block, boolean told) {
        // le bon : il a pu changer de main entre son clic et maintenant
        reread();
        if (stick == null || held) {
            return;
        }
        if (block != null && !editor.placeable(block)) {
            if (!told) {
                refuse("stick-bar-not-placeable", block);
            }
            return;
        }
        if (block == stick.block() && block != null || tooSoon()) {
            return;
        }
        player.getInventory().setItem(slot, manager.items().choosing(stick, block));
        reread();
        if (block != null) {
            dress(block);
        }
        aimed.clear();
        again();
        tell(Moment.CHOICE);
        sound("minecraft:entity.item.pickup", 0.25f, 1.3f);
        // une zone finie garde son voile encore un instant, mais il n'y a plus rien à y faire
        if (plan != null && display.shown()) {
            adapt();
        }
        if (block == null) {
            hint(Bukkit.getCurrentTick());
        } else {
            hint = null;
            bar(Message.icon(config, "stick-bar-chosen").block("type", block));
        }
    }

    /** La zone qui attend, avec un autre mode ou un autre bloc. */
    private void adapt() {
        BlockData b = mode == Mode.SET ? block(plan.from, false) : null;
        int each = b == null ? 0 : editor.itemsPerBlock(b);
        if (mode == Mode.SET && each == 0) {
            forget();
            return;
        }
        plan = new Plan(plan.zone, plan.from, mode, b, b == null ? null : b.getPlacementMaterial(), each);
        read(this::settle);
    }

    // ------------------------------------------------------------------ une zone

    private World world() {
        return plan.from.block.getWorld();
    }

    /** Quand la zone est petite, montre aussi ses blocs un par un. */
    private void ghosts() {
        if (cells.length > ONE_BY_ONE) {
            filled.clear();
            return;
        }
        Map<Cell, Double> sizes = new HashMap<>();
        for (int i = 0; i < cells.length; i++) {
            sizes.put(cell(cells[i]), over.get(i) ? GhostBlocks.OVER : GhostBlocks.NEW);
        }
        filled.show(sizes, plan.block == null ? mode.glass.createBlockData() : plan.block, world());
    }

    /** L'étiquette, là où il regarde : les mesures, ce qui va changer, et quoi faire. */
    private void label(boolean waits) {
        WorkZone z = plan.zone;
        Location now = player.getEyeLocation();
        double[] q = z.corner();
        double far = Math.sqrt(Math.pow(q[0] - now.getX(), 2) + Math.pow(q[1] - now.getY(), 2) + Math.pow(q[2] - now.getZ(), 2));
        // au-dessus de la zone ; en dessous quand il l'a tirée vers le bas et la regarde d'en bas
        boolean under = z.side(1) > 2 && q[1] < (z.min[1] + z.max[1] + 1) / 2.0 && now.getY() <= z.max[1] + 1;
        q[1] = under ? z.min[1] - 0.25 - 0.16 * far : z.max[1] + 1.35;
        int n = cells.length, limit = editor.limit(player), missing = missing();
        Message text = Message.icon(config, "stick-label-" + mode.key).with("sizes", z.sizes()).with("amount", Common.number(n))
            .with("over", replaced > 0 ? config.getText("stick-label-over").replace("%amount%", Common.number(replaced)) : "")
            .with("next", !waits ? "" : missing > 0 ? config.getText("stick-label-missing").replace("%amount%", Common.number(missing))
                : n > stick.left() ? config.getText("stick-label-worn").replace("%amount%", Common.number(stick.left()))
                : n > limit ? config.getText("stick-label-limit").replace("%amount%", Common.number(limit)) : config.getText("stick-label-click-" + mode.key));
        if (plan.item != null) {
            text.block("type", plan.item);
        }
        Component said = text.text();
        display.say(said, q[0], q[1], q[2], far, batch);
    }

    /** Combien de blocs il lui manque pour remplir la zone. */
    private int missing() {
        return plan.item == null ? 0 : Math.max(0, cells.length - editor.owned(player, plan.item) / Math.max(1, plan.each));
    }

    // ------------------------------------------------------------------ le travail

    /** Un simple clic. */
    private void launchStep() {
        Step s = step;
        if (s == null) {
            why(pressed);
            return;
        }
        if (s.item != null && !editor.owns(player, s.item, s.each)) {
            refuse("stick-bar-no-block", s.item);
            return;
        }
        launch(null, s.aim.block.getWorld(), new long[] {ZoneEditor.pack(s.cell.x(), s.cell.y(), s.cell.z())}, s.block, s.item, aimed);
    }

    /** Un clic sur la zone. */
    private void launchZone() {
        if (!known()) {
            // elle vient de bouger : le temps de savoir ce qu'elle contient
            if (whenRead == null) {
                read(this::launchZone);
            } else {
                whenRead = this::launchZone;
            }
            return;
        }
        if (cells.length == 0) {
            refuse("stick-bar-nothing-" + mode.key, null);
            return;
        }
        if (plan.item != null && !editor.owns(player, plan.item, plan.each)) {
            // elle attend qu'il revienne avec les blocs
            refuse("stick-bar-no-block-zone", plan.item);
            label(true);
            return;
        }
        launch(plan, world(), cells, plan.block, plan.item, filled);
    }

    /** Commence à changer ces blocs ; la première tranche part dans ce tick. {@code zone} : null pour un simple clic. */
    private void launch(Plan zone, World w, long[] wanted, BlockData block, Material item, GhostBlocks ghosts) {
        reread();
        if (stick == null || work != null) {
            return;
        }
        hint = null;
        boolean removes = block == null;
        BlockData heard = removes ? cell(wanted[0]).in(w).getBlockData() : block;
        work = new Work(editor.edit(player, removes ? Action.REMOVE : Action.SET, w, wanted, block, stick.left()), w, zone, item, removes, false,
            !removes && Kind.of(block).joins, ghosts, wanted.length, slot, stick.left());
        first(heard.getSoundGroup());
    }

    private void first(SoundGroup sounds) {
        Work now = work;
        boolean more = advance();
        if (now.changed > 0) {
            tell(now.undoes ? Moment.CHOICE : Moment.DONE, now.changed);
            Location at = now.undoes ? player.getLocation() : at(cell(now.last.cells()[now.last.cells().length / 2]), now.world);
            boolean breaks = now.removes || now.undoes;
            now.world.playSound(at, breaks ? sounds.getBreakSound() : sounds.getPlaceSound(), SoundCategory.BLOCKS, 0.7f, sounds.getPitch() * (breaks ? 0.9f : 1));
        }
        if (more) {
            manager.working(this);
        } else {
            finish();
        }
    }

    private static Location at(Cell c, World w) {
        return new Location(w, c.x() + 0.5, c.y() + 0.5, c.z() + 0.5);
    }

    /** Une tranche de plus. Rend vrai s'il en reste. */
    boolean advance() {
        Work now = work;
        // depuis la tranche d'avant, il a pu jeter ou déplacer le BuildStick : plus rien ne change sans lui
        if (now == null || now.edit.done() || !pays(now)) {
            return false;
        }
        Result r = now.last = now.edit.step(SLICE);
        if (r.changed() > 0) {
            // la fois d'avant ne se défait plus : son usure ne se rendra plus
            if (now.changed == 0 && !now.undoes) {
                charged = 0;
            }
            now.changed += r.changed();
            now.owed += r.changed();
            manager.shapes().connect(now.world, r.cells(), now.joins);
        }
        return !now.edit.done();
    }

    /** Plus rien n'est en train de changer. */
    boolean idle() {
        return work == null;
    }

    /** À la fin de chaque tick où il a travaillé : le BuildStick paie, et ce qui est fini se dit. */
    void settleWork() {
        if (work == null) {
            return;
        }
        if (work.edit.done()) {
            finish();
        } else {
            pay();
            work.edit.settle();
            // le BuildStick n'est plus dans sa case, ou il vient de casser : le reste attend avec la zone
            if (!pays(work)) {
                finish();
            }
        }
        send();
    }

    /** Le BuildStick qui paie ce travail, null s'il n'est plus là. */
    private StickItems.Stick payer(Work w) {
        return manager.items().read(player.getInventory().getItem(w.slot));
    }

    /** Il est toujours dans sa case, et c'est bien lui : un autre n'aurait peut-être pas de quoi finir. */
    private boolean pays(Work w) {
        StickItems.Stick payer = payer(w);
        return payer != null && (w.undoes || payer.left() >= w.left);
    }

    /** L'usure de ce qui vient de changer, en une fois par tick. */
    private void pay() {
        int n = work.owed;
        work.owed = 0;
        StickItems.Stick payer = n == 0 ? null : payer(work);
        if (payer == null) {
            return;
        }
        if (work.undoes) {
            int back = Math.min(n, charged);
            charged -= back;
            manager.items().use(player, work.slot, -back);
        } else {
            charged += n;
            work.left -= n;
            if (payer.left() <= n && player.getInventory().getHeldItemSlot() == work.slot) {
                broken();
            }
            manager.items().use(player, work.slot, n);
        }
        reread();
    }

    /** Son dernier bloc : l'objet va disparaître de sa main. */
    private void broken() {
        try {
            PlayerBuildStickEvent event = tell(Moment.BROKEN, 0);
            if (event == null || !event.breakShown()) {
                player.playEffect(EntityEffect.BREAK_EQUIPMENT_MAIN_HAND);
            }
        } catch (RuntimeException | LinkageError e) {
            // un effet ne retient jamais l'usure : les blocs sont déjà changés
            manager.plugin().getLogger().log(Level.WARNING, "BuildStick : sa casse n'a pas pu se montrer", e);
        }
    }

    /** Tout ce qui pouvait l'être est changé. */
    private void finish() {
        Work w = work;
        pay();
        work = null;
        w.edit.end();
        if (w.ghosts != null) {
            vanish(w.ghosts, w.removes);
        }
        again();
        if (w.undoes) {
            undone(w);
            return;
        }
        boolean waits = w.zone != null && plan == w.zone;
        if (w.changed == 0) {
            // il lui manque des blocs ou de la place : la zone attend toujours
            if (waits) {
                read(this::settle);
            }
            failed(w.last, w.item);
            return;
        }
        drawnFrom = null;
        int rest = waits ? Math.max(0, w.wanted - w.changed) : 0;
        Stop stop = w.last.stop();
        if (w.zone != null) {
            burstUntil = Bukkit.getCurrentTick() + BURST;
            sound("minecraft:entity.experience_orb.pickup", 0.35f, 1.2f);
        }
        if (waits && rest == 0) {
            curtain = new Curtain(w.zone.zone, mode.veil, Bukkit.getCurrentTick() + 1);
            plan = null;
            cells = null;
            hovered = -1;
        } else if (waits) {
            // ce qu'il en reste
            read(this::settleOrForget);
        }
        StickItems.Stick payer = payer(w);
        if (payer == null) {
            return;
        }
        Message text = rest > 0 && stop == Stop.BLOCKS ? Message.icon(config, "stick-bar-missing").with("amount", Common.number(rest))
            : stop == Stop.ROOM ? Message.icon(config, "stick-bar-full")
            : rest > 0 ? Message.icon(config, "stick-bar-more").with("amount", Common.number(rest))
            : Message.icon(config, "stick-bar-done-" + (w.removes ? Mode.REMOVE : Mode.SET).key).with("amount", Common.number(w.changed)).with("left", Common.number(payer.left()));
        if (w.item != null) {
            text.block("type", w.item);
        }
        bar(text);
    }

    /** Les blocs montrés s'effacent quand les vrais sont arrivés chez lui ; un verre se referme sur celui qui s'en va. */
    private void vanish(GhostBlocks ghosts, boolean shrink) {
        List<Integer> gone = new ArrayList<>();
        ghosts.cells.values().forEach(g -> {
            if (shrink) {
                ghosts.grow(g, 0.01, 2);
            }
            gone.add(g.id);
        });
        ghosts.cells.clear();
        if (!gone.isEmpty()) {
            manager.later(shrink ? 2 : 1, () -> {
                ghosts.remove(gone);
                send();
            });
        }
    }

    /** Rien n'a changé : pourquoi. */
    private void failed(Result r, Material item) {
        switch (r.stop()) {
            case REFUSED -> explain(r.refusal());
            case BLOCKS -> refuse("stick-bar-no-block", item);
            case ROOM -> refuse("stick-bar-full", null);
            case ERROR -> refuse("stick-bar-unavailable", null);
            // une porte en compte deux, et il ne lui en reste qu'un
            case LIMIT -> refuse("stick-bar-worn", null);
            default -> refuse("stick-bar-nothing-" + mode.key, null);
        }
    }

    /** Un clic ne peut rien faire de ce bloc : pourquoi. */
    private void why(Aim a) {
        boolean against = mode == Mode.SET && against(a);
        int[] area = editor.area(player, a.block.getWorld());
        Block at = against ? a.block.getRelative(a.face) : a.block;
        if (area != null && (at.getX() < area[0] || at.getZ() < area[1] || at.getX() > area[2] || at.getZ() > area[3])) {
            // d'aussi loin, aucun autre plugin ne le lui dit
            refuse("stick-bar-denied", null);
        } else if (!against && !editor.removable(a.block)) {
            refuse(mode == Mode.SET ? "stick-bar-not-replaceable" : "stick-bar-not-removable", a.block.getType());
        } else {
            // plus de place devant lui, ou hors de son île : il le voit
            Component refusal = editor.refusal(player, a.block.getWorld());
            if (refusal != null) {
                explain(refusal);
            } else {
                refuse(null, null);
            }
        }
    }

    // ------------------------------------------------------------------ défaire

    boolean canUndo() {
        return editor.canUndo(player);
    }

    /** Défait la dernière fois : les blocs reviennent, et l'usure aussi. */
    void undo() {
        reread();
        if (stick == null || held || work != null) {
            return;
        }
        hint = null;
        aimed.clear();
        work = new Work(editor.undo(player), player.getWorld(), null, null, false, true, true, null, 0, slot, 0);
        first(Material.STONE.createBlockData().getSoundGroup());
    }

    private void undone(Work w) {
        if (display.shown() && curtain == null && plan != null) {
            read(this::settle);
        }
        Result r = w.last;
        if (w.changed > 0) {
            bar(Message.icon(config, r.stop() == Stop.BLOCKS ? "stick-bar-undone-part" : "stick-bar-undone").with("amount", Common.number(w.changed)));
        } else if (r.stop() == Stop.REFUSED) {
            explain(r.refusal());
        } else {
            refuse(r.stop() == Stop.BLOCKS ? "stick-bar-undo-missing" : "stick-bar-undo-nothing", null);
        }
    }

    // ------------------------------------------------------------------ ce qu'il lit et entend

    /** Quoi faire maintenant, sous ses yeux pendant quelques secondes. */
    private void hint(int tick) {
        hintUntil = tick + 80;
        String how = canHold ? "hold" : "tap";
        String key = held ? pulling ? "stick-bar-pull" : "stick-bar-draw" : display.shown() && plan != null ? "stick-bar-wait-" + mode.key : "stick-bar-" + mode.key;
        Material block = stick == null ? null : stick.block();
        Message text = Message.icon(config, key).with("zone", config.getText("stick-zone-" + how)).with("end", config.getText("stick-end-" + how)).with("pull", config.getText("stick-pull-" + how))
            .with("block", config.getText(block == null ? "stick-aimed-block" : "stick-chosen-block"));
        if (block != null) {
            text.block("type", block);
        }
        hint = text.text();
        player.sendActionBar(hint);
    }

    private void bar(Message text) {
        player.sendActionBar(text.text());
    }

    private void refuse(String key, Material block) {
        hint = null;
        if (key != null) {
            Message text = Message.icon(config, key);
            if (block != null) {
                text.block("type", block);
            }
            bar(text);
        }
        tell(Moment.REFUSED);
    }

    /** Ce qui l'empêche de travailler ici s'écrit dans le chat ; en cliquant sans arrêt, une fois toutes les cinq secondes. */
    private void explain(Component refusal) {
        int tick = Bukkit.getCurrentTick();
        tell(Moment.REFUSED);
        if (refusal == null || refusal.equals(Component.empty()) || tick - explainedAt < 100) {
            return;
        }
        explainedAt = tick;
        player.sendMessage(refusal);
    }

    private void sound(String name, float volume, float pitch) {
        player.playSound(player, name, SoundCategory.PLAYERS, volume, pitch);
    }

    /** Tout ce qui a été préparé part d'un bloc : son jeu l'applique dans la même image. */
    private void send() {
        if (batch.isEmpty()) {
            return;
        }
        List<PacketWrapper<?>> all = List.copyOf(batch);
        batch.clear();
        if (user == null) {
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

    /**
     * Une erreur vient de se produire : plus rien ne se fait ni ne se montre. Elle reste là, le temps qu'une autre prenne sa place, pour que ses clics
     * lointains n'arrivent toujours pas au serveur. Rend faux si c'était déjà fait.
     */
    boolean stop() {
        if (stopped) {
            return false;
        }
        try {
            close();
            bar(Message.icon(config, "stick-bar-unavailable"));
        } catch (RuntimeException | LinkageError ignored) {
            // l'erreur qui l'arrête dit déjà tout
        }
        work = null;
        stopped = true;
        return true;
    }

    /** Il s'en va, ou le plugin s'arrête : plus rien ne reste chez lui. Rend sa zone, null s'il n'en a pas. */
    Plan close() {
        if (stopped) {
            return null;
        }
        requests.clear();
        if (work != null) {
            finish();
        }
        out = true;
        putAway();
        if (player.isOnline()) {
            send();
        }
        return plan;
    }
}

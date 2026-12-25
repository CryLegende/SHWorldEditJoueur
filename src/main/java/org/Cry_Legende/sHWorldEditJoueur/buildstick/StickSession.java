package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.netty.channel.ChannelHelper;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBundle;
import net.kyori.adventure.text.Component;
import org.Cry_Legende.sHWorldEditJoueur.api.ZoneEditor;
import org.Cry_Legende.sHWorldEditJoueur.api.ZoneEditor.Action;
import org.Cry_Legende.sHWorldEditJoueur.api.ZoneEditor.Result;
import org.Cry_Legende.sHWorldEditJoueur.api.ZoneEditor.Stop;
import org.Cry_Legende.sHWorldEditJoueur.config.ConfigManager;
import org.Cry_Legende.sHWorldEditJoueur.utils.Common;
import org.Cry_Legende.sHWorldEditJoueur.utils.Message;
import org.bukkit.Bukkit;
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
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.function.Predicate;
import java.util.logging.Level;

/**
 * Ce que fait un BuildStick dans la main d'un joueur. Un clic change le bloc visé ; bouton tenu, le joueur dessine une zone du regard, qu'un clic
 * remplit ou vide ensuite. Il montre toujours d'avance ce qu'un clic ferait.
 *
 * <p>Une zone dessinée n'est jamais perdue : elle attend le joueur, même s'il change d'objet, de monde, ou n'a pas encore les blocs. Il la revoit dès
 * qu'il revient près d'elle avec un BuildStick en main.
 *
 * <p>{@link ZoneEditor} change les blocs, avec les mêmes règles que /place et /cut. Tout se passe sur le thread principal ({@link #tick}) ; les clics, qui
 * arrivent d'un autre fil, y attendent leur tour. Ce qui est montré n'existe que chez ce joueur.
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
    private static final int CLICK = 5, SLOW_CLICK = 15;
    /** Au bout de combien de ticks on relit le monde devant un regard immobile ; à partir de combien de cases on compte moins souvent. */
    private static final int REREAD = 20, LARGE = 2500;
    /** La taille d'un bloc montré dans le vide pendant que le bouton s'enfonce. */
    private static final double PRESSED = 0.72;
    /** Demandes qui attendent au plus, et combien passent par tick : un jeu modifié peut en envoyer des centaines. */
    private static final int WAITING = 16, PER_TICK = 4;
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
        boolean same(Step o) {
            return o != null && cell.equals(o.cell) && over == o.over && (block == null ? o.block == null : block.equals(o.block));
        }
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
    /** Ce que ses clics demandent, dans l'ordre. */
    private final Queue<Runnable> requests = new ArrayBlockingQueue<>(WAITING);
    /** Les grandes zones de plusieurs joueurs ne se recomptent pas toutes au même tick. */
    private final int phase;

    // ce que dit son jeu, écrit par le fil réseau (StickPackets)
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
    private int allowedUntil;
    /** Le bloc que porte le modèle 3D : celui qu'il a choisi, sinon le dernier visé. */
    private Material carried;
    private Boolean ready;

    // au repos
    private Step step;
    /** Le bloc visé depuis {@code steady} ticks, et ce qu'on en a tiré. */
    private Aim looked;
    private int steady, readAt, plannedAt, shownAt;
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
    private long[] cells;
    /** Parmi ces cases, celles qui ont déjà un bloc ; -1 : pas encore compté. */
    private int replaced;
    private int countedAt;
    private boolean stale;

    private Wave wave;
    /** Une zone finie : son voile se retire une fois les vrais blocs arrivés chez lui. */
    private record Curtain(WorkZone zone, int color, int at) {
    }

    private Curtain curtain;
    private Component hint;
    private int hintUntil, explainedAt = -1000, changedAt = -1000, clickedAt = -1000, blindUntil;
    /** Ce que la dernière fois a coûté au BuildStick : la défaire ne lui rend jamais plus. */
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
    }

    // ------------------------------------------------------------------ ce que demandent ses clics (de n'importe quel fil)

    /** Ce point est plus loin que la main ne porte. */
    boolean far(Vector point) {
        return point.distanceSquared(player.getEyeLocation().toVector()) > TOUCH * TOUCH;
    }

    /** De près, le clic passe par le serveur, qui l'annonce ensuite ({@link #press(Block, BlockFace, Vector)}). */
    void near() {
        releasesBefore = releases;
    }

    /** Le clic droit sur un bloc. */
    void press(Block block, BlockFace face, Vector point) {
        Aim a = new Aim(block, face, point);
        boolean close = !far(point);
        requests.offer(() -> {
            press(a, null);
            // il a déjà relâché le bouton pendant que le serveur annonçait ce clic
            if (close && held && canHold && !using && releases != releasesBefore) {
                letGo();
            }
        });
    }

    /** Le clic droit dans le vide, en regardant par là. */
    void pressAir(float yaw, float pitch) {
        requests.offer(() -> {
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
        requests.offer(() -> {
            if (held) {
                letGo();
            }
        });
    }

    /** Un autre plugin garde ce bloc : hors de son île, ou protégé. */
    void denied() {
        requests.offer(() -> {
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

    void left() {
        requests.offer(this::eraseOrSwitch);
    }

    void pick(Block block) {
        Material material = block.getBlockData().getPlacementMaterial();
        requests.offer(() -> choose(material, false));
    }

    /** Son jeu a tout effacé : dans un instant, on lui montre tout de nouveau. */
    void wiped() {
        wiped = true;
    }

    Player player() {
        return player;
    }

    void ask(Runnable request) {
        requests.offer(request);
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
        readHand(tick);
        if (wiped) {
            wiped = false;
            hideZone();
            aimed.clear();
            again(20);
            // le temps que son jeu ait de nouveau le monde autour de lui
            blindUntil = tick + 20;
        }
        // un nouveau clic n'attend pas la fin de la vague : les vrais blocs d'abord, il doit les voir
        if (wave != null && (stick == null || !requests.isEmpty() || wave.tick())) {
            wave.finish();
        }
        aimed.tick();
        filled.tick();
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
            // sur sa dernière utilisation, le BuildStick disparaît : plus rien à faire avec lui
            // et un clic qui fait pousser des blocs passe avant ceux d'après
            Runnable r;
            for (int i = 0; i < PER_TICK && wave == null && stick != null && (r = requests.poll()) != null; i++) {
                r.run();
            }
            if (stick == null) {
                held = false;
            } else if (held) {
                hold(tick);
            } else {
                if (display.shown() && curtain == null && (tick + phase) % 10 == 0) {
                    refresh(tick);
                }
                if (wave != null) {
                    steady = 0;
                } else if (tick % 2 == 0) {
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
        // rangé, il ne dit plus rien de ses clics : ce qu'il a en main maintenant répond comme il veut
        Boolean now = stick == null ? null : (Boolean) (held || looked != null || hovered >= 0);
        if (!Objects.equals(ready, now)) {
            ready = now;
            manager.look3D().ready(player, now);
        }
        send();
    }

    /** Relit l'objet qu'il a en main, juste avant d'écrire dessus. */
    private void reread() {
        if (stick != null) {
            stick = manager.items().read(player.getInventory().getItemInMainHand());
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
            display.close(curtain.zone.last(), curtain.color, 6, player.getEyeLocation(), batch);
        } else if (tick > curtain.at + 7) {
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
        again(0);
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
        if (plan == null || held || curtain != null || tick < blindUntil || besideZone() == display.shown()) {
            return;
        }
        if (display.shown()) {
            hideZone();
            return;
        }
        if (plan.mode != mode) {
            adapt();
            return;
        }
        count();
        if (cells.length == 0) {
            // finie pendant son absence
            forget();
        } else {
            settle();
        }
    }

    private void hideZone() {
        drawnFrom = null;
        cells = null;
        hovered = -1;
        curtain = null;
        filled.clear();
        display.hide(batch);
    }

    private void forget() {
        plan = null;
        hideZone();
        again(2);
    }

    /** Elle vient d'être comptée : la montrer telle quelle. */
    private void settle() {
        show(0);
        label(true);
    }

    /** Une fois par seconde, ce qui a changé dans la zone ; deux fois, son étiquette. */
    private void refresh(int tick) {
        if ((tick + phase) % 20 < 10) {
            int before = cells.length;
            count();
            if (cells.length == 0 && before > 0) {
                // le reste a été fait autrement
                forget();
                return;
            }
            if (cells.length != before) {
                show(2);
            }
        }
        label(true);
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

    private void rest(int tick) {
        Location now = player.getEyeLocation();
        boolean sneak = player.isSneaking();
        if (!now.equals(eyes) || sneak != sneaking || tick - readAt >= REREAD) {
            Aim a = aim(now);
            int f = zoneFace(now, a);
            if (f != hovered) {
                hovered = f;
                display.light(f, batch);
            }
            if (f >= 0) {
                a = null;
            }
            if (sneak != sneaking || (a == null ? looked != null : !a.same(looked))) {
                // le temps que le regard se pose : sinon tout ce qu'il traverse clignoterait
                steady = 0;
                step = null;
                plannedAt = 0;
                aimed.clear();
            }
            looked = a;
            eyes = now;
            sneaking = sneak;
            readAt = tick;
        }
        steady += 2;
        if (looked == null || steady < 4) {
            return;
        }
        if (tick - plannedAt >= REREAD) {
            Step next = plan(looked);
            if (next == null ? step != null : !next.same(step)) {
                aimed.clear();
            }
            if (next != null && next.item != null) {
                dress(next.item);
            }
            step = next;
            plannedAt = tick;
        }
        // montré une fois, un bloc reste : seulement de temps en temps, au cas où la lumière change
        if (step == null || !aimed.cells.isEmpty() && tick - shownAt < 20) {
            return;
        }
        shownAt = tick;
        showStep(GhostBlocks.NEW);
    }

    /** Il ne vise plus rien de connu : tout est à relire, et plus rien ne se montre avant ce nombre de ticks. */
    private void again(int wait) {
        step = null;
        looked = null;
        eyes = null;
        steady = -wait;
    }

    /** Montre ce qu'un clic ferait : le bloc qui viendra, ou un verre sur celui qui s'en va. */
    private void showStep(double size) {
        aimed.show(Map.of(step.cell, step.over ? GhostBlocks.OVER : size), step.block == null ? mode.glass.createBlockData() : step.block, step.aim.block.getWorld());
    }

    /** Ce qu'un clic ferait là ; null : rien. */
    private Step plan(Aim a) {
        Block b = a.block;
        if (mode == Mode.REMOVE) {
            return can(b, null) ? new Step(a, Cell.of(b), true, null, null, 0) : null;
        }
        boolean against = against(a);
        BlockData block = block(a, against);
        int each = block == null ? 0 : editor.itemsPerBlock(block);
        if (each == 0) {
            return null;
        }
        Block at = against ? b.getRelative(a.face) : b;
        boolean over = !free(at);
        Material item = block.getPlacementMaterial();
        return can(at, item) && (over || nobody(at.getWorld(), Cell.of(at)).test(Cell.of(at))) ? new Step(a, Cell.of(at), over, block, item, each) : null;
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

    /** Son mode ferait quelque chose de cette case. */
    private boolean can(Block b, Material item) {
        return editor.cells(player, mode.action, b.getWorld(), b.getX(), b.getY(), b.getZ(), b.getX(), b.getY(), b.getZ(), item, 1).length > 0;
    }

    /** Une case où l'on pose sans rien enlever. */
    private static boolean free(Block b) {
        return b.isReplaceable();
    }

    /** Un joueur se tient dans ces cases-là : on ne l'emmure pas. */
    private static Predicate<Cell> nobody(World w, int[] a, int[] b) {
        List<BoundingBox> bodies = w.getNearbyEntities(new BoundingBox(a[0], a[1], a[2], b[0] + 1, b[1] + 1, b[2] + 1), x -> x instanceof Player p && p.getGameMode() != GameMode.SPECTATOR)
            .stream().map(x -> x.getBoundingBox()).toList();
        return bodies.isEmpty() ? c -> true : c -> bodies.stream().noneMatch(k -> k.overlaps(new BoundingBox(c.x(), c.y(), c.z(), c.x() + 1, c.y() + 1, c.z() + 1)));
    }

    private static Predicate<Cell> nobody(World w, Cell c) {
        int[] at = {c.x(), c.y(), c.z()};
        return nobody(w, at, at);
    }

    static Cell cell(long c) {
        return new Cell(ZoneEditor.x(c), ZoneEditor.y(c), ZoneEditor.z(c));
    }

    private void dress(Material block) {
        if (block == carried) {
            return;
        }
        carried = block;
        dress();
    }

    /** Ce que porte le modèle 3D : le bloc, ou le verre du mode. */
    private void dress() {
        manager.look3D().carry(player, mode == Mode.REMOVE ? null : carried, mode.glass);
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
        if (!onZone) {
            if (a == null) {
                manager.look3D().gesture(player, "retour", 1);
                return;
            }
            if (!begin(a, now)) {
                return;
            }
        }
        held = true;
        drawing = pulling = moved = false;
        pressedAt = tick;
        manager.look3D().gesture(player, "penche", 1);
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
            showStep(PRESSED);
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
            if (changed || stale && tick - countedAt >= 4) {
                resized(tick);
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
            manager.look3D().gesture(player, "retour", 1);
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
        if (changed || stale && tick - countedAt >= 4) {
            resized(tick);
        }
    }

    /** La zone vient de changer de taille. Relire une très grande zone à chaque mouvement du regard se sentirait : elle se recompte toutes les quatre fois. */
    private void resized(int tick) {
        int before = cells == null ? 0 : cells.length;
        stale = cells != null && plan.zone.cells() > LARGE && tick - countedAt < 4;
        if (!stale) {
            count();
            countedAt = tick;
        }
        show(2);
        label(false);
        int longest = plan.zone.longest();
        manager.look3D().gesture(player, "penche", 1 + longest / 2.0);
        player.playSound(player, "minecraft:block.mud.place", SoundCategory.PLAYERS, cells.length > before ? 0.28f : 0.16f, 1.0f + 0.03f * Math.min(longest, 26));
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
                    manager.look3D().gesture(player, "retour", 1);
                    hint(tick);
                    return;
                }
            }
            if (onZone) {
                launchZone();
            } else {
                launchStep();
            }
            return;
        }
        drawing = pulling = false;
        plan.zone.drop();
        manager.look3D().gesture(player, "retour", 1);
        if (stale) {
            stale = false;
            count();
        }
        if (cells.length == 0) {
            forget();
            refuse("stick-bar-nothing-" + mode.key, null);
            return;
        }
        drawnFrom = player.getEyeLocation();
        show(2);
        label(true);
        hint(tick);
    }

    // ------------------------------------------------------------------ changer de mode ou de bloc

    /** Clic gauche : efface la zone qu'il regarde, sinon passe de poser à enlever. */
    private void eraseOrSwitch() {
        if (held) {
            return;
        }
        Location now = player.getEyeLocation();
        if (zoneFace(now, aim(now)) >= 0) {
            forget();
            sound("minecraft:ui.button.click", 0.25f, 0.8f);
            hint(Bukkit.getCurrentTick());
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
        again(4);
        aimed.clear();
        dress();
        manager.look3D().gesture(player, "prend", 1);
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
        player.getInventory().setItemInMainHand(manager.items().choosing(stick, block));
        reread();
        if (block != null) {
            dress(block);
        }
        aimed.clear();
        again(4);
        manager.look3D().gesture(player, "prend", 1);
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
        count();
        settle();
    }

    // ------------------------------------------------------------------ une zone

    private World world() {
        return plan.from.block.getWorld();
    }

    /** Les cases de la zone qui changeraient, du premier coin vers celui d'en face. */
    private void count() {
        WorkZone z = plan.zone;
        World w = world();
        int[] a = z.first(), b = z.last();
        long[] found = editor.cells(player, plan.mode.action, w, a[0], a[1], a[2], b[0], b[1], b[2], plan.item, WorkZone.CELLS);
        replaced = -1;
        if (plan.mode == Mode.SET && found.length > 0) {
            Predicate<Cell> nobody = nobody(w, z.min, z.max);
            found = Arrays.stream(found).filter(c -> nobody.test(cell(c))).toArray();
            if (!held || found.length <= LARGE) {
                replaced = 0;
                for (long c : found) {
                    if (!free(cell(c).in(w))) {
                        replaced++;
                    }
                }
            }
        }
        cells = found;
    }

    /** Montre la zone ; quand elle est petite, montre aussi ses blocs un par un. */
    private void show(int ticks) {
        display.show(plan.zone.min, plan.zone.max, mode.veil, ticks, player.getEyeLocation(), batch);
        if (cells.length > ONE_BY_ONE) {
            filled.clear();
            return;
        }
        World w = world();
        Map<Cell, Double> sizes = new HashMap<>();
        for (long c : cells) {
            Cell at = cell(c);
            sizes.put(at, mode == Mode.REMOVE || !free(at.in(w)) ? GhostBlocks.OVER : GhostBlocks.NEW);
        }
        filled.show(sizes, plan.block == null ? mode.glass.createBlockData() : plan.block, w);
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

    /** Des blocs montrés un par un poussent jusqu'à leur vraie taille, du premier au dernier ; les vrais prennent leur place juste après. */
    private final class Wave {
        private final GhostBlocks ghosts;
        private final List<Cell> order;
        private final Plan zone;
        private final Step single;
        private final int pace;
        private int age, grown;

        Wave(GhostBlocks ghosts, List<Cell> order, Plan zone, Step single) {
            this.ghosts = ghosts;
            this.order = order;
            this.zone = zone;
            this.single = single;
            pace = Math.max(1, (int) Math.ceil(rank(order.size() - 1) / 4.0));
        }

        private int rank(int i) {
            return zone == null ? 0 : zone.zone.rank(order.get(i));
        }

        /** Rend vrai quand tous ont poussé. */
        boolean tick() {
            for (; grown < order.size() && rank(grown) < (age + 1) * pace; grown++) {
                if (ghosts.cells.get(order.get(grown)) instanceof GhostBlocks.Ghost g && g.size < 1) {
                    ghosts.grow(g, 1.03, 2);
                }
            }
            age++;
            return grown >= order.size() && age >= 2;
        }

        void finish() {
            wave = null;
            if (stick == null) {
                ghosts.clear();
                again(4);
                return;
            }
            // quelqu'un a pu entrer dans une de ces cases pendant que les blocs poussaient
            World w = zone != null ? zone.from.block.getWorld() : single.aim.block.getWorld();
            int[] a = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE}, b = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
            order.forEach(c -> c.stretch(a, b));
            Predicate<Cell> nobody = nobody(w, a, b);
            long[] still = order.stream().filter(nobody).mapToLong(c -> ZoneEditor.pack(c.x(), c.y(), c.z())).toArray();
            if (still.length == 0) {
                ghosts.clear();
                again(4);
                return;
            }
            if (zone != null) {
                act(zone, w, still, zone.block, zone.item, ghosts);
            } else {
                act(null, w, still, single.block, single.item, ghosts);
            }
        }
    }

    /** Un simple clic. */
    private void launchStep() {
        Step s = step;
        if (s == null) {
            why(pressed);
            return;
        }
        if (s.item != null && editor.owned(player, s.item) < s.each) {
            refuse("stick-bar-no-block", s.item);
            return;
        }
        hint = null;
        manager.look3D().gesture(player, "pose", 1);
        World w = s.aim.block.getWorld();
        if (s.over) {
            act(null, w, new long[] {ZoneEditor.pack(s.cell.x(), s.cell.y(), s.cell.z())}, s.block, s.item, aimed);
        } else {
            begin(new Wave(aimed, List.of(s.cell), null, s), w, s.block);
        }
    }

    /** Un clic sur la zone. */
    private void launchZone() {
        count();
        if (cells.length == 0) {
            refuse("stick-bar-nothing-" + mode.key, null);
            return;
        }
        if (plan.item != null && editor.owned(player, plan.item) < plan.each) {
            // elle attend qu'il revienne avec les blocs
            refuse("stick-bar-no-block-zone", plan.item);
            label(true);
            return;
        }
        hint = null;
        manager.look3D().gesture(player, "pose", 1);
        World w = world();
        if (mode == Mode.REMOVE || cells.length > ONE_BY_ONE) {
            act(plan, w, cells, plan.block, plan.item, filled);
            return;
        }
        WorkZone z = plan.zone;
        begin(new Wave(filled, Arrays.stream(cells).mapToObj(StickSession::cell).sorted(Comparator.comparingInt(z::rank)).toList(), plan, null), w, plan.block);
    }

    private void begin(Wave w, World world, BlockData block) {
        wave = w;
        SoundGroup g = block.getSoundGroup();
        world.playSound(at(w.order.getFirst(), world), g.getPlaceSound(), SoundCategory.BLOCKS, 0.55f, g.getPitch() * 0.8f);
    }

    private static Location at(Cell c, World w) {
        return new Location(w, c.x() + 0.5, c.y() + 0.5, c.z() + 0.5);
    }

    /** Change vraiment les blocs, en une fois, et use le BuildStick d'autant. {@code z} : null pour un simple clic. */
    private void act(Plan z, World w, long[] wanted, BlockData block, Material item, GhostBlocks ghosts) {
        reread();
        if (stick == null) {
            ghosts.clear();
            again(4);
            return;
        }
        boolean removes = block == null;
        long[] asked = wanted.length > stick.left() ? Arrays.copyOf(wanted, stick.left()) : wanted;
        BlockData before = removes ? cell(asked[0]).in(w).getBlockData() : block;
        Result r = editor.apply(player, removes ? Action.REMOVE : Action.SET, w, asked, block, null);
        int n = r.changed();
        // les blocs montrés s'effacent quand les vrais sont arrivés chez lui
        List<Integer> gone = new ArrayList<>();
        ghosts.cells.values().forEach(g -> {
            if (removes) {
                ghosts.grow(g, 0.01, 4);
            }
            gone.add(g.id);
        });
        ghosts.cells.clear();
        manager.later(removes ? 5 : 3, () -> {
            ghosts.remove(gone);
            send();
        });
        again(4);
        // sa zone, si elle est toujours là
        boolean waits = z != null && plan != null;
        if (n == 0) {
            // il lui manque des blocs ou de la place : la zone attend toujours
            if (waits) {
                count();
                settle();
            }
            failed(r, item);
            return;
        }
        drawnFrom = null;
        Cell[] done = Arrays.stream(r.cells()).mapToObj(StickSession::cell).toArray(Cell[]::new);
        manager.shapes().connect(w, done);
        SoundGroup g = before.getSoundGroup();
        w.playSound(at(done[done.length / 2], w), removes ? g.getBreakSound() : g.getPlaceSound(), SoundCategory.BLOCKS, 0.7f, g.getPitch() * (removes ? 0.9f : 1));
        if (z != null) {
            sound("minecraft:entity.experience_orb.pickup", 0.35f, 1.2f);
        }
        // l'autre moitié d'une porte part avec la première : sur sa dernière utilisation, il change plus de blocs qu'il ne lui en restait
        charged = Math.min(n, stick.left());
        int left = wear(n), rest = 0;
        if (waits) {
            // ce qu'il reste à faire de la zone, s'il s'est arrêté avant la fin
            count();
            rest = cells.length;
            if (rest > 0 && left > 0) {
                show(4);
                label(true);
            } else if (rest == 0) {
                curtain = new Curtain(z.zone, mode.veil, Bukkit.getCurrentTick() + 2);
                plan = null;
                cells = null;
                hovered = -1;
            }
        }
        if (left == 0) {
            return;
        }
        Message text = rest > 0 && r.stop() == Stop.BLOCKS ? Message.icon(config, "stick-bar-missing").with("amount", Common.number(rest))
            : r.stop() == Stop.ROOM ? Message.icon(config, "stick-bar-full")
            : rest > 0 ? Message.icon(config, "stick-bar-more").with("amount", Common.number(rest))
            : Message.icon(config, "stick-bar-done-" + (removes ? Mode.REMOVE : Mode.SET).key).with("amount", Common.number(n)).with("left", Common.number(left));
        if (item != null) {
            text.block("type", item);
        }
        bar(text);
    }

    /** Rien n'a changé : pourquoi. */
    private void failed(Result r, Material item) {
        switch (r.stop()) {
            case REFUSED -> explain(r.refusal());
            case BLOCKS -> refuse("stick-bar-no-block", item);
            case ROOM -> refuse("stick-bar-full", null);
            case ERROR -> refuse("stick-bar-unavailable", null);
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

    /** Le BuildStick perd (ou retrouve) ces blocs. Rend ce qui lui reste. */
    private int wear(int amount) {
        if (stick.left() - amount <= 0) {
            try {
                manager.look3D().broken(player);
            } catch (RuntimeException | LinkageError e) {
                // un effet ne retient jamais l'usure : les blocs sont déjà changés
                manager.plugin().getLogger().log(Level.WARNING, "BuildStick : sa casse n'a pas pu se montrer", e);
            }
        }
        int left = manager.items().use(player, amount);
        reread();
        return Math.max(0, left);
    }

    // ------------------------------------------------------------------ défaire

    boolean canUndo() {
        return editor.canUndo(player);
    }

    /** Défait la dernière fois : les blocs reviennent, et l'usure aussi. */
    void undo() {
        reread();
        if (stick == null || held) {
            return;
        }
        World w = player.getWorld();
        Result r = editor.undo(player);
        if (r.changed() == 0) {
            if (r.stop() == Stop.REFUSED) {
                explain(r.refusal());
            } else {
                refuse(r.stop() == Stop.BLOCKS ? "stick-bar-undo-missing" : "stick-bar-undo-nothing", null);
            }
            return;
        }
        Cell[] back = Arrays.stream(r.cells()).mapToObj(StickSession::cell).toArray(Cell[]::new);
        manager.shapes().connect(w, back);
        w.playSound(player.getLocation(), Material.STONE.createBlockData().getSoundGroup().getBreakSound(), SoundCategory.BLOCKS, 0.6f, 0.9f);
        wear(-Math.min(r.changed(), charged));
        charged = 0;
        again(4);
        aimed.clear();
        manager.look3D().gesture(player, "prend", 1);
        if (display.shown() && curtain == null && plan != null) {
            count();
            settle();
        }
        hint = null;
        bar(Message.icon(config, "stick-bar-undone").with("amount", Common.number(r.changed())));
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
        manager.look3D().gesture(player, "refus", 1);
    }

    /** Un refus de /place s'écrit dans le chat, comme pour ses commandes ; en cliquant sans arrêt, une fois toutes les cinq secondes. */
    private void explain(Component refusal) {
        int tick = Bukkit.getCurrentTick();
        manager.look3D().gesture(player, "refus", 1);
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

    /** Il s'en va, ou le plugin s'arrête : plus rien ne reste chez lui. Rend sa zone, null s'il n'en a pas. */
    Plan close() {
        wave = null;
        requests.clear();
        out = true;
        putAway();
        if (player.isOnline()) {
            send();
        }
        return plan;
    }
}

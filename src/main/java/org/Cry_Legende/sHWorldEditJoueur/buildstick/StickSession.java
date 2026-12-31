package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.User;
import net.kyori.adventure.text.Component;
import org.Cry_Legende.sHWorldEditJoueur.api.BuildSticks;
import org.Cry_Legende.sHWorldEditJoueur.api.PlayerBuildStickEvent;
import org.Cry_Legende.sHWorldEditJoueur.api.PlayerBuildStickEvent.Moment;
import net.milkbowl.vault.economy.Economy;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.Placement.Placed;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.WorkZone.Grip;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.WorkZone.Place;
import org.Cry_Legende.sHWorldEditJoueur.config.ConfigManager;
import org.Cry_Legende.sHWorldEditJoueur.managers.Copier;
import org.Cry_Legende.sHWorldEditJoueur.managers.Model;
import org.Cry_Legende.sHWorldEditJoueur.managers.Paste;
import org.Cry_Legende.sHWorldEditJoueur.managers.Turn;
import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneEditor;
import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneEditor.Action;
import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneEditor.Result;
import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneEditor.Stop;
import org.Cry_Legende.sHWorldEditJoueur.utils.Common;
import org.Cry_Legende.sHWorldEditJoueur.utils.Kind;
import org.Cry_Legende.sHWorldEditJoueur.utils.Message;
import org.bukkit.Bukkit;
import org.bukkit.EntityEffect;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.SoundCategory;
import org.bukkit.SoundGroup;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.Arrays;
import java.util.BitSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.function.Consumer;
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

    /** Un clic gauche passe de l'un au suivant. */
    enum Mode {
        /** Met son bloc contre la face visée, comme à la main. */
        SET(Action.SET, 0x4860E07C, null),
        /** Met son bloc à la place de ceux qui y sont. */
        REPLACE(Action.REPLACE, 0x485AB4FF, null),
        REMOVE(Action.REMOVE, 0x58FF9A3C, Material.ORANGE_STAINED_GLASS),
        /** Prend un morceau de l'île dans une sélection, et en pose des copies. */
        COPY(Action.REMOVE, 0x50B57BFF, Material.PURPLE_STAINED_GLASS),
        /** Le déplace. */
        MOVE(Action.REMOVE, 0x50FFD24A, Material.YELLOW_STAINED_GLASS);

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

        /** Il lui faut un bloc choisi. */
        boolean needsBlock() {
            return this == SET || this == REPLACE;
        }

        /** Sa zone est une sélection : ses blocs se prennent, ils ne changent pas sur place. */
        boolean selects() {
            return this == COPY || this == MOVE;
        }

        Mode next() {
            return switch (this) {
                case SET -> REPLACE;
                case REPLACE -> REMOVE;
                case COPY -> MOVE;
                default -> SET;
            };
        }
    }

    /** Le voile d'un modèle qui ne tient pas là où il regarde, et la transparence de celui qui tient : ses blocs se voient bien. */
    private static final int BLOCKED = 0x58FF4B4B, CLEAR = 0x20000000;
    /** Tous les combien de ticks on recompte ce qui lui manque pour poser son modèle. */
    private static final int COUNT = 10;
    /** Un jeu qui ne dit pas quand il relâche le bouton redit son clic tant qu'il le tient : il ne pose pas deux modèles en moins de tant de ticks. */
    private static final int ONE_PUT = 10;
    /**
     * Devant un bloc qui répond (une porte, un coffre), le jeu ne dit pas qu'on tient le bouton : il redit le clic tous les 4 ticks. Sans rien depuis tant de
     * ticks, il est relâché ; une ligne lente peut encore en redire un peu après.
     */
    private static final int ECHO = 6, LATE_ECHO = 10;

    /** Bouton tenu moins longtemps (ticks), c'est un clic, même un peu lent sur une zone qui n'a pas bougé. */
    private static final int CLICK = 4, SLOW_CLICK = 12;
    /** Pendant un clic un peu lent, une main qui tremble de moins de 0,6° (cosinus) n'a pas bougé : à vingt blocs, c'est déjà deux rangées. */
    private static final double STEADY = 0.999945;
    /** Il garde le bouton et avance sans tourner la tête : passé tant de blocs, le bord qu'il tient le suit. */
    private static final double STEPS = 0.5;
    /** Un regard qui a tourné de plus de 12° (cosinus) entre le clic et son relâchement dessine une zone, si court que soit le geste. */
    private static final double FLICK = 0.978;
    /**
     * Une zone de plus de tant de cases ne se retient pas en entier, et ne se relit pas à chaque pas : elle attend de s'être arrêtée tant de ticks. Un clic la
     * remplit par morceaux de cette taille, l'un après l'autre ({@link #goOn}).
     */
    private static final int LARGE = 16384, STILL = 4;
    /** Une étiquette plus loin ou plus haut que cela (blocs) ne se lit plus : elle vient devant lui. */
    private static final double READABLE = 40, TALL = 12;
    /** Des clics plus rapprochés que cela (ticks) sont le même élan : ceux qui suivent la fin d'une zone n'y ajoutent rien. */
    private static final int BURST = 6;
    /** Il vient de se vider : pendant tant de ticks, un clic de plus le dit seulement, sans ouvrir de fenêtre au milieu d'une rafale. */
    private static final int EMPTIED = 20;
    /** Au bout de combien de ticks on relit le monde devant un regard immobile, et ce qui l'entoure (son île, ses réglages). */
    private static final int REREAD = 20, RESET = 100;
    /** Tous les combien de ticks un texte de la barre repart, avant que le jeu ne l'efface (il le montre 60 ticks, les 20 derniers en fondu). */
    private static final int HINT = 30;
    /** Tous les combien de ticks on regarde s'il s'est approché ou éloigné de sa zone, et qui d'autre la voit. */
    private static final int BESIDE = 5, OTHERS = 10;
    /** Demandes qui attendent au plus, et combien passent par tick : un jeu modifié peut en envoyer des centaines. */
    private static final int WAITING = 16, PER_TICK = 4;
    /** Cases changées à la fois quand elles changent une par une : moins de deux dixièmes de milliseconde. */
    private static final int SLICE = 128;
    /** D'aussi loin qu'on touche un bloc sans BuildStick, créatif compris. */
    private static final double TOUCH = 5.2;
    /** Deux coups de bras si proches sont le même clic (ns). */
    private static final long SAME_CLICK = 130_000_000L;

    /** Ce qu'il vise. */
    record Aim(Block block, BlockFace face, Vector point) {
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
    record Step(Aim aim, Cell cell, boolean over, BlockData block, Material item, int each, Material glass) {
        /** Ce qui se montre là. */
        BlockData shown() {
            return block == null ? glass.createBlockData() : block;
        }
    }

    /**
     * Une zone et ce qu'elle deviendra.
     *
     * @param from  le bloc plein d'où elle part
     * @param alone comment son bloc se poserait d'un clic là d'où elle part, null : il n'y tiendrait pas, ou elle ne pose rien
     * @param side  vers où il était tourné en la commençant
     */
    record Plan(WorkZone zone, Aim from, Mode mode, BlockData block, Material item, Placed alone, BlockFace side) {
        /** La même, là où elle en est : ce qui s'y est déjà fait et ce qui s'y fait encore se défont ensemble. */
        boolean same(Plan o) {
            return o != null && zone == o.zone && mode == o.mode && Objects.equals(block, o.block);
        }
    }

    private final StickManager manager;
    private final ConfigManager config;
    private final ZoneEditor editor;
    private final Player player;
    private final User user;
    /** Son jeu dit quand il relâche le bouton. Sinon (joueur Bedrock, jeu d'avant la 1.21.2), une zone se dessine d'un clic à l'autre. */
    private final boolean canHold;

    /** Tout ce qu'il voit et lit. */
    private final StickSight sight;
    private final Lesson lesson;
    /** Sa zone est montrée. */
    private boolean visible;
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
    /** Son dernier clic sur un bloc de près, sur un bloc de loin, sur une créature, et le dernier bloc frappé (ns). Pour le seul fil réseau. */
    long closeAt = swungAt, farAt = swungAt, touchedAt = swungAt, dugAt = swungAt;

    private volatile Mode mode = Mode.SET;
    /** Les blocs qu'il s'apprête à prendre, deux coins à la suite, tant qu'ils attendent son clic ; null sinon. */
    private volatile int[] chosen;
    /** Celui qu'il a en main, null : aucun. Relu quand sa main change, et de temps en temps. */
    private volatile StickItems.Stick stick;
    private volatile boolean dirty = true;
    private int slot = -1;
    private boolean out, allowed;
    /** Une erreur l'a arrêtée ({@link #stop}). */
    private boolean stopped;
    private int allowedUntil;
    // au repos
    private Step step;
    /** Ce qu'il faut montrer a changé ; de toute façon, relu au plus tard à ce tick. */
    private boolean stale = true;
    /** {@link #sight} suit son regard. */
    private boolean watching;
    private int resetAt;
    /** La dernière scène confiée à {@link #sight}. */
    private StickSight.Scene shownIn;

    // le bouton
    private boolean held, onZone, drawing, pulling, moved;
    /** Une zone attend, et il a cliqué ailleurs : relâché, c'est pour elle ; maintenu, il en dessine une autre. */
    private boolean waits;
    private int pressedAt;
    private double[] pressedLook, pressedEye;
    /** Ce qu'il tient de sa zone. */
    private Grip grip;
    /** La zone qu'il dessine, null : il n'y a rien d'où partir. */
    private WorkZone trace;
    /** Ce que dit son étiquette de ce qui l'arrête. */
    private WorkZone.Cut told;
    private int[] traceFrom;
    /** Ce qu'il a cliqué, null : le vide à côté d'un bord, où un simple clic ne fait rien. */
    private Aim pressed;
    /** D'où part la zone qu'il dessine ; {@code pressed}, sauf s'il vise une plante ou à côté d'un bord. */
    private Aim from;
    private Placed alone;
    private BlockFace side;
    private Surroundings around;

    // la zone
    private Plan plan;
    /** Les premières cases que la dernière lecture y a trouvées, null : pas encore lue ; et celles qui ont déjà un bloc. */
    private long[] cells;
    private BitSet over;
    /** Combien de cases en tout, et les objets qu'il faut pour la faire en entier. */
    private int total, price;
    /** Une partie est trop loin pour se lire : elle n'est pas finie tant qu'il ne s'en approche pas. */
    private boolean apart;
    /** À quel tick lire une zone très grande qui vient de bouger, 0 : rien à lire. */
    private int readAt;
    /** La lecture qu'on attend : son numéro, quand elle est partie, et quoi faire quand elle arrivera (null : aucune). */
    private int reading, readingSince;
    /** À partir de quel tick regarder de nouveau s'il est près d'elle. */
    private int watchAt;
    private Runnable whenRead;

    /** Des blocs en train de changer. */
    private static final class Work {
        final ZoneEditor.Edit edit;
        final World world;
        /** Sa zone, null pour un simple clic ou pour défaire. */
        final Plan zone;
        final Material item;
        final boolean removes, undoes;
        /** Sa zone a plus de cases que ce travail n'en prend : elle continuera sans autre clic. */
        boolean part;
        /** Ce qu'on entend quand le premier bloc change. */
        final SoundGroup sounds;
        /** Retire ce qui était montré d'avance ; vrai : les blocs s'en vont. */
        final Consumer<Boolean> vanish;
        /** Combien de cases en tout, combien sont faites, et ce que le BuildStick n'a pas encore payé. */
        final int wanted;
        /** La case du BuildStick qui paie : il peut prendre autre chose en main, tant qu'il ne la vide pas. */
        final int slot;
        /** Ce qu'il lui reste à payer, au moins, tant que c'est le même. */
        int left;
        int changed, owed;
        Result last;
        /** Il continue ce qu'un autre a commencé : leur usure se rend ensemble. */
        boolean adds;
        /** Ce qui vient quand il est fini, à la place de la fin d'une zone. */
        Runnable then;

        Work(ZoneEditor.Edit edit, World world, Plan zone, Material item, boolean removes, boolean undoes, SoundGroup sounds, Consumer<Boolean> vanish, int wanted, int slot, int left) {
            this.edit = edit;
            this.world = world;
            this.zone = zone;
            this.item = item;
            this.removes = removes;
            this.undoes = undoes;
            this.sounds = sounds;
            this.vanish = vanish;
            this.wanted = wanted;
            this.slot = slot;
            this.left = left;
        }
    }

    private Work work;
    /** Sa zone telle qu'un clic la changerait, préparée pendant que le bouton s'enfonce : {@code cells} et {@code left} disent si elle vaut encore. */
    private record Ready(ZoneEditor.Edit edit, long[] cells, BlockData block, int left) {
    }

    private Ready ready;
    /** Une zone finie : son voile se retire une fois les vrais blocs arrivés chez lui. */
    private record Curtain(WorkZone zone, int color, int at) {
    }

    private Curtain curtain;
    /** Un texte lui dit quoi faire maintenant, jusqu'à {@code hintUntil}. */
    private boolean hinted;
    private int hintUntil, explainedAt = -1000, changedAt = -1000, clickedAt = -1000, blindUntil, emptiedUntil = -1000;
    /** Jusqu'à quand un simple clic n'est que la suite de ceux qui ont fini une zone (à droite) ou qui l'ont effacée (à gauche), et s'il en est un. */
    private int burstUntil = -1000, erasedUntil = -1000;
    private boolean burst;
    /** Ce que la dernière fois a coûté au BuildStick, et qu'il n'a pas retrouvé : la défaire ne lui rend jamais plus. */
    private int charged;
    /** La zone que son dernier clic a commencé à remplir : la suite s'y ajoute, et tout se défait d'un coup. */
    private Plan begun;
    /** Le morceau de monde de sa zone, quand il la remplit de loin. */
    private FarChunks.Hold chunks;
    /** Ce que sa sélection contient, quand il copie ou déplace. */
    private Copier.Taken taken;
    /** Le modèle qu'il tient, null : aucun. Sa sélection, cachée, l'attend s'il le lâche. */
    private Cargo cargo;
    private int putAt = -1000;
    /** Le dernier clic sur un bloc qui répond, et si le bouton est resté enfoncé depuis : voir {@link #ECHO}. */
    private int echoAt = -1000;
    private boolean echoed;
    private final boolean bedrock;

    StickSession(StickManager manager, Player player, Plan kept) {
        this.manager = manager;
        this.config = manager.config();
        this.editor = manager.editor();
        this.player = player;
        if (kept != null && (!kept.mode.selects() || manager.advanced(player))) {
            plan = kept;
            mode = kept.mode;
        }
        user = PacketEvents.getAPI().getPlayerManager().getUser(player);
        // un compte Bedrock lié à un compte Java porte l'identité du second : seule la marque de son jeu le trahit
        bedrock = player.getUniqueId().getMostSignificantBits() == 0 || "Geyser".equalsIgnoreCase(player.getClientBrandName());
        canHold = user != null && !bedrock && user.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_2);
        phase = player.getEntityId() & 0xFFFF;
        sight = new StickSight(manager, player, user);
        lesson = new Lesson(manager, player, sight, canHold);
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

    /** Son jeu dit où il est et où il regarde. NaN : comme avant. */
    void moved(double x, double y, double z, float yaw, float pitch) {
        sight.moved(x, y, z, yaw, pitch);
    }

    /** Il a un BuildStick en main, ou vient de l'avoir : où il regarde compte. */
    boolean watches() {
        return carries != 0;
    }

    private void request(int slot, Runnable what) {
        requests.offer(new Request(slot, what));
    }

    /** Ce point est plus loin que la main ne porte. */
    boolean far(Vector point) {
        return point.distanceSquared(player.getEyeLocation().toVector()) > TOUCH * TOUCH;
    }

    /** Son BuildStick porte jusqu'au bloc dont voici le milieu, à quelques pas près : il a pu avancer depuis. */
    boolean reaches(double x, double y, double z) {
        return new Vector(x, y, z).distance(player.getEyeLocation().toVector()) <= config.getSticks().reach + 4;
    }

    /** De près, le clic passe par le serveur, qui l'annonce ensuite ({@link #press(Block, BlockFace, Vector)}). */
    void near() {
        releasesBefore = releases;
    }

    /** Le clic droit sur un bloc, avec le BuildStick de cette case. */
    private static int[] box(WorkZone zone) {
        return new int[] {zone.min[0], zone.min[1], zone.min[2], zone.max[0], zone.max[1], zone.max[2]};
    }

    /** Ce bloc fait partie de ce qu'il va prendre : son clic le prend, même si c'est une porte. De n'importe quel fil. */
    boolean chose(Block b) {
        int[] c = chosen;
        return c != null && b.getX() >= c[0] && b.getY() >= c[1] && b.getZ() >= c[2] && b.getX() <= c[3] && b.getY() <= c[4] && b.getZ() <= c[5];
    }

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
            Location now = sight.eyes();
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
            if (cargo != null) {
                pressCargo(sight.eyes(), Bukkit.getCurrentTick());
            } else if (!held && ready() && waiting()) {
                // sa zone attend : ce clic était pour elle, pas pour ce bloc
                launchZone();
            } else if (!held) {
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

    /** Son jeu a tout effacé : dans un instant, on lui montre tout de nouveau. */
    void wiped() {
        wiped = true;
    }

    /** Le jeu de cet autre joueur, qui voyait peut-être sa zone, a tout effacé. */
    void leave(UUID other) {
        sight.leave(other);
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
            hideCargo();
            stopWatching();
            again();
            // le temps que son jeu ait de nouveau le monde autour de lui
            blindUntil = tick + 20;
        }
        if (curtain != null) {
            close(tick);
        }
        if (chunks != null && work == null && whenRead == null && !chunks.loading()) {
            chunks.release();
            chunks = null;
        }
        if (stick == null) {
            requests.clear();
            putAway();
            chosen = null;
        } else {
            if (!out) {
                takeOut(tick);
            }
            if (mode.selects() && !held && work == null && (tick + phase) % RESET == 0 && !manager.advanced(player)) {
                // il vient d'en perdre le droit
                changedAt = -1000;
                change(Mode.SET);
            }
            watchZone(tick);
            serve(true);
            if (stick == null) {
                held = false;
            } else if (held) {
                hold(tick);
            } else if (work == null && cargo != null) {
                if (tick >= blindUntil) {
                    carry(tick);
                }
            } else if (work == null) {
                if (visible && curtain == null) {
                    refresh(tick);
                }
                if (tick >= blindUntil) {
                    rest(tick);
                }
            }
            chosen = mode.selects() && visible && plan != null && work == null && cargo == null ? box(plan.zone) : null;
            if (visible && plan != null && (tick + phase) % OTHERS == 0) {
                sight.others(manager.onlookers(player, plan.zone));
            }
            if (cargo != null && cargo.shown && cargo.fitted != null && (tick + phase) % OTHERS == 0) {
                Carried shown = carried(cargo);
                int[] corner = cargo.fitted;
                sight.others(manager.onlookers(player, eyes -> shown.distance(corner, eyes)));
            }
            if (hinted && tick % HINT == 0) {
                if (tick > hintUntil) {
                    hinted = false;
                } else {
                    sight.hintAgain();
                }
            }
            if (stick == null || stick.left() == 0) {
                lesson.stop();
            } else {
                lesson.tick(tick, held || work != null);
            }
        }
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
        return stick == null ? null : doing();
    }

    /** Vide, il ne fait plus rien. */
    private BuildSticks.Work doing() {
        boolean works = stick != null && stick.left() > 0;
        return new BuildSticks.Work(works ? stick.block() : null, works && mode == Mode.REMOVE, works && mode == Mode.REPLACE);
    }

    private PlayerBuildStickEvent tell(Moment moment, int amount) {
        // il a déjà autre chose en main : son geste n'est plus celui d'un BuildStick
        if (!PlayerBuildStickEvent.hasListeners() || player.getInventory().getHeldItemSlot() != slot) {
            return null;
        }
        PlayerBuildStickEvent event = new PlayerBuildStickEvent(player, moment, doing(), amount);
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
        // son inventaire dit quand il change ; de loin en loin, on s'en assure
        if (!dirty && s == slot && (tick + phase) % 100 != 0) {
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
            sight.closeZone(curtain.zone.last(), curtain.color, 3, player.getEyeLocation());
        } else if (tick > curtain.at + 3) {
            curtain = null;
            visible = false;
            watchAt = 0;
            sight.hideZone();
        }
    }

    /** Il vient de le prendre en main. */
    private void takeOut(int tick) {
        out = true;
        sight.here();
        tell(Moment.READY);
        learn();
        hint(tick);
    }

    /** Ses premiers pas commencent, continuent, ou lui rappellent qu'il lui faut un bloc. */
    private void learn() {
        if (mode.selects()) {
            // elle n'apprend que les gestes simples
            lesson.stop();
        } else if (stick.left() > 0) {
            lesson.start(lacksBlock(), plan != null && besideZone(), mode);
        }
    }

    /** Il a de quoi travailler, mais aucun bloc choisi. */
    boolean lacksBlock() {
        return stick != null && stick.left() > 0 && !chosen();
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
        hideCargo();
        stopWatching();
        again();
        if (hinted) {
            sight.silence();
        }
        hinted = false;
        lesson.stop();
    }

    // ------------------------------------------------------------------ montrer, cacher, oublier la zone

    private boolean besideZone() {
        return plan.zone.world.equals(player.getWorld().getUID()) && plan.zone.distance(WorkZone.eye(player.getEyeLocation())) <= config.getSticks().visible;
    }

    /** Il s'est approché de sa zone, ou éloigné. */
    private void watchZone(int tick) {
        if (plan == null || cargo != null || tick < watchAt || held || work != null || curtain != null || tick < blindUntil) {
            return;
        }
        watchAt = tick + BESIDE;
        // sans bloc choisi, elle attend qu'il en choisisse un
        if ((chosen() && besideZone()) == visible) {
            return;
        }
        if (visible) {
            hideZone();
            // d'ici, ses clics ne la touchent plus : la barre dit où elle est, et comment la finir
            hint(tick);
        } else if (whenRead != null && tick - readingSince < 2 * REREAD) {
            // elle est en train de se lire
            return;
        } else if (plan.mode != mode || mode.needsBlock() && plan.item != stick.block()) {
            adapt();
        } else {
            read(this::settle);
        }
    }

    private void hideZone() {
        cells = null;
        ready = null;
        whenRead = null;
        reading++;
        readAt = 0;
        watchAt = 0;
        curtain = null;
        if (visible) {
            visible = false;
            sight.hideZone();
        }
        again();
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
        readAt = 0;
        if (p.mode.selects()) {
            manager.copier().take(player, world(), p.zone.first(), p.zone.last(), p.mode == Mode.MOVE, config.getSticks().advanced.most(), found -> found(p, n, () -> {
                taken = found;
                cells = found.cells();
                over = new BitSet();
                total = found.total();
                price = 0;
                apart = found.apart();
            }));
            return;
        }
        editor.scan(player, p.mode.action, world(), p.zone.first(), p.zone.last(), p.block, LARGE, found -> found(p, n, () -> {
            cells = found.cells();
            over = found.over();
            total = found.total();
            price = found.price();
            apart = found.apart();
        }));
    }

    /** La lecture de ce numéro arrive : {@code keep} retient ce qu'elle a trouvé, si c'est encore celle qu'on attend. */
    private void found(Plan p, int n, Runnable keep) {
        manager.guarded(this, () -> {
            if (n != reading || plan != p) {
                return;
            }
            // rangé entre-temps : il la reverra, et elle se relira, quand il le reprendra
            if (stick == null) {
                whenRead = null;
                return;
            }
            keep.run();
            Runnable next = whenRead;
            whenRead = null;
            next.run();
        });
    }

    /** {@link #cells} est ce que la zone contient maintenant. */
    private boolean known() {
        return cells != null && whenRead == null;
    }

    /** Elle vient d'être lue. S'il n'y reste rien à faire, elle a été finie autrement : l'oublier. */
    private void settleOrForget() {
        if (cells.length == 0 && !apart && !(mode.selects() && total > 0)) {
            forget();
        } else {
            settle();
        }
    }

    /** La montrer telle quelle, même s'il n'y a rien à y faire pour l'instant. Remplie de loin, elle l'attend là-bas. */
    private void settle() {
        if (!besideZone()) {
            hideZone();
            return;
        }
        boolean back = !visible;
        visible = true;
        sight.zone(plan.zone, mode.veil, 0, player.getEyeLocation());
        ghosts();
        label(true);
        again();
        if (back && hinted) {
            // la barre disait encore ce que feraient ses clics sans elle
            hint(Bukkit.getCurrentTick());
        }
    }

    /** Une fois par seconde, ce qui a changé dans la zone, quatre fois moins souvent si elle est très grande ; deux fois, son étiquette. */
    private void refresh(int tick) {
        int t = (tick + phase) % 20;
        boolean turn = plan == null || plan.zone.cells() <= LARGE || (tick + phase) % 80 == 0;
        if (t == 0 && turn && (known() || tick - readingSince > 2 * REREAD)) {
            boolean busy = cells != null && cells.length > 0;
            read(busy ? this::settleOrForget : this::settle);
        } else if (t == 10 && known()) {
            label(true);
        }
    }

    // ------------------------------------------------------------------ au repos : ce qu'un clic ferait

    /** Sa zone est là, sous ses yeux ou non : elle attend son clic. */
    private boolean waiting() {
        return visible && plan != null && curtain == null;
    }

    /** Ce qu'il prendrait de sa zone en regardant là, null : il regarde à côté, ou un bloc la cache. */
    private Grip zoneGrip(Location eyes, Aim a) {
        return waiting() ? StickSight.grip(plan.zone, eyes, a, config.getSticks().reach) : null;
    }

    /** Bouton relâché : ce qu'un clic ferait se montre et suit son regard, sans passer par ici. On dit seulement ce qui doit se montrer, et on lit ce qu'il voit. */
    private void rest(int tick) {
        if (!ready()) {
            if (watching) {
                stopWatching();
            }
            return;
        }
        if (stale || !watching || tick >= resetAt) {
            stale = false;
            watching = true;
            resetAt = tick + RESET;
            shownIn = new StickSight.Scene(player.getWorld(), mode, stick.block(), waiting() ? plan.zone.frozen() : null, editor.area(player, player.getWorld()), config.getSticks().reach);
            sight.show(shownIn);
        } else if ((tick + phase) % REREAD == 0) {
            sight.refresh();
        }
        // un coffre, un panneau : lui seul sait s'il est vide
        Aim unsure = sight.unsure(shownIn);
        Step sure = unsure == null ? null : plan(unsure);
        if (sure != null) {
            sight.sure(shownIn, sure);
        }
    }

    /** Plus rien ne se montre là où il regarde. */
    private void stopWatching() {
        watching = false;
        sight.clear();
    }

    /** Ce qu'il vise est à relire. */
    private void again() {
        step = null;
        stale = true;
    }

    /** Son bloc est choisi, ou il ne lui en faut pas. */
    private boolean chosen() {
        return !mode.needsBlock() || stick.block() != null;
    }

    /** Il a de quoi travailler. */
    private boolean ready() {
        return stick.left() > 0 && chosen();
    }

    /** Ce qu'un clic ferait là ; null : rien. */
    private Step plan(Aim a) {
        Step s = step(editor, manager.shapes(), player, a, mode, stick.block());
        return s != null && editor.changes(player, mode.action, s.cell.in(a.block.getWorld()), s.block) ? s : null;
    }

    /** Ce qu'un clic demanderait là, sans regarder s'il est permis. Null : ce bloc ne se pose pas là. Tout fil. */
    static Step step(ZoneEditor editor, BlockShapes shapes, Player player, Aim a, Mode mode, Material chosen) {
        Block b = a.block, at = b;
        if (!mode.needsBlock()) {
            return new Step(a, Cell.of(b), true, null, null, 0, mode.glass);
        }
        BlockData block;
        if (mode == Mode.SET) {
            Placed p = shapes.against(player, chosen, a);
            if (p == null) {
                return null;
            }
            block = p.block();
            at = p.into() ? b : b.getRelative(a.face);
        } else {
            block = shapes.instead(chosen, a, player.getFacing());
        }
        int each = editor.price(block, at);
        return each == 0 ? null : new Step(a, Cell.of(at), !at.isReplaceable(), block, block.getPlacementMaterial(), each, null);
    }

    /** Une zone qui part de ce côté se couche quand il regarde dessous : le sol est là, ou bien rien ne descend plus bas que le bloc visé. */
    private static boolean lies(Aim a) {
        return a.face.getModY() == 0 && (!a.block.getRelative(a.face).getRelative(BlockFace.DOWN).isPassable() || a.block.getRelative(BlockFace.DOWN).isPassable());
    }

    /** Le bloc que cette zone met partout, pour la forme qu'elle a maintenant. Null : elle enlève. {@code alone} et {@code side} : voir {@link Plan}. */
    private BlockData filling(WorkZone zone, Aim from, Placed alone, BlockFace side) {
        Material m = stick.block();
        if (!mode.needsBlock()) {
            return null;
        }
        BlockShapes shapes = manager.shapes();
        BlockData block = mode == Mode.REPLACE ? shapes.instead(m, from, side) : zone.continues() || alone == null ? shapes.beside(player, m, from, alone, side, zone) : alone.block();
        block = BlockShapes.across(block, from, side, zone, sight.eyes());
        return zone.side(1) > 1 ? BlockShapes.whole(block) : block;
    }

    static Cell cell(long c) {
        return new Cell(ZoneEditor.x(c), ZoneEditor.y(c), ZoneEditor.z(c));
    }

    // ------------------------------------------------------------------ le bouton droit

    private void press(Aim a, Location now) {
        int tick = Bukkit.getCurrentTick();
        boolean echoes = canHold && a != null && !player.isSneaking() && StickManager.answers(a.block);
        if (!canHold) {
            // un vieux jeu dit parfois deux fois le même clic, et pas toujours sur le même bloc
            if (tick - clickedAt < 2) {
                return;
            }
            clickedAt = tick;
        }
        if (held) {
            if (echoes) {
                echoAt = tick;
                echoed = true;
            }
            // le serveur croit parfois à un second clic, sur ce que son propre regard lui dit : le premier est le bon
            if (!canHold) {
                letGo();
            }
            return;
        }
        if (tick - echoAt <= LATE_ECHO) {
            // toujours le même appui, sur une ligne lente
            if (echoes) {
                echoAt = tick;
            }
            return;
        }
        if (!ready()) {
            missing(tick);
            return;
        }
        if (cargo != null) {
            pressCargo(now == null ? sight.eyes() : now, tick);
            return;
        }
        if (now == null) {
            now = sight.eyes();
            // vers ce qu'il a cliqué, au plus juste
            Vector to = a.point.clone().subtract(now.toVector());
            if (to.lengthSquared() > 1e-4) {
                now.setDirection(to);
            }
        }
        grip = zoneGrip(now, a);
        onZone = grip != null;
        waits = !onZone && waiting();
        // il clique plus vite que la zone ne se referme : un bloc de plus, là, serait de trop. Maintenu, il en dessine quand même une autre
        burst = !onZone && !waits && tick < burstUntil;
        if (burst) {
            burstUntil = tick + BURST;
        }
        if (!onZone) {
            around = new Surroundings(player.getWorld());
            Aim start = a == null ? around.brink(now, config.getSticks().reach) : a;
            trace = null;
            pressed = null;
            step = null;
            if (start == null && !waits) {
                tell(Moment.STOP);
                return;
            }
            if (start != null && !begin(a, start, now)) {
                return;
            }
        }
        held = true;
        watching = false;
        sight.hold();
        drawing = pulling = moved = false;
        pressedAt = tick;
        if (echoes) {
            echoAt = tick;
            echoed = false;
        }
        pressedLook = WorkZone.look(now);
        pressedEye = WorkZone.eye(now);
        if ((onZone || waits) && known() && cells.length > 0 && !mode.selects()) {
            ready = new Ready(edit(plan.mode, world(), cells, plan.block, plan.same(begun)), cells, plan.block, stick.left());
            ready.edit.prepare();
        }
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

    private boolean refills() {
        return config.getSticks().refill.on() && manager.money() != null;
    }

    /** Il est vide, ou n'a pas de bloc choisi : son clic ouvre de quoi le recharger ou choisir. */
    private void missing(int tick) {
        if (stick.left() > 0) {
            StickMenu.open(manager, player, this);
            return;
        }
        refuse(refills() ? "stick-bar-empty" : "stick-bar-empty-merge", null);
        if (tick < emptiedUntil) {
            emptiedUntil = tick + EMPTIED;
        } else if (refills()) {
            RefillMenu.open(manager, player, this);
        }
    }

    /**
     * Le bouton s'enfonce : ce qu'un simple clic ferait, et la zone qui part de {@code start} s'il reste enfoncé. Rend faux si rien n'est possible ici.
     *
     * @param a ce qu'il vise, null : le vide à côté du bord {@code start}
     */
    private boolean begin(Aim a, Aim start, Location now) {
        World world = start.block.getWorld();
        Component refusal = editor.refusal(player, world);
        if (refusal != null) {
            explain(refusal);
            return false;
        }
        // il était permis quand il l'a choisi, il ne l'est peut-être plus
        if (mode.needsBlock() && !editor.placeable(stick.block())) {
            refuse("stick-bar-not-placeable", stick.block());
            return false;
        }
        pressed = a;
        side = player.getFacing();
        double reach = config.getSticks().reach;
        // de l'herbe, une fleur : la zone part du sol qui les porte
        from = a == null ? start : around.behind(a, now, reach);
        Placed near = a != null && mode == Mode.SET ? manager.shapes().against(player, stick.block(), a) : null;
        alone = from == a || mode != Mode.SET ? near : manager.shapes().against(player, stick.block(), from);
        // une zone attend : un simple clic n'est pas pour ce bloc
        step = a == null || waits ? null : plan(a);
        if (step == null) {
            stopWatching();
        } else {
            watching = false;
            sight.press(step);
        }
        boolean plant = from != a && a != null && mode != Mode.SET;
        Block cell = plant ? a.block : from.block;
        int axis = Surroundings.axis(from.face);
        trace = new WorkZone(world.getUID(), new int[] {cell.getX(), cell.getY(), cell.getZ()}, axis, Surroundings.sign(from.face),
            axis == 0 ? from.point.getX() : axis == 1 ? from.point.getY() : from.point.getZ(), plant, lies(from), place(from, alone),
            new WorkZone.Limits(config.getSticks().side, config.getSticks().cells, reach, world.getMinHeight(), world.getMaxHeight() - 1, editor.area(player, world)));
        trace.draw(WorkZone.eye(now), WorkZone.look(now), around);
        traceFrom = trace.end();
        return true;
    }

    /** Où se met une zone qui part de là. */
    private Place place(Aim from, Placed alone) {
        if (mode != Mode.SET || from.block.isReplaceable()) {
            return Place.IN;
        }
        boolean leans = manager.shapes().leans(stick.block(), from.block);
        // la même dalle, la même bougie : elle s'ajoute à celle qu'il vise
        return alone != null && alone.into() ? leans ? Place.IN : Place.ADD : leans ? Place.ON : Place.FILL;
    }

    /** Le bouton reste enfoncé : il dessine une zone, ou étire la sienne. */
    private void hold(int tick) {
        // son jeu ne tient plus rien : un bloc qui a répondu à sa place, une fenêtre ouverte
        if (canHold && !using && tick - pressedAt >= 2) {
            if (echoAt < pressedAt || tick - echoAt >= ECHO) {
                letGo();
                return;
            }
            if (!echoed) {
                // un clic, ou le début d'un appui : on le saura dans un instant
                return;
            }
        }
        if (tick - pressedAt < CLICK) {
            return;
        }
        Location now = sight.eyes();
        double[] eye = WorkZone.eye(now), look = WorkZone.look(now);
        boolean steady = tick - pressedAt <= SLOW_CLICK && kept(look) > STEADY;
        if (readAt != 0 && tick >= readAt && plan != null) {
            look();
        }
        if (!onZone) {
            if (trace != null) {
                draw(eye, look, 1, steady);
            }
            return;
        }
        if (!pulling) {
            pulling = true;
            around = new Surroundings(player.getWorld());
            plan.zone.take(grip, eye, look);
            hint(tick);
        }
        if (moved || !steady) {
            pull(eye, look);
        } else {
            // d'où il partira vraiment : elle ne saute pas quand il se met à tirer
            plan.zone.take(grip, eye, look);
        }
    }

    /** De combien son regard a tourné depuis le clic (cosinus). */
    private double kept(double[] look) {
        return look[0] * pressedLook[0] + look[1] * pressedLook[1] + look[2] * pressedLook[2];
    }

    /** De combien il s'est déplacé depuis le clic, en blocs. */
    private double walked(double[] eye) {
        return Math.sqrt(Math.pow(eye[0] - pressedEye[0], 2) + Math.pow(eye[1] - pressedEye[1], 2) + Math.pow(eye[2] - pressedEye[2], 2));
    }

    private void pull(double[] eye, double[] look) {
        // tant qu'il n'a pas bougé, rien ne bouge : pris par son arête, un bord n'est pas là où ce regard touche le sol
        if (!moved && kept(look) > STEADY && walked(eye) < STEPS) {
            return;
        }
        if (plan.zone.pull(eye, look, around)) {
            moved = true;
            resized();
        } else {
            retell();
        }
    }

    /** Le coin suit son regard. {@code times} : comme si tant de ticks passaient. {@code steady} : pour l'instant, il n'a fait que cliquer. */
    private void draw(double[] eye, double[] look, int times, boolean steady) {
        boolean changed = false;
        for (int i = 0; i < times; i++) {
            changed |= trace.draw(eye, look, around);
        }
        if (!drawing) {
            // tant qu'il regarde la même case, il n'a fait que cliquer
            if (steady || Arrays.equals(trace.end(), traceFrom) && !trace.stands()) {
                return;
            }
            // celle d'avant laisse sa place
            hideZone();
            drawing = changed = true;
            stopWatching();
            plan = plan(trace, from, alone, side);
            hint(Bukkit.getCurrentTick());
        }
        if (changed) {
            resized();
        } else {
            retell();
        }
    }

    /** Elle s'arrête maintenant avant ce qu'il regarde, ou n'est plus arrêtée : son étiquette le dit, même si sa taille n'a pas bougé. */
    private void retell() {
        if (known() && plan.zone.cut() != told) {
            label(false);
        }
    }

    /**
     * Le regard au moment où il relâche : il a pu filer depuis le dernier tick, et un geste plus court qu'un clic dessine quand même sa zone. Ce qui demande
     * quelques ticks (se dresser, se retourner) se décide là, tout de suite.
     */
    private void catchUp() {
        Location now = sight.eyes();
        double[] eye = WorkZone.eye(now), look = WorkZone.look(now);
        if (onZone) {
            if (pulling) {
                pull(eye, look);
            }
        } else if (trace != null && (drawing || kept(look) < FLICK)) {
            draw(eye, look, 4, false);
        }
    }

    private Plan plan(WorkZone zone, Aim from, Placed alone, BlockFace side) {
        BlockData b = filling(zone, from, alone, side);
        return new Plan(zone, from, mode, b, b == null ? null : b.getPlacementMaterial(), alone, side);
    }

    /** La zone vient de changer de taille : son voile suit le regard, et ce qu'elle contient s'écrit au tick suivant. */
    private void resized() {
        // une rangée de dalles devient un mur de dalles entières, un sol se prolonge au lieu de se couvrir, des escaliers se tournent en travers
        plan = plan(plan.zone, plan.from, plan.alone, plan.side);
        if (pulling) {
            sight.light(plan.zone.holds());
        }
        visible = true;
        sight.zone(plan.zone, mode.veil, 2, player.getEyeLocation());
        int before = cells == null ? 0 : cells.length, longest = plan.zone.longest();
        if (plan.zone.cells() > LARGE) {
            // ses mesures le suivent, ce qu'elle contient s'écrit dès qu'elle s'arrête
            cells = null;
            whenRead = null;
            reading++;
            readAt = Bukkit.getCurrentTick() + STILL;
            sight.unfill();
            label(false);
        } else {
            look();
        }
        tell(Moment.DRAW, longest);
        sight.sound("minecraft:block.mud.place", plan.zone.cells() > before ? 0.28f : 0.16f, 1.0f + 0.03f * Math.min(longest, 26));
    }

    /** Ce qu'elle contient, pendant qu'il la dessine. */
    private void look() {
        read(() -> {
            ghosts();
            label(false);
        });
    }

    /** Le bouton est relâché. Ce qui s'était préparé en l'enfonçant a servi, ou ne servira plus. */
    private void letGo() {
        catchUp();
        released();
        ready = null;
    }

    private void released() {
        int tick = Bukkit.getCurrentTick();
        held = false;
        stale = true;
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
            if (waits && tick - pressedAt > SLOW_CLICK) {
                // il a tenu le bouton sans rien dessiner
                again();
                tell(Moment.STOP);
            } else if (onZone || waits) {
                launchZone();
            } else if (burst || pressed == null) {
                again();
                tell(Moment.STOP);
            } else if (mode.selects()) {
                selectOne();
            } else {
                launchStep();
            }
            return;
        }
        drawing = pulling = false;
        plan.zone.drop();
        tell(Moment.STOP);
        if (known()) {
            drawn();
        } else if (readAt != 0) {
            read(this::drawn);
        } else {
            whenRead = this::drawn;
        }
    }

    /** Sa zone est dessinée, et lue : elle attend un clic. */
    private void drawn() {
        // rien à y changer pour l'instant : elle reste, il en tirera un côté
        ghosts();
        label(true);
        if (!mode.selects()) {
            lesson.drawn();
        }
        hint(Bukkit.getCurrentTick());
    }

    /** Un simple clic, pour copier ou déplacer : ce bloc-là est sa sélection, il en tirera les côtés. */
    private void selectOne() {
        hideZone();
        stopWatching();
        plan = plan(trace, from, alone, side);
        plan.zone.drop();
        visible = true;
        sight.zone(plan.zone, mode.veil, 0, player.getEyeLocation());
        sound("minecraft:block.mud.place", 0.28f, 1.0f);
        tell(Moment.STOP);
        read(this::drawn);
    }

    // ------------------------------------------------------------------ copier, déplacer : le modèle qu'il tient

    /** Un clic sur sa sélection : ses blocs le suivent. */
    private void pick() {
        int most = config.getSticks().advanced.most();
        if (total > most) {
            hinted = false;
            bar(Message.icon(config, "stick-bar-big").with("amount", Common.number(most)));
            tell(Moment.REFUSED);
            return;
        }
        if (cells.length == 0 || apart) {
            refuse(apart ? "stick-bar-apart-select" : "stick-bar-nothing-" + mode.key, null);
            return;
        }
        boolean moves = mode == Mode.MOVE;
        if (moves && total > stick.left()) {
            refuse("stick-bar-worn", null);
            return;
        }
        if (taken.hung() > 0) {
            // leur mur parti, ils tomberaient par terre
            hinted = false;
            bar(Message.icon(config, "stick-bar-hung").with("amount", Common.number(taken.hung())));
            tell(Moment.REFUSED);
            return;
        }
        // son voile reste, il glisse jusqu'à la place du modèle
        sight.unfill();
        visible = false;
        cells = null;
        whenRead = null;
        reading++;
        readAt = 0;
        again();
        Cargo next = new Cargo(taken.model(), moves ? new Copier.From(plan.zone.first(), plan.zone.last(), taken) : null, world(), taken.at()[1]);
        next.rest(player.getEyeLocation(), taken.at());
        hold(next);
    }

    /** Il tient ce modèle à partir de maintenant. */
    private void hold(Cargo next) {
        stopWatching();
        cargo = next;
        showCargo();
        sound("minecraft:entity.item.pickup", 0.3f, 0.8f);
        hint(Bukkit.getCurrentTick());
    }

    Cargo cargo() {
        return cargo;
    }

    /** La suite d'une copie, qui attend des objets : ses mesures, et à combien de blocs de lui elle est. */
    record Rest(String sizes, double far) {
    }

    /** Null : aucune copie ne l'attend. */
    Rest rest() {
        if (cargo == null || cargo.pinned == null) {
            return null;
        }
        Carried shape = carried(cargo);
        return new Rest(shape.sizes(), shape.distance(cargo.pinned, player.getEyeLocation()));
    }

    /** Il reprend un modèle qu'il a gardé. */
    void take(Model model) {
        if (held || stick == null || work != null || !manager.advanced(player)) {
            return;
        }
        changedAt = -1000;
        // la zone qu'il voulait remplir n'est pas sa sélection : elle l'attend
        hideZone();
        change(Mode.COPY);
        if (mode == Mode.COPY && cargo == null) {
            hideZone();
            again();
            hold(new Cargo(model, null, player.getWorld(), player.getLocation().getBlockY()));
        }
    }

    /** Il garde ce qu'il tient, dans le sens où il le tient. */
    void save() {
        if (cargo == null) {
            return;
        }
        int most = config.getSticks().advanced.saved();
        manager.models().save(player.getUniqueId(), cargo.model, cargo.turn, config.getText("stick-model-name"), most, kept -> {
            boolean saved = kept.name() != null;
            Message.chat(config, saved ? "stick-model-saved" : kept.full() ? "stick-model-full" : "stick-model-failed").with("name", saved ? kept.name() : "").with("amount", most).send(player);
            player.playSound(player, saved ? "minecraft:entity.experience_orb.pickup" : "minecraft:entity.villager.no", saved ? 0.35f : 0.6f, saved ? 1.2f : 1);
        });
    }

    private Carried carried(Cargo c) {
        return c.carried(player.getWorld(), config.getSticks().reach, c.blocked() ? BLOCKED : (c.moves() ? Mode.MOVE : Mode.COPY).veil & 0xFFFFFF | CLEAR);
    }

    private void showCargo() {
        Cargo c = cargo;
        c.shown = true;
        c.fitted = null;
        c.fit = null;
        Carried now = carried(c);
        labelCargo();
        sight.carry(now);
        // un joueur Bedrock n'en voit que la boîte : son jeu ne sait pas faire glisser des blocs portés par un autre
        if (!bedrock) {
            Turn turn = c.turn;
            manager.copier().outside(c.model, turn, ModelDisplay.MOST, pieces -> manager.guarded(this, () -> {
                if (cargo == c && c.shown && c.turn.equals(turn)) {
                    sight.pieces(pieces, now);
                }
            }));
        }
    }

    private void hideCargo() {
        if (cargo != null && cargo.shown) {
            cargo.shown = false;
            cargo.asking = false;
            sight.uncarry();
        }
    }

    /** Il le lâche : sa sélection revient, s'il ne l'a pas encore posé. */
    void drop() {
        if (cargo == null || held || work != null) {
            return;
        }
        hideCargo();
        cargo = null;
        watchAt = 0;
        again();
        sound("minecraft:ui.button.click", 0.25f, 0.8f);
        hint(Bukkit.getCurrentTick());
    }

    /** Un quart de tour vers la droite, ou comme dans un miroir. Celui qui attend des objets se reprend d'abord en main. */
    private void turn() {
        if (cargo.pinned != null) {
            cargo.pinned = null;
            cargo.begun = false;
        } else {
            cargo.turn(cargo.turn.right());
        }
        turned();
    }

    void mirror() {
        if (cargo == null || held || work != null || cargo.pinned != null) {
            return;
        }
        // retourné de gauche à droite, tel qu'il le voit
        BlockFace facing = player.getFacing();
        cargo.turn(cargo.turn.flip(facing == BlockFace.NORTH || facing == BlockFace.SOUTH));
        turned();
    }

    private void turned() {
        showCargo();
        sound("minecraft:ui.button.click", 0.25f, 1.0f);
        hint(Bukkit.getCurrentTick());
    }

    /** À chaque tick : ce que le poser là où il regarde ferait, dès que la réponse d'avant est arrivée. */
    private void carry(int tick) {
        Cargo c = cargo;
        World w = player.getWorld();
        if (c.moves() && w != c.home) {
            drop();
            return;
        }
        if (leftBehind(c)) {
            // il est parti chercher ce qui lui manque : la suite l'attend là-bas
            if (c.shown) {
                hideCargo();
                hint(tick);
            }
            return;
        }
        if (c.wakes(player.getEyeLocation()) && c.shown) {
            sight.carry(carried(c));
        }
        if (c.quiet) {
            return;
        }
        if (!c.shown) {
            showCargo();
            if (c.pinned != null && hinted) {
                // de retour près d'elle, un clic la continue de nouveau
                hint(tick);
            }
        }
        int[] corner = sight.corner();
        if (corner == null || c.asking || Arrays.equals(corner, c.fitted) && tick - c.askedAt < REREAD) {
            return;
        }
        c.asking = true;
        c.askedAt = tick;
        Turn turn = c.turn;
        manager.copier().fit(player, w, c.model, turn, corner, c.from, fit -> manager.guarded(this, () -> {
            c.asking = false;
            if (cargo != c || !c.shown || !c.turn.equals(turn)) {
                return;
            }
            boolean blocked = c.blocked();
            c.fitted = corner;
            c.fit = fit;
            int now = Bukkit.getCurrentTick();
            if (!c.moves() && now >= c.countAt) {
                c.countAt = now + COUNT;
                c.missing = manager.copier().lacks(player, fit.needs());
            }
            if (c.blocked() != blocked) {
                sight.carry(carried(c));
            }
            labelCargo();
        }));
    }

    /** L'étiquette de son modèle : ses mesures, ce qui se poserait, et ce qui l'en empêche. */
    private void labelCargo() {
        Cargo c = cargo;
        String key = c.moves() ? Mode.MOVE.key : Mode.COPY.key;
        Copier.Fit fit = c.fit;
        int left = stick == null ? 0 : stick.left(), others = c.missing.size() < 2 ? 0 : c.missing.values().stream().skip(1).mapToInt(i -> i).sum();
        Map.Entry<Material, Integer> first = c.missing.isEmpty() ? null : c.missing.entrySet().iterator().next();
        String next, amount = "";
        if (fit == null) {
            next = "stick-label-looking";
        } else if (c.blocked()) {
            next = fit.outside() > 0 ? "stick-label-outside" : "stick-label-blocked";
            amount = Common.number(fit.blocked());
        } else if (!c.moves() && fit.places() == 0) {
            next = "stick-label-here";
        } else if (first != null) {
            next = others > 0 ? "stick-label-lacks-more" : "stick-label-lacks";
            amount = Common.number(first.getValue());
        } else if (!c.moves() && fit.places() > left) {
            next = "stick-label-worn";
            amount = Common.number(left);
        } else {
            next = c.pinned != null ? "stick-label-click-on" : "stick-label-click-put";
        }
        String sizes = carried(c).sizes(), said = config.getText(next).replace("%amount%", amount).replace("%others%", Common.number(others));
        int blocks = c.model.size();
        sight.carriedLabel(() -> {
            Message text = Message.icon(config, "stick-label-carry-" + key).with("sizes", sizes).with("amount", Common.number(blocks)).with("next", said);
            return first == null ? text : text.block("type", first.getKey());
        }, () -> Message.icon(config, "stick-label-seen-" + key).with("player", player.getName()).with("sizes", sizes));
    }

    /** Le bouton droit s'enfonce : il pose ce qu'il tient, une seule fois tant qu'il ne le relâche pas. */
    private void pressCargo(Location eyes, int tick) {
        held = canHold;
        onZone = drawing = pulling = moved = waits = burst = false;
        trace = null;
        pressed = null;
        pressedAt = tick;
        boolean again = !canHold && tick - putAt < ONE_PUT;
        putAt = tick;
        if (again) {
            return;
        }
        Cargo c = cargo;
        if (c.pinned != null && !c.shown) {
            refuse("stick-bar-pinned-far", null);
            return;
        }
        put(c.pinned != null ? c.pinned : carried(c).corner(eyes));
    }

    /** Pose la suite de ce qui attend là-bas, sans y retourner. */
    void putFromHere() {
        reread();
        if (stick == null || held || work != null || cargo == null || cargo.pinned == null) {
            return;
        }
        if (stick.left() == 0) {
            missing(Bukkit.getCurrentTick());
            return;
        }
        put(cargo.pinned);
    }

    /** Pose le modèle à ce coin. Les morceaux de monde d'où il part et où il va restent là jusqu'à la fin. */
    private void put(int[] corner) {
        Cargo c = cargo;
        World w = player.getWorld();
        Component refusal = editor.refusal(player, w);
        if (refusal != null) {
            explain(refusal);
            return;
        }
        if (chunks != null) {
            chunks.release();
        }
        int[] end = carried(c).end(corner), low = corner.clone(), high = end;
        if (c.moves()) {
            WorkZone from = plan.zone;
            for (int i = 0; i < 3; i++) {
                low[i] = Math.min(low[i], from.min[i]);
                high[i] = Math.max(high[i], from.max[i]);
            }
        }
        chunks = manager.chunks().hold(w, low, high, () -> manager.guarded(this, () -> {
            reread();
            if (stick == null || cargo != c || work != null || player.getWorld() != w) {
                return;
            }
            hinted = false;
            Paste paste = c.moves() ? manager.copier().move(player, w, c.from, c.turn, corner, stick.left())
                : manager.copier().copy(player, w, c.model, c.turn, corner, stick.left(), c.begun);
            begun = null;
            work = new Work(paste, w, null, null, false, false, c.model.main().getSoundGroup(), null, c.model.size(), slot, stick.left());
            work.adds = c.begun;
            Work mine = work;
            work.then = () -> put(c, paste.report(), corner, mine);
            first();
        }));
    }

    /** C'est posé, ou pas : ce qu'il en est. */
    private void put(Cargo c, Paste.Report r, int[] corner, Work w) {
        Stop stop = w.last.stop();
        StickItems.Stick payer = payer(w);
        if (stop == Stop.REFUSED || stop == Stop.ERROR) {
            if (stop == Stop.REFUSED) {
                explain(w.last.refusal());
            } else {
                refuse("stick-bar-unavailable", null);
            }
            return;
        }
        String left = Common.number(payer == null ? 0 : payer.left());
        c.fitted = null;
        if (w.changed > 0) {
            if (plan != null && plan.mode.selects()) {
                // sa sélection a servi
                plan = null;
            }
            putAt = Bukkit.getCurrentTick();
            sound("minecraft:entity.experience_orb.pickup", 0.35f, 1.2f);
        }
        if (!c.moves() && (!r.missing().isEmpty() || r.worn())) {
            // la suite se posera là, quand il aura de quoi
            c.pinned = corner;
            c.begun |= w.changed > 0;
            c.missing = r.missing();
            // il a pu ranger l'outil pendant ce temps
            if (out) {
                showCargo();
            }
            hint(Bukkit.getCurrentTick());
            if (r.missing().isEmpty()) {
                refuse(payer == null || payer.left() == 0 ? refills() ? "stick-bar-empty" : "stick-bar-empty-merge" : "stick-bar-worn", null);
                return;
            }
            Map.Entry<Material, Integer> first = r.missing().entrySet().iterator().next();
            int others = r.missing().values().stream().skip(1).mapToInt(i -> i).sum();
            hinted = false;
            bar(Message.icon(config, others > 0 ? "stick-bar-lacks-more" : "stick-bar-lacks").with("others", Common.number(others)).with("amount", Common.number(first.getValue())).block("type", first.getKey()));
            if (w.changed == 0) {
                tell(Moment.REFUSED);
            }
            return;
        }
        if (w.changed == 0) {
            hinted = false;
            if (c.moves() && r.total() == 0 && !r.far()) {
                // quelqu'un a tout enlevé là-bas : il ne tient plus rien
                hideCargo();
                cargo = null;
                plan = null;
                again();
                refuse("stick-bar-nothing-move", null);
                return;
            }
            bar(Message.icon(config, r.far() ? "stick-bar-apart-select" : r.worn() ? "stick-bar-worn" : r.outside() > 0 ? "stick-bar-outside" : r.blocked() > 0 ? "stick-bar-blocked" : "stick-bar-here")
                .with("amount", Common.number(r.blocked())));
            tell(Moment.REFUSED);
            return;
        }
        if (c.moves()) {
            hideCargo();
            cargo = null;
            // un clic de trop ne commence pas une autre sélection
            burstUntil = Bukkit.getCurrentTick() + BURST;
            again();
        } else {
            c.pinned = null;
            c.begun = false;
            hideCargo();
            c.rest(player.getEyeLocation(), corner);
            c.quiet = true;
        }
        hinted = false;
        bar(Message.icon(config, c.moves() ? "stick-bar-done-move" : r.blocked() + r.outside() > 0 ? "stick-bar-done-copy-part" : "stick-bar-done-copy")
            .with("others", Common.number(r.blocked() + r.outside())).with("left", left).with("amount", Common.number(w.changed)));
    }

    // ------------------------------------------------------------------ changer de mode ou de bloc

    /** Clic gauche : efface la zone qui attend, où qu'il regarde ; sans zone, passe de poser à remplacer, puis enlever. Sans bloc choisi, il le choisit d'abord. */
    private void eraseOrSwitch() {
        if (held) {
            return;
        }
        int tick = Bukkit.getCurrentTick();
        if (cargo != null) {
            turn();
        } else if (waiting()) {
            forget();
            erasedUntil = tick + BURST;
            sound("minecraft:ui.button.click", 0.25f, 0.8f);
            lesson.erased();
            hint(tick);
        } else if (tick < erasedUntil) {
            erasedUntil = tick + BURST;
        } else if (lacksBlock()) {
            StickMenu.open(manager, player, this);
        } else {
            change(mode.next());
        }
    }

    /** Il ouvre la fenêtre. */
    void opened() {
        if (stick != null && chosen()) {
            lesson.opened();
        }
    }

    /** Pose, remplace ou enlève. Une zone déjà dessinée le suit. */
    void change(Mode m) {
        if (m == mode && cargo == null || held || stick == null || tooSoon()) {
            return;
        }
        if (cargo != null) {
            hideCargo();
            cargo = null;
            watchAt = 0;
        }
        mode = m;
        again();
        stopWatching();
        tell(Moment.READY);
        tell(Moment.CHOICE);
        sound("minecraft:ui.button.click", 0.25f, 1.0f);
        follow();
        learn();
        hint(Bukkit.getCurrentTick(), false);
    }

    /** Il vient de changer de geste ou de bloc : sa zone le suit. Une zone finie garde son voile encore un instant, mais il n'y a plus rien à y faire. */
    private void follow() {
        if (plan != null && visible) {
            adapt();
        } else if (plan != null) {
            // elle se remplissait peut-être de loin : la suite ne serait plus ce qu'il a demandé
            hideZone();
        }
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

    /** Il pose ce bloc à partir de maintenant. */
    void choose(Material block) {
        // le bon : il a pu changer de main entre son clic et maintenant
        reread();
        if (stick == null || held || !editor.placeable(block) || block == stick.block() && !mode.selects() || tooSoon()) {
            return;
        }
        player.getInventory().setItem(slot, manager.items().choosing(stick, block));
        reread();
        if (mode.selects()) {
            // il veut poser ce bloc
            changedAt = -1000;
            change(Mode.SET);
        }
        stopWatching();
        again();
        tell(Moment.READY);
        tell(Moment.CHOICE);
        sound("minecraft:entity.item.pickup", 0.25f, 1.3f);
        follow();
        hinted = false;
        lesson.chosen();
        bar(Message.icon(config, "stick-bar-chosen").block("type", block));
    }

    /** La zone qui attend, avec un autre mode ou un autre bloc. */
    private void adapt() {
        if (!chosen()) {
            hideZone();
            return;
        }
        plan = plan(plan.zone, plan.from, mode == Mode.SET ? manager.shapes().against(player, stick.block(), plan.from) : null, plan.side);
        read(this::settle);
    }

    // ------------------------------------------------------------------ une zone

    private World world() {
        return plan.from.block.getWorld();
    }

    /** Quand la zone est petite, montre aussi ses blocs un par un. */
    private void ghosts() {
        if (visible) {
            sight.fill(cells, over, plan.block == null ? mode.glass.createBlockData() : plan.block, world());
        }
    }

    /** L'étiquette, là où il regarde : les mesures, ce qui va changer, et quoi faire. */
    private void label(boolean waits) {
        WorkZone z = plan.zone;
        Location now = sight.eyes();
        double[] q = z.corner();
        double far = Math.sqrt(Math.pow(q[0] - now.getX(), 2) + Math.pow(q[1] - now.getY(), 2) + Math.pow(q[2] - now.getZ(), 2));
        // au-dessus de la zone ; en dessous quand il l'a tirée vers le bas et la regarde d'en bas
        boolean under = z.climbs() < 0 || z.climbs() == 0 && z.side(1) > 2 && q[1] < (z.min[1] + z.max[1] + 1) / 2.0 && now.getY() <= z.max[1] + 1;
        q[1] = under ? z.min[1] - 0.25 - 0.16 * far : z.max[1] + 1.35;
        if (waits && !under && (far > READABLE || q[1] - now.getY() > TALL)) {
            q = z.beside(WorkZone.eye(now), WorkZone.look(now));
            far = Math.sqrt(Math.pow(q[0] - now.getX(), 2) + Math.pow(q[1] - now.getY(), 2) + Math.pow(q[2] - now.getZ(), 2));
        }
        // pendant qu'il la dessine, ce qui lui manque ne s'écrit pas : inutile de compter ses blocs à chaque tick
        // très grande et en mouvement, elle n'est pas encore lue : au plus, toutes ses cases
        int n = cells == null ? z.cells() : total, missing = waits ? missing() : 0, uses = stick.left(), items = cells == null ? n : price;
        String key = mode.key, sizes = z.sizes();
        Material item = plan.item;
        WorkZone.Cut cut = z.cut();
        told = waits ? null : cut;
        double[] at = q;
        double distance = far;
        boolean elsewhere = apart, selects = mode.selects(), wears = mode != Mode.COPY;
        int most = selects ? config.getSticks().advanced.most() : Integer.MAX_VALUE;
        // ceux qui ne se prennent pas : les plus nombreux par leur nom, puis combien d'autres
        Map<Copier.Left, Integer> left = !selects || cells == null || taken == null ? Map.of() : taken.left();
        Map.Entry<Copier.Left, Integer> stays = left.isEmpty() ? null : left.entrySet().iterator().next();
        int others = left.values().stream().skip(1).mapToInt(i -> i).sum();
        sight.label(() -> {
            Message text = Message.icon(config, "stick-label-" + key).with("sizes", sizes).with("amount", Common.number(n)).with("items", Common.number(items))
                .with("stays", stays == null ? "" : config.getText("stick-label-stays-" + key).replace("%count%", Common.number(stays.getValue()))
                    .replace("%more%", others == 0 ? "" : config.getText("stick-label-stays-more").replace("%others%", Common.number(others))))
                .with("next", !waits ? cut == null ? "" : config.getText("stick-label-" + cut.name().toLowerCase(Locale.ROOT))
                    : n == 0 ? config.getText(elsewhere ? "stick-label-apart" : selects ? "stick-label-nothing-select" : "stick-label-nothing")
                    : n > most ? config.getText("stick-label-big").replace("%amount%", Common.number(most))
                    : missing > 0 ? config.getText("stick-label-missing").replace("%amount%", Common.number(missing))
                    : wears && n > uses ? config.getText("stick-label-worn").replace("%amount%", Common.number(uses))
                    : config.getText("stick-label-click-" + key));
            if (stays != null) {
                text.part("block", config.name(stays.getKey().name(), stays.getKey().mark()));
            }
            return item == null ? text : text.block("type", item);
        }, at, distance, () -> {
            Message text = Message.icon(config, "stick-label-seen-" + key).with("player", player.getName()).with("sizes", sizes);
            return item == null ? text : text.block("type", item);
        });
    }

    /** Combien de blocs il lui manque pour remplir la zone. */
    private int missing() {
        return plan.item == null ? 0 : Math.max(0, price - editor.owned(player, plan.item));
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
        launch(null, s.aim.block.getWorld(), new long[] {ZoneEditor.pack(s.cell.x(), s.cell.y(), s.cell.z())}, s.block, s.item, sight::vanish);
        watching = false;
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
        if (mode.selects()) {
            pick();
            return;
        }
        if (cells.length == 0) {
            refuse(apart ? "stick-bar-apart" : "stick-bar-nothing-" + mode.key, null);
            return;
        }
        if (plan.item != null && !editor.owns(player, plan.item, Math.min(price, 1))) {
            // elle attend qu'il revienne avec les blocs
            refuse("stick-bar-no-block-zone", plan.item);
            label(true);
            return;
        }
        launch(plan, world(), cells, plan.block, plan.item, sight::vanishZone);
    }

    // ------------------------------------------------------------------ remplir de loin

    /** Sa zone l'attend là où un clic d'ici ne la touche pas : elle se finit par la fenêtre. */
    private boolean leftBehind() {
        return chosen() && zone() != null && !besideZone() && editor.refusal(player, player.getWorld()) == null;
    }

    /** La suite de cette copie l'attend trop loin pour qu'un clic la pose. */
    private boolean leftBehind(Cargo c) {
        return c.pinned != null && carried(c).distance(c.pinned, player.getEyeLocation()) > config.getSticks().visible;
    }

    /** Sa zone, montrée ou non ; null s'il n'en a pas dans ce monde. */
    WorkZone zone() {
        return plan != null && !mode.selects() && plan.zone.world.equals(player.getWorld().getUID()) ? plan.zone : null;
    }

    /**
     * Remplit sa zone d'où il est, avec ce qu'il a sur lui, sans y retourner. Un clic de loin ne la voit pas : il passe par la fenêtre. Les morceaux de monde où
     * elle est se chargent d'abord, et restent là jusqu'à la fin.
     */
    void fillFromHere() {
        reread();
        if (stick == null || held || work != null || zone() == null) {
            return;
        }
        if (!ready()) {
            missing(Bukkit.getCurrentTick());
            return;
        }
        if (waiting()) {
            launchZone();
            return;
        }
        Component refusal = editor.refusal(player, world());
        if (refusal != null) {
            explain(refusal);
            return;
        }
        if (chunks != null) {
            chunks.release();
        }
        Plan p = plan;
        Mode wanted = mode;
        Material block = stick.block();
        hinted = false;
        chunks = manager.chunks().hold(world(), p.zone, () -> manager.guarded(this, () -> {
            // il a changé d'avis pendant que là-bas se chargeait : ce clic ne compte plus
            if (stick == null || plan != p || held || visible || work != null || !ready() || mode != wanted || wanted.needsBlock() && stick.block() != block) {
                return;
            }
            if (p.mode != mode || mode.needsBlock() && p.item != stick.block()) {
                plan = plan(p.zone, p.from, mode == Mode.SET ? manager.shapes().against(player, stick.block(), p.from) : null, p.side);
            }
            read(this::launchZone);
        }));
    }

    /** Commence à changer ces blocs ; la première tranche part dans ce tick. {@code zone} : null pour un simple clic. */
    private void launch(Plan zone, World w, long[] wanted, BlockData block, Material item, Consumer<Boolean> vanish) {
        reread();
        if (stick == null || work != null) {
            return;
        }
        hinted = false;
        boolean removes = block == null;
        BlockData heard = removes ? cell(wanted[0]).in(w).getBlockData() : block;
        Ready r = ready;
        ready = null;
        boolean more = zone != null && zone.same(begun);
        ZoneEditor.Edit edit = r != null && r.cells == wanted && r.block == block && r.left == stick.left() ? r.edit : edit(zone == null ? mode : zone.mode, w, wanted, block, more);
        if (!more) {
            begun = null;
        }
        work = new Work(edit, w, zone, item, removes, false, heard.getSoundGroup(), vanish, zone == null ? wanted.length : total, slot, stick.left());
        work.part = zone != null && total > wanted.length;
        work.adds = more;
        first();
    }

    private ZoneEditor.Edit edit(Mode m, World w, long[] cells, BlockData block, boolean more) {
        return editor.edit(player, block == null ? Action.REMOVE : m.action, w, cells, block, stick.left(), more);
    }

    /** Les premiers blocs viennent de changer : cela s'entend, et les autres plugins l'apprennent. */
    private void began(Work now) {
        tell(now.undoes ? Moment.CHOICE : Moment.DONE, now.changed);
        Location at = now.undoes ? player.getLocation() : at(cell(now.last.cells()[now.last.cells().length / 2]), now.world);
        boolean breaks = now.removes || now.undoes;
        now.world.playSound(at, breaks ? now.sounds.getBreakSound() : now.sounds.getPlaceSound(), SoundCategory.BLOCKS, 0.7f, now.sounds.getPitch() * (breaks ? 0.9f : 1));
    }

    private void first() {
        boolean more = advance();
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
            boolean first = now.changed == 0;
            // la fois d'avant ne se défait plus, sauf si c'est la même zone qui continue : son usure ne se rendra plus
            if (first && !now.undoes && !now.adds) {
                charged = 0;
            }
            if (first) {
                begun = now.zone;
            }
            now.changed += r.changed();
            now.owed += r.changed();
            if (first) {
                began(now);
            }
        }
        return !now.edit.done();
    }

    /** Ce qu'il a demandé se prépare à côté : rien de plus à faire dans ce tick. */
    boolean waits() {
        return work != null && work.edit.waits();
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
            boolean last = payer.left() <= n, held = player.getInventory().getHeldItemSlot() == work.slot;
            if (last && held && config.getSticks().breaks) {
                broken();
            }
            manager.items().use(player, work.slot, n);
            if (last && !config.getSticks().breaks) {
                emptiedUntil = Bukkit.getCurrentTick() + EMPTIED;
            }
        }
        boolean empty = stick != null && stick.left() == 0;
        reread();
        // il vient de se vider, ou défaire lui a rendu de quoi travailler
        if (stick != null && stick.left() == 0 != empty) {
            tell(Moment.READY);
        }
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
        if (w.then != null) {
            again();
            w.then.run();
            return;
        }
        if (w.vanish != null) {
            w.vanish.accept(w.removes);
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
        int rest = waits ? Math.max(0, w.wanted - w.changed) : 0;
        Stop stop = w.last.stop();
        boolean goesOn = waits && w.part && stop == Stop.NONE;
        if (w.zone != null && !goesOn) {
            burstUntil = Bukkit.getCurrentTick() + BURST;
            sound("minecraft:entity.experience_orb.pickup", 0.35f, 1.2f);
            lesson.filled();
        }
        boolean away = waits && rest == 0 && apart;
        if (waits && rest == 0 && !away) {
            curtain = new Curtain(w.zone.zone, mode.veil, Bukkit.getCurrentTick() + 1);
            plan = null;
            cells = null;
        } else if (waits) {
            // ce qu'il en reste
            read(goesOn ? this::goOn : this::settleOrForget);
        }
        StickItems.Stick payer = payer(w);
        if (payer == null) {
            return;
        }
        if (payer.left() == 0) {
            refuse(refills() ? "stick-bar-empty" : "stick-bar-empty-merge", null);
            return;
        }
        Message text = rest > 0 && stop == Stop.BLOCKS ? Message.icon(config, "stick-bar-missing").with("amount", Common.number(rest))
            : stop == Stop.ROOM ? Message.icon(config, "stick-bar-full")
            : away ? Message.icon(config, "stick-bar-apart")
            : goesOn ? Message.icon(config, "stick-bar-going").with("amount", Common.number(rest))
            : rest > 0 ? Message.icon(config, "stick-bar-more").with("amount", Common.number(rest))
            : Message.icon(config, "stick-bar-done-" + (w.removes ? Mode.REMOVE : Mode.SET).key).with("amount", Common.number(w.changed)).with("left", Common.number(payer.left()));
        if (w.item != null) {
            text.block("type", w.item);
        }
        bar(text);
    }

    /** La suite d'une zone plus grande qu'un travail n'en prend : le même clic la finit, tant qu'il a des blocs et de la place. */
    private void goOn() {
        // il appuie de nouveau, ou il n'y a plus rien ici : c'est lui qui décide
        if (cells.length == 0 || held || stick == null || work != null) {
            settleOrForget();
            return;
        }
        ghosts();
        label(true);
        if (plan.item != null && !editor.owns(player, plan.item, Math.min(price, 1))) {
            bar(Message.icon(config, "stick-bar-missing").with("amount", Common.number(price)).block("type", plan.item));
            return;
        }
        launch(plan, world(), cells, plan.block, plan.item, sight::vanishZone);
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
        boolean against = mode == Mode.SET && !a.block.isReplaceable();
        int[] area = editor.area(player, a.block.getWorld());
        Block at = against ? a.block.getRelative(a.face) : a.block;
        if (area != null && (at.getX() < area[0] || at.getZ() < area[1] || at.getX() > area[2] || at.getZ() > area[3])) {
            // d'aussi loin, aucun autre plugin ne le lui dit
            refuse("stick-bar-denied", null);
        } else if (!against && (!editor.removable(a.block) || mode == Mode.REPLACE && Kind.of(a.block).twoPart)) {
            // un coffre plein, un générateur, un bloc interdit : son nom, et si c'est ce qu'il garde qui le retient
            String mark = config.protectedBy(a.block.getWorld(), at.getX(), at.getY(), at.getZ());
            hinted = false;
            bar(Message.icon(config, mark == null && editor.full(a.block) ? "stick-bar-holds" : mode == Mode.REMOVE ? "stick-bar-not-removable" : "stick-bar-not-replaceable")
                .part("type", config.name(Kind.of(a.block).name(), mark)));
            tell(Moment.REFUSED);
        } else if (mode == Mode.REPLACE) {
            // c'est déjà ce bloc
            refuse("stick-bar-nothing-replace", null);
        } else if (alone == null || at.isReplaceable() && !at.canPlace(alone.block())) {
            refuse("stick-bar-no-support", stick.block());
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
        hinted = false;
        stopWatching();
        if (cargo != null) {
            cargo.fitted = null;
        }
        work = new Work(editor.undo(player), player.getWorld(), null, null, false, true, Material.STONE.createBlockData().getSoundGroup(), null, 0, slot, 0);
        first();
    }

    /**
     * Recharge le BuildStick qu'il a en main contre ce prix, s'il est encore celui du fichier. Payé d'abord ; l'objet et l'argent s'enregistrent ensemble,
     * pour qu'un arrêt brutal ne garde pas l'un sans l'autre.
     */
    void refill(RefillMenu.Offer offer) {
        reread();
        StickSettings.Refill refill = config.getSticks().refill;
        Economy money = manager.money();
        if (stick == null || held || work != null || money == null || !refill.on() || StickSettings.Refill.total(refill.unit(player::hasPermission), offer.blocks()) != offer.price()
            || (long) stick.left() + offer.blocks() > StickItems.MOST) {
            return;
        }
        if (!money.has(player, offer.price()) || !money.withdrawPlayer(player, offer.price()).transactionSuccess()) {
            Message.chat(config, "stick-refill-poor").with("missing", Common.number((long) Math.ceil(Math.max(0, offer.price() - money.getBalance(player))))).send(player);
            player.playSound(player, "minecraft:entity.villager.no", 0.6f, 1);
            return;
        }
        player.getInventory().setItem(slot, manager.items().refilled(stick, offer.blocks()));
        reread();
        player.saveData();
        manager.plugin().getLogManager().logRefill(player, offer.blocks(), offer.price(), stick.left());
        Message.chat(config, "stick-refilled").with("amount", Common.number(offer.blocks())).with("price", Common.number((long) offer.price()))
            .with("left", Common.number(stick.left())).send(player);
        player.playSound(player, "minecraft:entity.experience_orb.pickup", 0.35f, 1.2f);
        stopWatching();
        again();
        tell(Moment.READY);
        hint(Bukkit.getCurrentTick());
        if (plan != null && visible) {
            adapt();
        }
    }

    private void undone(Work w) {
        if (visible && curtain == null && plan != null) {
            read(this::settle);
        }
        Result r = w.last;
        if (cargo != null && r.stop() == Stop.NONE) {
            // il n'en reste rien là-bas : la suite de cette copie se défera à part
            cargo.begun = false;
        }
        if (w.changed > 0) {
            // il en reste : ce qu'elle rendrait ne tenait plus chez lui
            boolean room = r.stop() == Stop.ROOM;
            bar(Message.icon(config, room ? "stick-bar-undone-room" : r.stop() == Stop.BLOCKS ? "stick-bar-undone-part" : "stick-bar-undone").with("amount", Common.number(w.changed)));
        } else if (r.stop() == Stop.REFUSED) {
            explain(r.refusal());
        } else {
            refuse(r.stop() == Stop.ROOM ? "stick-bar-full" : r.stop() == Stop.BLOCKS ? "stick-bar-undo-missing" : "stick-bar-undo-nothing", null);
        }
    }

    // ------------------------------------------------------------------ ce qu'il lit et entend

    /** Quoi faire maintenant, sous ses yeux pendant quelques secondes. Ses premiers pas le lui disent au viseur : une seule consigne à la fois. */
    private void hint(int tick) {
        hint(tick, true);
    }

    /** {@code remind} : quand sa zone l'attend plus loin, c'est elle que la barre lui rappelle. */
    private void hint(int tick, boolean remind) {
        if (lesson.speaks() && !held) {
            hinted = false;
            sight.silence();
            return;
        }
        hintUntil = tick + 80;
        String how = canHold ? "hold" : "tap";
        if (cargo != null) {
            // tant qu'il le tient
            hintUntil = Integer.MAX_VALUE;
        }
        String key = stick != null && stick.left() == 0 ? refills() ? "stick-bar-empty" : "stick-bar-empty-merge"
            : cargo != null ? cargo.pinned == null ? "stick-bar-carry" : leftBehind(cargo) ? "stick-bar-pinned-far" : "stick-bar-pinned"
            : held ? pulling ? "stick-bar-pull" : "stick-bar-draw"
            : visible && plan != null ? "stick-bar-wait-" + mode.key
            : remind && leftBehind() ? "stick-bar-far-" + mode.key : "stick-bar-" + mode.key;
        Material block = stick == null ? null : stick.block();
        Message text = Message.icon(config, key).with("zone", config.getText("stick-zone-" + how)).with("end", config.getText("stick-end-" + how)).with("pull", config.getText("stick-pull-" + how));
        if (block != null) {
            text.block("type", block);
        }
        hinted = true;
        sight.hint(text);
    }

    private void bar(Message text) {
        sight.say(text);
    }

    private void refuse(String key, Material block) {
        hinted = false;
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
        sight.sound(name, volume, pitch);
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
        if (chunks != null) {
            chunks.release();
            chunks = null;
        }
        return plan;
    }
}

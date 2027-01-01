package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.User;
import net.kyori.adventure.text.Component;
import net.milkbowl.vault.economy.Economy;
import org.Cry_Legende.sHWorldEditJoueur.api.BuildSticks;
import org.Cry_Legende.sHWorldEditJoueur.api.PlayerBuildStickEvent;
import org.Cry_Legende.sHWorldEditJoueur.api.PlayerBuildStickEvent.Moment;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.Placement.Placed;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.Site.Left;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.Site.Order;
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
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Hanging;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Vehicle;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;

/**
 * Ce que fait un BuildStick dans la main d'un joueur, avec les gestes du mode créatif : le clic droit met un bloc, le clic gauche en enlève un. Bouton tenu, l'un ou
 * l'autre dessine une zone du regard ; le même bouton la fait ensuite, l'autre y renonce. Il montre toujours d'avance ce qu'un clic droit ferait.
 *
 * <p>Une zone dessinée n'est jamais perdue. Tant qu'il ne l'a pas remplie, elle suit son bloc et son geste, et n'importe quel clic est pour elle. Dès qu'il ne peut pas la
 * finir, en dessine une autre, s'éloigne ou range l'outil, elle devient un chantier ({@link Sites}) : elle reste là, et se continue en la visant.
 *
 * <p>Rien ne le fait attendre : un clic agit dans le tick où il arrive. {@link ZoneEditor} lit les zones sur un autre fil et change leurs blocs par
 * tranches ; le reste se passe sur le fil principal ({@link #tick}), où les clics, qui arrivent d'ailleurs, attendent leur tour. Ce qui est montré n'existe
 * que chez ce joueur.
 */
final class StickSession {

    /** Ce que fait un bouton. Le gauche enlève ; le droit fait ce que dit la fenêtre, et finit toutes les zones. */
    enum Mode {
        /** Met son bloc contre la face visée, comme à la main. */
        SET(Action.SET),
        /** Met son bloc à la place de ceux qui y sont. */
        REPLACE(Action.REPLACE),
        REMOVE(Action.REMOVE),
        /** Prend un morceau de l'île dans une sélection, et en pose des copies. */
        COPY(Action.REMOVE),
        /** Le déplace. */
        MOVE(Action.REMOVE);

        final Action action;
        /** Son nom dans messages.yml et buildsticks.yml. */
        final String key = name().toLowerCase(Locale.ROOT);

        Mode(Action action) {
            this.action = action;
        }

        /** Il lui faut un bloc choisi. */
        boolean needsBlock() {
            return this == SET || this == REPLACE;
        }

        /** Sa zone est une sélection : ses blocs se prennent, ils ne changent pas sur place. */
        boolean selects() {
            return this == COPY || this == MOVE;
        }
    }

    /** Tous les combien de ticks on recompte ce qui lui manque pour poser son modèle. */
    private static final int COUNT = 10;
    /** Un jeu qui ne dit pas quand il relâche le bouton redit son clic tant qu'il le tient : il ne pose pas deux modèles en moins de tant de ticks. */
    private static final int ONE_PUT = 10;
    /** Bouton tenu moins longtemps (ticks), c'est un clic, même un peu lent sur une zone qui n'a pas bougé. */
    private static final int CLICK = 4, SLOW_CLICK = 12;
    /** Bouton droit tenu aussi longtemps sur le modèle qu'il tient (ticks), il le règle au bloc près au lieu de le poser. */
    private static final int ADJUST = 6;
    /** Des copies posées l'une après l'autre au même écart : un clic de trop ne s'oublie que pendant tant de ticks. */
    private static final int IN_A_ROW = 5;
    /** Pendant un clic un peu lent, une main qui tremble de moins de 0,6° (cosinus) n'a pas bougé : à vingt blocs, c'est déjà deux rangées. */
    private static final double STEADY = 0.999945;
    /** Il garde le bouton et avance sans tourner la tête : passé tant de blocs, le bord qu'il tient le suit. */
    private static final double STEPS = 0.5;
    /** Un regard qui a tourné de plus de 12° (cosinus) pendant l'appui dessine une zone, même relâchée avant que le serveur ne l'ait vue. */
    private static final double FLICK = 0.978;
    /**
     * Une zone de plus de tant de cases ne se retient pas en entier, et ne se relit pas à chaque pas : elle attend de s'être arrêtée tant de ticks. Un clic la
     * remplit par morceaux de cette taille, l'un après l'autre ({@link #goOn}).
     */
    private static final int LARGE = 16384, STILL = 4;
    /** Une étiquette plus loin ou plus haut que cela (blocs) ne se lit plus : elle vient devant lui. */
    private static final double READABLE = 40, TALL = 12;
    /** Il vient de se vider : pendant tant de ticks, un clic de plus le dit seulement, sans ouvrir de fenêtre au milieu d'une rafale. */
    private static final int EMPTIED = 20;
    /** Au bout de combien de ticks on relit le monde devant un regard immobile, et ce qui l'entoure (son île, ses réglages). */
    private static final int REREAD = 20, RESET = 100;
    /** Tous les combien de ticks un texte de la barre repart, avant que le jeu ne l'efface (il le montre 60 ticks, les 20 derniers en fondu). */
    private static final int HINT = 30;
    /** Tous les combien de ticks on regarde s'il s'est approché ou éloigné de sa zone, et qui d'autre la voit. */
    private static final int BESIDE = 5, OTHERS = 10;
    /** Le bloc qu'il vient de choisir, choisi encore après tant de ticks et avant tant d'autres : la zone qui attendait le prend aussi. */
    private static final int TWICE = 6, TWICE_BEFORE = 100;
    /** Il revient sur son BuildStick le bouton encore enfoncé : son jeu redit un clic dans les tant de ticks, et ce n'en est pas un. */
    private static final int STILL_HELD = 5;
    /** Parti sur une autre case, bouton gauche enfoncé, et revenu en moins de tant de ticks de son jeu : la molette a glissé. */
    private static final int SLIPPED = 40;
    /** Entre deux regards, le premier sur un bloc et l'autre dans le vide, le dernier qui touche un bloc se cherche en tant de fois. */
    private static final int EDGE = 7;
    /** Demandes qui attendent au plus, et combien passent par tick : un jeu modifié peut en envoyer des centaines. */
    private static final int WAITING = 16, PER_TICK = 4;
    /** Cases changées à la fois quand elles changent une par une : moins de deux dixièmes de milliseconde. */
    private static final int SLICE = 128;
    /** D'aussi loin qu'on touche un bloc sans BuildStick, créatif compris. */
    private static final double TOUCH = 5.2;
    /** Deux coups de bras si proches sont le même clic (ns). */
    private static final long SAME_CLICK = 130_000_000L;

    /**
     * Ce qu'il vise.
     *
     * @param planned le bloc à venir d'un de ses chantiers, null : celui qui est là
     */
    record Aim(Block block, BlockFace face, Vector point, BlockData planned) {

        Aim(Block block, BlockFace face, Vector point) {
            this(block, face, point, null);
        }

        BlockData data() {
            return planned == null ? block.getBlockData() : planned;
        }

        /** La case devant cette face. */
        Block front() {
            return block.getRelative(face);
        }

        /** Un bloc s'y mettrait à sa place : de l'herbe, de l'eau. */
        boolean open() {
            return planned == null && block.isReplaceable();
        }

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
    private final Sites sites;
    /** Sa zone est montrée. */
    private boolean visible;
    /** Ce que ses clics demandent, dans l'ordre, et dans quelle case était alors son BuildStick : il a pu changer d'objet juste après, son clic compte. */
    private final Deque<Request> requests = new LinkedBlockingDeque<>(WAITING);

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
    /** Son dernier clic sur un bloc de près, sur un bloc de loin, sur une créature, le dernier bloc frappé, et son dernier clic droit (ns). Pour le seul fil réseau. */
    long closeAt = swungAt, farAt = swungAt, touchedAt = swungAt, dugAt = swungAt, usedAt = swungAt;

    /** Son bouton gauche. Fil réseau, sauf {@link LeftButton#again}. */
    final LeftButton button = new LeftButton();
    /** Il a changé de case le bouton droit enfoncé. */
    private volatile boolean cut;
    /** Les ticks de son jeu, et celui de son dernier clic droit de près, que le serveur annonce un peu plus tard. */
    volatile int clock;
    private volatile int nearAt = -1000;
    /** Celui de son dernier coup de bras, quel que soit l'objet, celui où il a changé de case, et la dernière fois qu'il l'a fait bouton gauche enfoncé. Pour le seul fil réseau. */
    int beatAt = -10, handAt = -10, heldOutAt = -1000;

    /** Ce que fait son clic droit. */
    private volatile Mode base = Mode.SET;
    /** Les blocs qu'il s'apprête à prendre, deux coins à la suite, tant qu'ils attendent son clic ; null sinon. */
    private volatile int[] chosen;
    /** Celui qu'il a en main, null : aucun. Relu quand sa main change, et de temps en temps. */
    private volatile StickItems.Stick stick;
    private volatile boolean dirty = true;
    /** Son inventaire a changé : la barre dit peut-être encore qu'il n'a pas un de ces blocs. */
    private volatile boolean pockets;
    private int slot = -1;
    private boolean out, allowed;
    /** Rien ne l'empêche de se servir d'un BuildStick : ni son mode de jeu, ni ses droits. */
    private volatile boolean able;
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
    /** Le dernier enfoncé est le gauche, et ce qu'il fait. */
    private boolean byLeft;
    private Mode gesture = Mode.SET;
    /**
     * Bouton gauche enfoncé, son regard est passé dans le vide : son jeu ne dit plus rien, pas même qu'il le relâche. La zone l'attend là où il l'a laissée. {@code back} : depuis
     * combien de ticks il vise de nouveau un bloc sans que son jeu dise qu'il le tient.
     */
    private boolean lost;
    private int back;
    /** Il vient de dresser ou de coucher la zone qu'il dessine, et ce que la barre en dit. */
    private boolean flipped, upright;
    /** À quel tick il a repris son BuildStick en main. */
    private int outAt;
    /** Une zone attend, et il a cliqué ailleurs : relâché, c'est pour elle ; maintenu, il en dessine une autre. */
    private boolean waits;
    /** Le chantier qu'il visait en cliquant : relâché, c'est pour lui ; maintenu, il dessine une zone. */
    private Site aimed;
    /** Celle qui attendait encore quand il s'est mis à en dessiner une autre : si c'est la même, mieux placée, elle s'en va. Et s'il n'y avait plus de place pour la garder. */
    private Site replaced;
    private boolean dropped;
    /** À quel tick la zone qu'il n'avait pas encore remplie en rangeant l'outil l'attend de nouveau, 0 : aucune. Faire défiler la barre ne la remue pas. */
    private int reopenAt;
    private int pressedAt;
    /** Le même instant, en ticks de son jeu : une ligne qui hoquette n'y allonge pas un clic. */
    private int downAt;
    private double[] pressedLook, pressedEye;
    /** Son bouton droit, d'après ses clics : à quel tick le dernier est arrivé, et où il regardait. */
    private final RightButton right = new RightButton();
    private int heardAt;
    private Location heard;

    /**
     * Un clic droit.
     *
     * @param aim  le bloc visé, null : le vide
     * @param eyes ses yeux, tournés vers là
     * @param at   le tick de son jeu
     */
    private record Click(Aim aim, Location eyes, boolean denied, int at) {
    }

    /** Ses clics depuis que ce bouton est enfoncé devant un bloc qui répond, tant que chacun est peut-être pour son bloc ({@link #rise}). */
    private final List<Click> clicks = new ArrayList<>();
    /** Ce qu'il tient de sa zone. */
    private Grip grip;
    /** La zone qu'il dessine, null : il n'y a rien d'où partir. */
    private WorkZone trace;
    /** Ce que dit son étiquette de plus que ses mesures : ce qui l'arrête, ou ce qu'il doit viser. */
    private String told;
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
    /** Il y a du verre, de la glace ou de l'eau dans la zone. */
    private boolean clear;
    /** Ce qui s'en ira sans rien lui rendre. */
    private Map<Material, Integer> wasted = Map.of();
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
        /** Sa zone, null pour un simple clic, un chantier ou pour défaire ; et le chantier. */
        final Plan zone;
        Site site;
        Mode mode = Mode.SET;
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
    /** Une zone finie : elle se retire une fois les vrais blocs arrivés chez lui. */
    private record Curtain(WorkZone zone, Look look, int at) {
    }

    private Curtain curtain;
    /** Un texte lui dit quoi faire maintenant, jusqu'à {@code hintUntil} ; {@code bare} : il dit aussi qu'il n'a plus de ce bloc ; {@code onSite} : que ses clics sont pour un chantier. */
    private boolean hinted, bare, onSite;
    private int hintUntil, explainedAt = -1000, changedAt = -1000, clickedAt = -1000, blindUntil, emptiedUntil = -1000;
    /** Quand il a choisi un autre bloc que celui de la zone qui l'attendait. */
    private int choseAt = -1000;
    /** Quand sa fenêtre s'est ouverte, et au bout de combien de ticks elle peut s'ouvrir de nouveau. */
    private int openedAt = -1000;
    private static final int REOPEN = 4;
    /** L'élan de ses clics, et si le bouton enfoncé n'en est que la suite. */
    private final Momentum momentum = new Momentum();
    private boolean burst;
    /** Ce qu'on a dit la dernière fois aux autres plugins de ce qu'il fait. */
    private BuildSticks.Work announced;
    /** Ce que la dernière fois a coûté au BuildStick, et qu'il n'a pas retrouvé : la défaire ne lui rend jamais plus. */
    private int charged;
    /** Ce que son dernier clic a commencé, une {@link Plan zone} ou un {@link Site chantier} : la suite s'y ajoute, et tout se défait d'un coup. */
    private Object begun;
    /** Les morceaux de monde où il travaille de loin. */
    private FarChunks.Hold chunks;

    /** Des chantiers qui se continuent l'un après l'autre, sans qu'il y aille. */
    private static final class Tour {
        final Deque<Site> next;
        final boolean several;
        /** Celui où l'on en est, s'il se charge ou se lit encore, et depuis quand. */
        Site at;
        boolean waits;
        int since;
        /** Blocs changés, et chantiers finis. */
        int changed, finished;

        Tour(List<Site> all) {
            next = new ArrayDeque<>(all);
            several = all.size() > 1;
        }
    }

    private Tour tour;
    /** Un chantier qui ne se charge pas ou ne se lit pas en tant de ticks laisse sa place au suivant. */
    private static final int PATIENCE = 200;
    /** Ce que sa sélection contient, quand il copie ou déplace. */
    private Copier.Taken taken;
    /** Le modèle qu'il tient, null : aucun. Sa sélection, cachée, l'attend s'il le lâche. */
    private Cargo cargo;
    private int putAt = -1000;
    /** Ses touches de déplacement, et lui qui reste sur place pendant qu'elles bougent ce qu'il tient. */
    private final Steps steps = new Steps();
    private final Freeze freeze;
    /** Il règle au bloc près, à ses touches, le modèle ou le côté de zone qu'il tient. {@code quarter} : l'axe qu'« avancer » suit alors ; {@code limited} : il est au bout de sa portée. */
    private boolean precise, limited;
    private int quarter;
    private final boolean bedrock;

    StickSession(StickManager manager, Player player, Plan kept) {
        this.manager = manager;
        this.config = manager.config();
        this.editor = manager.editor();
        this.player = player;
        user = PacketEvents.getAPI().getPlayerManager().getUser(player);
        // un compte Bedrock lié à un compte Java porte l'identité du second : seule la marque de son jeu le trahit
        bedrock = player.getUniqueId().getMostSignificantBits() == 0 || "Geyser".equalsIgnoreCase(player.getClientBrandName());
        canHold = user != null && !bedrock && user.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21_2);
        if (kept != null && (!kept.mode.selects() || manager.advanced(player))) {
            plan = kept;
            base = sweeps(kept.mode) ? Mode.SET : kept.mode;
        }
        phase = player.getEntityId() & 0xFFFF;
        freeze = new Freeze(player, user);
        sight = new StickSight(manager, player, user);
        lesson = new Lesson(manager, player, sight, canHold, this::opens);
        sites = new Sites(manager, this, sight, bedrock);
        hand = player.getInventory().getHeldItemSlot();
    }

    // ------------------------------------------------------------------ ce que demandent ses clics (de n'importe quel fil)

    /** Il change de case. */
    void hand(int slot) {
        if (slot != hand) {
            handAt = clock;
            if (button.down(System.nanoTime())) {
                heldOutAt = clock;
            }
            // ce qu'il tenait enfoncé n'est plus pour l'objet qu'il prend
            cut |= using;
            using = false;
            button.clear();
        }
        hand = slot;
        dirty = true;
    }

    /** La case qu'il a en main, telle que son jeu vient de la dire. */
    int hand() {
        return hand;
    }

    /** Son jeu dit quand il relâche un bouton : chacun des deux a son geste. */
    boolean canHold() {
        return canHold;
    }

    /** Il a un BuildStick en main, maintenant : le serveur ne le sait qu'au tick suivant. */
    boolean holds() {
        return (carries >> hand & 1) != 0;
    }

    /** Celui qu'il a en main lui répond. */
    boolean able() {
        return able;
    }

    /** Son jeu dit où il est et où il regarde. NaN : comme avant. */
    void moved(double x, double y, double z, float yaw, float pitch) {
        sight.moved(x, y, z, yaw, pitch);
    }

    /** Ses touches de déplacement enfoncées, un bit chacune ({@link Steps}). */
    void keys(int down) {
        steps.keys(down, clock);
    }

    StickSight sight() {
        return sight;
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

    /** De près, le clic droit passe par le serveur, qui l'annonce ensuite ({@link #press(int, Block, BlockFace, Vector, boolean, BooleanSupplier)}). */
    void near() {
        releasesBefore = releases;
        nearAt = clock;
    }

    private static int[] box(WorkZone zone) {
        return new int[] {zone.min[0], zone.min[1], zone.min[2], zone.max[0], zone.max[1], zone.max[2]};
    }

    /** Ce bloc fait partie de ce qu'il va prendre : son clic le prend, même si c'est une porte. De n'importe quel fil. */
    boolean chose(Block b) {
        int[] c = chosen;
        return c != null && b.getX() >= c[0] && b.getY() >= c[1] && b.getZ() >= c[2] && b.getX() <= c[3] && b.getY() <= c[4] && b.getZ() <= c[5];
    }

    /**
     * Le clic droit sur un bloc, avec le BuildStick de cette case.
     *
     * @param denied un autre plugin garde ce bloc, hors de son île ou protégé
     * @param taken  dira si le plugin de ce bloc a pris ce clic pour lui
     */
    void press(int slot, Block block, BlockFace face, Vector point, boolean denied, BooleanSupplier taken) {
        Aim a = new Aim(block, face, point);
        boolean close = !far(point);
        int at = close ? nearAt : clock;
        request(slot, () -> {
            // on ne clique pas un bloc avec une fenêtre devant soi : c'est ce clic qui vient de l'ouvrir
            if (taken.getAsBoolean() || player.getOpenInventory().getTopInventory().getType() != InventoryType.CRAFTING) {
                return;
            }
            press(a, null, false, denied, at);
            // il a déjà relâché le bouton pendant que le serveur annonçait ce clic
            if (close && held && !byLeft && canHold && !using && releases != releasesBefore) {
                rise(sight.eyes(), clock);
            }
        });
    }

    /** Une fenêtre s'ouvre : son jeu lâche ses boutons, et ne le dit pas toujours. Ce qu'il dessinait l'attend, un simple clic n'était pas pour l'outil. */
    void interrupted() {
        request(hand, () -> {
            if (gripped()) {
                letCargo(precise, false);
            } else if (held) {
                burst |= !drawing && !moved;
                letGo(null);
            }
        });
    }

    /** Le clic droit dans le vide, en regardant par là. */
    void pressAir(float yaw, float pitch) {
        int at = clock;
        request(hand, () -> {
            Location now = sight.eyes();
            now.setYaw(yaw);
            now.setPitch(pitch);
            press(beyond(now), now, false, false, at);
        });
    }

    /** Ce qu'il vise quand son jeu parle du vide : un vieux jeu et Bedrock ne savent pas que le BuildStick porte plus loin que la main. Null : vraiment rien. */
    private Aim beyond(Location eyes) {
        return canHold ? null : StickSight.aim(player.getWorld(), eyes, config.getSticks().reach);
    }

    /** « Je creuse » : son bouton gauche s'enfonce, ou change de bloc. */
    void digs(Block block, BlockFace face) {
        // il revient sur son BuildStick sans l'avoir relâché : ce n'est pas un clic. L'autre objet ne porte pas toujours jusqu'à un bloc, et son jeu n'en dit alors rien
        boolean still = clock - handAt <= STILL_HELD && (clock - beatAt <= 1 || clock - heldOutAt <= SLIPPED);
        int at = clock;
        if (button.start(System.nanoTime()) && !still) {
            request(hand, () -> dig(block, face, at));
        }
    }

    /** Le bouton gauche s'enfonce sur ce bloc, par cette face. Son jeu ne dit pas à quel endroit : là où il regarde, sinon au milieu. */
    private void dig(Block block, BlockFace face, int at) {
        Location eyes = sight.eyes();
        RayTraceResult r = block.getWorld() == eyes.getWorld() ? block.rayTrace(eyes, eyes.getDirection(), config.getSticks().reach + 4, FluidCollisionMode.NEVER) : null;
        boolean seen = r != null && r.getHitBlockFace() == face;
        press(new Aim(block, face, seen ? r.getHitPosition()
            : new Vector(block.getX() + 0.5 + face.getModX() * 0.5, block.getY() + 0.5 + face.getModY() * 0.5, block.getZ() + 0.5 + face.getModZ() * 0.5)), seen ? null : eyes, true, false, at);
    }

    /** Le clic gauche d'un jeu qui ne dit pas quand il relâche le bouton, sur ce bloc ; null : dans le vide. Pendant qu'il dessine, il dresse sa zone ou la couche. */
    void tap(Block block, BlockFace face) {
        request(hand, () -> {
            if (held) {
                turnOver();
            } else if (block != null) {
                dig(block, face, clock);
            } else {
                Location eyes = sight.eyes();
                Aim a = beyond(eyes);
                // à portée de main, son jeu aurait nommé ce bloc : ce n'est que son bras qui bouge encore
                boolean near = a != null && a.point.distance(eyes.toVector()) < StickItems.HAND - 0.25;
                press(near ? null : a, eyes, true, false, clock);
            }
        });
    }

    /** Son bras bouge sans que le bouton gauche ne tienne de bloc. */
    void swing() {
        request(hand, () -> {
            Location eyes = sight.eyes();
            if (held && byLeft && lost) {
                if (sees(eyes)) {
                    // il tenait toujours le bouton : son regard est revenu sur le bloc qu'il avait quitté, et son jeu ne le redit pas
                    button.again(System.nanoTime());
                    found();
                    return;
                }
                letGo(null);
            }
            press(null, eyes, true, false, clock);
        });
    }

    /** Son jeu finit un de ses ticks. */
    void ticked() {
        Location eyes = sight.ticked();
        // le tick qui vient de finir
        int at = clock - 1;
        if (button.tick(eyes)) {
            request(hand, () -> lifted(eyes, at));
        }
    }

    void hold() {
        using = canHold;
    }

    void release() {
        if (!canHold) {
            return;
        }
        using = cut = false;
        releases++;
        int at = clock;
        request(hand, () -> {
            if (held && !byLeft) {
                rise(sight.eyes(), at);
            }
        });
    }

    /** Le clic gauche d'un jeu qui ne dit pas quand il relâche le bouton : il le redit à chaque bloc qu'il croise, et seul le premier compte. */
    boolean newLeftClick() {
        long last = swungAt;
        swung();
        return swungAt - last >= SAME_CLICK;
    }

    /** Son bras bouge : son jeu le redit à chaque tick tant que le bouton gauche est tenu. */
    void swung() {
        swungAt = System.nanoTime();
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

    /** Son inventaire a changé. Tout fil. */
    void pockets() {
        pockets = true;
        sites.pockets();
    }

    /** Ce que fait son clic droit. */
    Mode mode() {
        return base;
    }

    /** Le bouton gauche en dessine aussi les zones, quoi que fasse le droit : pour enlever, si son jeu dit quand il le relâche. */
    private boolean sweeps(Mode m) {
        return canHold && m == Mode.REMOVE;
    }

    /** La touche F : sa fenêtre ; pendant qu'il dessine, un mur au lieu d'un sol ; pendant qu'il règle un modèle, un quart de tour. */
    void key() {
        if (gripped()) {
            adjust();
            turn();
        } else if (held) {
            turnOver();
        } else {
            menu(false);
        }
    }

    /** Ouvre sa fenêtre, une seule fois s'il tape sur la touche. {@code clicked} : il cliquait, il clique peut-être encore. */
    private void menu(boolean clicked) {
        int tick = Bukkit.getCurrentTick();
        if (tick - openedAt >= REOPEN) {
            openedAt = tick;
            StickMenu.open(manager, player, this, clicked);
        }
    }

    StickItems.Stick stick() {
        return stick;
    }

    Sites sites() {
        return sites;
    }

    /** Comment il ouvre la fenêtre, avec sa propre touche. Un joueur Bedrock n'en a pas pour ça. */
    Component opens() {
        return bedrock ? Message.icon(config, "stick-open-bedrock").text() : keyText();
    }

    /** Ses quatre touches pour marcher, telles qu'il les a réglées : « ZQSD ». */
    private static final Component WALK = Component.textOfChildren(Component.keybind("key.forward"), Component.keybind("key.left"), Component.keybind("key.back"), Component.keybind("key.right"));

    private Component keyText() {
        return Message.icon(config, "stick-open").part("key", Component.keybind("key.swapOffhand")).text();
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
            rise(byLeft ? null : sight.eyes(), clock);
        }
        readHand(tick);
        if (wiped) {
            wiped = false;
            sites.wiped();
            hideZone();
            if (gripped()) {
                letCargo(false, false);
            }
            hideCargo();
            if (cargo != null) {
                // il est peut-être ailleurs
                cargo.free();
            }
            stopWatching();
            again();
            // le temps que son jeu ait de nouveau le monde autour de lui
            blindUntil = tick + 20;
        }
        if (curtain != null) {
            close(tick);
        }
        if (chunks != null && work == null && whenRead == null && tour == null && !chunks.loading()) {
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
            if (reopenAt != 0 && tick >= reopenAt) {
                reopen();
            }
            if (base.selects() && !held && work == null && (tick + phase) % RESET == 0 && !manager.advanced(player)) {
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
            chosen = visible && plan != null && plan.mode.selects() && work == null && cargo == null ? box(plan.zone) : null;
            if (visible && plan != null && (tick + phase) % OTHERS == 0) {
                sight.others(manager.onlookers(player, plan.zone));
            }
            if (cargo != null && cargo.shown && cargo.fitted != null && (tick + phase) % OTHERS == 0) {
                Carried shown = carried(cargo);
                int[] corner = cargo.fitted;
                sight.others(manager.onlookers(player, eyes -> shown.distance(corner, eyes)));
            }
            boolean again = tick % HINT == 0;
            if (hinted && cargo != null && onSite != sight.aiming()) {
                // devant un chantier, le modèle qu'il tient se cache et ses clics changent de sens
                hint(tick);
            }
            if (hinted && (again || pockets)) {
                pockets = false;
                if (tick > hintUntil) {
                    hinted = false;
                } else if (bare != bare()) {
                    // il vient de prendre des blocs, ou de poser le dernier
                    hint(tick);
                } else if (again) {
                    sight.hintAgain();
                }
            }
            if (stick == null || stick.left() == 0) {
                lesson.stop();
            } else {
                // l'étiquette d'un chantier visé dit déjà ce que fait son clic
                lesson.tick(tick, held || work != null || sight.aiming(), waiting());
            }
            if (stick != null && PlayerBuildStickEvent.hasListeners() && doing() != announced) {
                tell(Moment.READY);
            }
        }
        if (tour != null) {
            tour(tick);
        }
        if (!held || !precise) {
            // quoi qu'il se soit passé, personne ne reste sur place
            freeze.release();
        }
        sites.tick(tick, stick != null, held);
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
                reopen();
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
        Mode m = visible && plan != null ? plan.mode : base;
        Material block = works ? stick.block() : null;
        boolean removes = works && m == Mode.REMOVE, replaces = works && m == Mode.REPLACE;
        // demandé à chaque tick : tant que rien ne change, c'est le même
        BuildSticks.Work last = announced;
        return last != null && last.block() == block && last.removes() == removes && last.replaces() == replaces ? last : new BuildSticks.Work(block, removes, replaces);
    }

    private PlayerBuildStickEvent tell(Moment moment, int amount) {
        // il a déjà autre chose en main : son geste n'est plus celui d'un BuildStick
        if (!PlayerBuildStickEvent.hasListeners() || player.getInventory().getHeldItemSlot() != slot) {
            return null;
        }
        BuildSticks.Work does = doing();
        if (moment == Moment.READY) {
            announced = does;
        }
        PlayerBuildStickEvent event = new PlayerBuildStickEvent(player, moment, does, amount);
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
        boolean plays = !player.isDead() && g != GameMode.SPECTATOR && g != GameMode.ADVENTURE;
        StickItems.Stick read = plays ? manager.items().read(player.getInventory().getItemInMainHand()) : null;
        if (read != null && tick >= allowedUntil) {
            allowed = player.hasPermission(StickManager.PERMISSION);
            allowedUntil = tick + 100;
        }
        able = plays && allowed;
        stick = read != null && allowed ? read : null;
    }

    /** Une zone finie se retire vers son dernier coin. */
    private void close(int tick) {
        if (tick == curtain.at) {
            sight.closeZone(curtain.zone.last(), curtain.look, 3, player.getEyeLocation());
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
        outAt = tick;
        reopenAt = sites.draft() == null ? 0 : tick + 3;
        sight.here();
        tell(Moment.READY);
        learn();
        hint(tick);
    }

    /** Ses premiers pas commencent, continuent, ou lui rappellent qu'il lui faut un bloc. */
    private void learn() {
        if (base.selects()) {
            // elle n'apprend que les gestes simples
            lesson.stop();
        } else if (stick.left() > 0) {
            Site draft = sites.draft();
            lesson.start(lacksBlock(), plan != null && besideZone() ? plan.mode : draft != null ? draft.order.mode() : null);
        }
    }

    /** Il a de quoi travailler, mais aucun bloc choisi. */
    boolean lacksBlock() {
        return stick != null && stick.left() > 0 && !chosen(base);
    }

    /** Il a autre chose en main : seuls ses chantiers se voient encore, et sa zone en est un. */
    private void putAway() {
        if (!out) {
            return;
        }
        out = false;
        using = false;
        reopenAt = 0;
        tour = null;
        if (gripped()) {
            letCargo(precise, false);
        }
        if (held) {
            held = drawing = pulling = lost = false;
            unprecise();
            letDown();
        }
        if (plan != null && !plan.mode.selects() && curtain == null) {
            keep(true);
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

    /** Il l'a repris : la zone qu'il n'avait pas encore remplie l'attend de nouveau, telle qu'il l'a laissée. Avec un autre bloc en main, elle reste un chantier. */
    private void reopen() {
        if (reopenAt == 0) {
            return;
        }
        reopenAt = 0;
        Site s = sites.draft();
        if (s == null) {
            return;
        }
        Plan p = s.draft;
        s.draft = null;
        if (plan != null || cargo != null || held || work != null || !s.shown || p.mode != base && !sweeps(p.mode) || p.mode.needsBlock() && p.item != stick.block()) {
            return;
        }
        Left left = s.left();
        reopen(s, p);
        if (left == null) {
            read(this::settle);
            return;
        }
        cells = left.cells();
        over = left.over();
        total = left.total();
        price = left.price();
        apart = left.apart();
        settle();
    }

    /** Ce chantier redevient la zone qui attend son clic. */
    private void reopen(Site s, Plan p) {
        sites.remove(s);
        plan = p;
        if (begun == s) {
            begun = p;
        }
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
        boolean near = besideZone();
        if (!near && !plan.mode.selects() && keep(false) != null) {
            // d'ici, ses clics ne la touchent plus
            hint(tick);
            return;
        }
        // sans bloc choisi, elle attend qu'il en choisisse un
        if ((chosen(plan.mode) && near) == visible) {
            return;
        }
        if (visible) {
            hideZone();
            hint(tick);
        } else if (whenRead != null && tick - readingSince < 2 * REREAD) {
            // elle est en train de se lire
            return;
        } else if (plan.mode != base && !sweeps(plan.mode) || plan.mode.needsBlock() && plan.item != stick.block()) {
            adapt(sweeps(plan.mode) ? plan.mode : base);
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

    /**
     * Sa zone devient un chantier : elle reste là, et il peut en commencer une autre. Null : il en a déjà autant que permis, elle reste comme elle est.
     *
     * @param back il ne l'a pas encore remplie : en reprenant l'outil, il la retrouvera telle quelle
     */
    private Site keep(boolean back) {
        Site s = sites.add(Order.of(plan), known() ? Left.of(plan.item, cells, over, total, price, apart, 0) : null, back ? plan : null);
        if (s != null) {
            if (continues(plan)) {
                begun = s;
            }
            plan = null;
            hideZone();
        }
        return s;
    }

    /** Cette zone est celle que son dernier clic a commencé à remplir. */
    private boolean continues(Plan zone) {
        return begun instanceof Plan p && zone.same(p);
    }

    /** Ce chantier aussi, ou il les continue tous d'un coup : ils se défont ensemble. */
    private boolean continues(Site site) {
        return begun == site || tour != null && tour.changed > 0;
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
                clear = found.clear();
                wasted = Map.of();
            }));
            return;
        }
        editor.scan(player, p.mode.action, world(), p.zone.first(), p.zone.last(), p.block, LARGE, found -> found(p, n, () -> {
            cells = found.cells();
            over = found.over();
            total = found.total();
            price = found.price();
            apart = found.apart();
            clear = found.clear();
            wasted = found.lost();
        }));
    }

    /** Les couleurs de la zone : sans voile s'il effaçait des blocs, ceux qui y sont ou ceux qui y viendront. */
    private Look colours() {
        StickSettings.Colours of = config.getSticks().colours.get(plan.mode);
        return clear || plan.block != null && Kind.of(plan.block).clear ? of.site() : of.zone();
    }

    /** La zone, à sa taille, dans ses couleurs : elle y glisse en tant de ticks. */
    private void show(int ticks) {
        visible = true;
        sight.zone(plan.zone, colours(), ticks, player.getEyeLocation());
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
            Look before = colours();
            keep.run();
            if (visible && colours() != before) {
                show(2);
            }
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
        if (cells.length == 0 && !apart && !(plan.mode.selects() && total > 0)) {
            forget();
        } else {
            settle();
        }
    }

    /** Elle vient d'être lue, et un clic n'a pas pu la finir : ce qu'il en reste devient un chantier. */
    private void leave() {
        if (cells.length == 0 && !apart) {
            forget();
            return;
        }
        if (keep(false) == null) {
            settle();
        }
    }

    /** La montrer telle quelle, même s'il n'y a rien à y faire pour l'instant. */
    private void settle() {
        if (!besideZone()) {
            hideZone();
            return;
        }
        boolean back = !visible;
        show(0);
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
        if (!ready(waiting() ? plan.mode : base)) {
            if (watching) {
                stopWatching();
            }
            return;
        }
        if (stale || !watching || tick >= resetAt) {
            stale = false;
            watching = true;
            resetAt = tick + RESET;
            shownIn = new StickSight.Scene(player.getWorld(), base, stick.block(), waiting() ? plan.zone.frozen() : null, editor.area(player, player.getWorld()), config.getSticks().reach);
            sight.show(shownIn);
        } else if ((tick + phase) % REREAD == 0) {
            sight.refresh();
        }
        // un coffre, un panneau : lui seul sait s'il est vide
        Aim unsure = sight.unsure(shownIn);
        Step sure = unsure == null ? null : plan(unsure, base);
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

    /** Son bloc est choisi, ou il ne lui en faut pas pour faire cela. */
    private boolean chosen(Mode m) {
        return !m.needsBlock() || stick.block() != null;
    }

    /** Il a de quoi le faire. */
    private boolean ready(Mode m) {
        return stick.left() > 0 && chosen(m);
    }

    /** Ce qu'un clic ferait là ; null : rien. */
    private Step plan(Aim a, Mode m) {
        Step s = step(editor, manager.shapes(), config.getSticks(), player, a, m, stick.block());
        return s != null && editor.changes(player, m.action, s.cell.in(a.block.getWorld()), s.block) ? s : null;
    }

    /** Ce qu'un clic demanderait là, sans regarder s'il est permis. Null : ce bloc ne se pose pas là. Tout fil. */
    static Step step(ZoneEditor editor, BlockShapes shapes, StickSettings settings, Player player, Aim a, Mode mode, Material chosen) {
        Block b = a.block, at = b;
        if (!mode.needsBlock()) {
            return new Step(a, Cell.of(b), true, null, null, 0, settings.colours.get(mode).glass());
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
    private boolean lies(Aim a) {
        return a.face.getModY() == 0 && (!around.passes(a.front().getRelative(BlockFace.DOWN)) || around.passes(a.block.getRelative(BlockFace.DOWN)));
    }

    /** Le bloc que cette zone met partout, pour la forme qu'elle a maintenant. Null : elle n'en met pas. {@code alone} et {@code side} : voir {@link Plan}. */
    private BlockData filling(WorkZone zone, Aim from, Placed alone, BlockFace side, Mode mode) {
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

    // ------------------------------------------------------------------ les deux boutons

    /**
     * Un bouton s'enfonce. Ce qu'il vise passe d'abord : sa zone, un chantier ; puis le modèle qu'il tient, la zone qui attend ailleurs, et enfin le bloc.
     *
     * @param a      le bloc visé, null : le vide
     * @param now    ses yeux à cet instant, null : tels que son jeu vient de les dire, tournés vers ce bloc
     * @param left   c'est le gauche
     * @param denied un autre plugin garde ce bloc
     * @param at     le tick de son jeu où il a cliqué
     */
    private void press(Aim a, Location now, boolean left, boolean denied, int at) {
        int tick = Bukkit.getCurrentTick();
        boolean deaf = canHold && !left && a != null && !player.isSneaking() && StickManager.answers(a.block);
        if (!canHold) {
            // un vieux jeu dit parfois deux fois le même clic, et pas toujours sur le même bloc
            if (tick - clickedAt < 2) {
                return;
            }
            clickedAt = tick;
        }
        RightButton.Heard said = held && canHold && !left && !byLeft ? right.hears(at, deaf) : RightButton.Heard.KNOWN;
        if (held && (left != byLeft || said == RightButton.Heard.OTHER)) {
            // son jeu ne tient jamais les deux à la fois, et devant un bloc qui répond il ne dit pas qu'il relâche : c'était fait
            rise(null, at);
            if (work != null) {
                // ce que le clic d'avant a commencé se finit d'abord
                Location seen = now;
                requests.offerFirst(new Request(slot, () -> press(a, seen, left, denied, at)));
                return;
            }
        }
        if (held) {
            if (said == RightButton.Heard.AGAIN) {
                heardAt = tick;
                heard = a == null ? now : towards(sight.eyes(), a.point);
                if (!clicks.isEmpty()) {
                    clicks.add(new Click(a, heard, denied, at));
                }
            }
            if (!canHold) {
                letGo(sight.eyes());
            } else if (lost) {
                found();
            }
            // le serveur croit parfois à un second clic, sur ce que son propre regard lui dit : le premier est le bon
            return;
        }
        clicks.clear();
        if (!left) {
            right.press(at, deaf);
        }
        if (!left && cut) {
            cut = false;
            if (tick - outAt <= STILL_HELD) {
                return;
            }
        }
        Location eyes = now == null ? sight.eyes() : now;
        if (now == null) {
            // vers ce qu'il a cliqué, au plus juste
            now = towards(eyes, a.point);
        }
        pressedLook = WorkZone.look(now);
        pressedEye = WorkZone.eye(now);
        // il clique plus vite que ce qu'il a fini ne se referme : un bloc de plus, là, serait de trop. Maintenu, il en dessine quand même une autre
        burst = momentum.takes(tick, left, pressedLook);
        grip = zoneGrip(now, a);
        // le modèle qu'il a calé quelque part se pose d'où qu'il regarde
        aimed = grip != null || cargo != null && cargo.pinned() ? null : sites.at(now, a);
        onZone = grip != null;
        waits = !onZone && aimed == null && waiting();
        if (left && aimed == null && (cargo != null || base.selects())) {
            byLeft = true;
            if (!burst) {
                aside();
            }
            return;
        }
        Mode does = left ? Mode.REMOVE : base;
        Fate fate = aimed == null ? null : fate(aimed, left);
        // le gauche y renonce toujours, même les mains vides
        boolean ends = aimed != null ? fate == Fate.ERASE : (onZone || waits) && left;
        if (!ends && (stick.left() == 0 || aimed == null && !chosen(onZone || waits ? plan.mode : does))) {
            aimed = null;
            if (!burst) {
                missing(tick, left);
            }
            return;
        }
        if (cargo != null && aimed == null) {
            byLeft = false;
            pressCargo(now, tick, at);
            return;
        }
        byLeft = left;
        gesture = does;
        boolean other = onZone || waits || aimed != null;
        if (denied && !other) {
            if (!burst) {
                refuse("stick-bar-denied", null);
            }
            return;
        }
        if (!onZone) {
            trace = null;
            pressed = null;
            step = null;
        }
        // ce clic est pour autre chose que ce bloc : il ne dessine que s'il a de quoi, et sans rien en dire
        if (!onZone && !denied && cargo == null && ready(does) && (!other || !does.needsBlock() || editor.placeable(stick.block()))) {
            double reach = config.getSticks().reach;
            around = new Surroundings(player.getWorld(), does == Mode.SET ? sites.planned() : List.of());
            Aim start = a != null ? a : left ? null : around.brink(now, reach), hit = a;
            if (aimed != null && does == Mode.SET) {
                // il bâtit sur ce qu'il a prévu, comme si c'était déjà là
                Aim planned = around.planned(now, reach);
                if (planned != null && !manager.shapes().leans(stick.block(), planned.block)) {
                    start = planned;
                    hit = null;
                }
            }
            if (start == null && !other) {
                if (left || burst) {
                    tell(Moment.STOP);
                    if (!burst) {
                        // il s'attendait peut-être à changer de geste : la barre redit ce que font ses clics
                        hint(tick);
                    }
                } else {
                    refuse("stick-bar-void", null);
                }
                return;
            }
            if (start != null && !begin(hit, start, now, other) && !other) {
                return;
            }
        }
        held = true;
        lost = flipped = upright = false;
        back = 0;
        watching = false;
        sight.hold();
        drawing = pulling = moved = false;
        pressedAt = heardAt = tick;
        downAt = at;
        if (deaf && !other) {
            clicks.add(new Click(a, now, denied, at));
        }
        if (aimed != null) {
            Left rest = aimed.left();
            if (fate == Fate.GO && rest != null && rest.cells().length > 0 && !aimed.order.copies()) {
                prepare(aimed.order.mode(), player.getWorld(), rest.cells(), aimed.order.block(), continues(aimed));
            }
        } else if (!ends && (onZone || waits) && known() && cells.length > 0 && !plan.mode.selects()) {
            prepare(plan.mode, world(), cells, plan.block, continues(plan));
        }
        tell(Moment.DRAW);
        if (!canHold) {
            // d'un clic à l'autre : accroupi, il commence une zone ou prend une face
            if (!left && player.isSneaking() && (onZone || trace != null)) {
                pressedAt -= CLICK;
            } else {
                letGo(sight.eyes());
            }
        } else if (left && a == null) {
            // dans le vide, son jeu ne dit que le clic
            letGo(null);
        }
    }

    /** Ses yeux, tournés vers ce point. */
    private static Location towards(Location eyes, Vector point) {
        Vector to = point.clone().subtract(eyes.toVector());
        return to.lengthSquared() > 1e-4 ? eyes.clone().setDirection(to) : eyes.clone();
    }

    /** Le bouton s'enfonce sur ces cases : ce qu'elles deviendront se prépare déjà. */
    private void prepare(Mode m, World w, long[] cells, BlockData block, boolean more) {
        ready = new Ready(edit(m, w, cells, block, more), cells, block, stick.left());
        ready.edit.prepare();
    }

    private boolean refills() {
        return config.getSticks().refill.on() && manager.money() != null;
    }

    /** Il est vide, ou n'a pas de bloc choisi : son clic droit ouvre de quoi le recharger ou choisir. */
    private void missing(int tick, boolean left) {
        if (stick.left() > 0) {
            menu(true);
            return;
        }
        refuse(refills() ? "stick-bar-empty" : "stick-bar-empty-merge", null);
        if (tick < emptiedUntil) {
            emptiedUntil = tick + EMPTIED;
        } else if (refills() && !left) {
            RefillMenu.open(manager, player, this);
        }
    }

    /**
     * Le bouton s'enfonce : ce qu'un simple clic ferait, et la zone qui part de {@code start} s'il reste enfoncé. Rend faux si rien n'est possible ici.
     *
     * @param a     le bloc qu'il vise, null : le vide à côté du bord {@code start}, ou un bloc à venir
     * @param quiet un simple clic n'est pas pour ce bloc : rien à en dire
     */
    private boolean begin(Aim a, Aim start, Location now, boolean quiet) {
        World world = start.block.getWorld();
        Component refusal = editor.refusal(player, world);
        if (refusal != null) {
            if (!quiet) {
                explain(refusal);
            }
            return false;
        }
        // il était permis quand il l'a choisi, il ne l'est peut-être plus
        if (gesture.needsBlock() && !editor.placeable(stick.block())) {
            refuse("stick-bar-not-placeable", stick.block());
            return false;
        }
        pressed = a;
        side = player.getFacing();
        double reach = config.getSticks().reach;
        // de l'herbe, une fleur : la zone part du sol qui les porte
        from = a == null ? start : around.behind(a, now, reach);
        Placed near = a != null && gesture == Mode.SET ? manager.shapes().against(player, stick.block(), a) : null;
        alone = from == a || gesture != Mode.SET ? near : manager.shapes().against(player, stick.block(), from);
        step = a == null || quiet ? null : plan(a, gesture);
        if (step == null) {
            stopWatching();
        } else {
            watching = false;
            sight.press(step);
        }
        boolean plant = from != a && a != null && gesture != Mode.SET;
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
        if (gesture != Mode.SET || from.open()) {
            return Place.IN;
        }
        boolean leans = manager.shapes().leans(stick.block(), from.block);
        // la même dalle, la même bougie : elle s'ajoute à celle qu'il vise
        return alone != null && alone.into() ? leans ? Place.IN : Place.ADD : leans ? Place.ON : Place.FILL;
    }

    /** Le bouton reste enfoncé : il dessine une zone, ou étire la sienne. */
    private void hold(int tick) {
        Location now;
        if (byLeft) {
            if (lost) {
                seek();
                return;
            }
            if (!button.down(System.nanoTime())) {
                // d'ordinaire, on l'apprend avec ses clics
                if (++back > 2) {
                    lifted(sight.eyes(), clock);
                }
                return;
            }
            back = 0;
            // tel que son jeu l'a dit la dernière fois qu'il tenait un bloc : jamais le vide
            now = button.eyes();
        } else {
            if (canHold) {
                int clock = this.clock;
                if (right.deaf() ? requests.isEmpty() && right.up(clock, nearAt) : !using && tick - heardAt >= 2) {
                    // relâché, ou son jeu ne tient plus rien : une fenêtre s'est ouverte
                    rise(sight.eyes(), clock);
                    return;
                }
                if (!right.held(clock) || right.quiet(clock, nearAt)) {
                    // un clic, ou le début d'un appui : on le saura dans un instant
                    return;
                }
            }
            now = sight.eyes();
        }
        if (gripped()) {
            if (precise || clock - downAt >= ADJUST) {
                adjust();
                push(tick, now);
            }
            return;
        }
        if (now == null || (canHold ? clock - downAt : tick - pressedAt) < CLICK) {
            return;
        }
        if (readAt != 0 && tick >= readAt && plan != null) {
            look();
        }
        lead(now, !flipped && tick - pressedAt <= SLOW_CLICK && kept(WorkZone.look(now)) > STEADY);
    }

    /** La zone qu'il dessine, ou le côté qu'il en tire, va où il regarde. {@code steady} : pour l'instant, il n'a fait que cliquer. */
    private void lead(Location now, boolean steady) {
        double[] eye = WorkZone.eye(now), look = WorkZone.look(now);
        if (!onZone) {
            if (trace != null) {
                draw(eye, look, 1, steady);
            }
            return;
        }
        if (!pulling) {
            pulling = true;
            around = new Surroundings(player.getWorld(), plan.mode == Mode.SET ? sites.planned() : List.of());
            plan.zone.take(grip, eye, look);
            hint(Bukkit.getCurrentTick());
        }
        if (precise) {
            push(Bukkit.getCurrentTick(), now);
        } else if (moved || !steady) {
            pull(eye, look);
        } else {
            // d'où il partira vraiment : elle ne saute pas quand il se met à tirer
            plan.zone.take(grip, eye, look);
        }
    }

    // ------------------------------------------------------------------ le bouton gauche dans le vide

    /** Le bouton gauche ne tient plus de bloc, les yeux là : il l'a relâché, ou il regarde le vide. */
    private void lifted(Location eyes, int at) {
        if (!held || !byLeft || lost) {
            return;
        }
        boolean click = clicked(at);
        if (click || sees(eyes)) {
            letGo(click ? null : eyes);
            return;
        }
        Location last = button.eyes();
        if (last != null) {
            // un geste rapide a pu sauter les derniers blocs avant le bord
            lead(brink(last, eyes), false);
        }
        if (!drawing && !pulling) {
            letGo(null);
            return;
        }
        lost = true;
        back = 0;
        retell();
    }

    /** Il vise de nouveau un bloc depuis deux ticks, et son jeu ne dit pas qu'il le tient : il avait relâché le bouton dans le vide. */
    private void seek() {
        back = sees(sight.eyes()) ? back + 1 : 0;
        if (back >= 2) {
            letGo(null);
        }
    }

    /** Relâché à cet instant, c'était un clic, où que son regard soit parti : une main pressée vise le bloc suivant avant d'avoir relâché. */
    private boolean clicked(int at) {
        return at - downAt < CLICK && !drawing && !pulling && !flipped;
    }

    /** Son regard est revenu sur un bloc, le bouton toujours enfoncé. */
    private void found() {
        lost = false;
        back = 0;
        retell();
    }

    /** Le bout du même regard, juste avant qu'il ne quitte les blocs. */
    private Location brink(Location on, Location off) {
        double reach = config.getSticks().reach;
        float turn = ((off.getYaw() - on.getYaw()) % 360 + 540) % 360 - 180;
        double low = 0, high = 1;
        Location best = on;
        for (int i = 0; i < EDGE; i++) {
            double t = (low + high) / 2;
            Location mid = new Location(on.getWorld(), on.getX() + (off.getX() - on.getX()) * t, on.getY() + (off.getY() - on.getY()) * t, on.getZ() + (off.getZ() - on.getZ()) * t,
                (float) (on.getYaw() + turn * t), (float) (on.getPitch() + (off.getPitch() - on.getPitch()) * t));
            if (StickSight.aim(on.getWorld(), mid, reach) == null) {
                high = t;
            } else {
                low = t;
                best = mid;
            }
        }
        return best;
    }

    /** Il vise un bloc, et personne ne passe devant : bouton gauche enfoncé, son jeu dirait qu'il le tient. */
    private boolean sees(Location eyes) {
        AttributeInstance reach = player.getAttribute(Attribute.BLOCK_INTERACTION_RANGE);
        RayTraceResult r = eyes.getWorld() != player.getWorld() ? null
            : eyes.getWorld().rayTrace(eyes, eyes.getDirection(), reach == null ? config.getSticks().reach : reach.getValue(), FluidCollisionMode.NEVER, false, 0, this::stops);
        return r != null && r.getHitBlock() != null;
    }

    /** Son jeu vise cette créature plutôt que le bloc derrière elle, de si loin que ce soit. */
    private boolean stops(Entity e) {
        return e != player && e != player.getVehicle() && player.canSee(e) && !(e instanceof ArmorStand a && a.isMarker())
            && (e instanceof LivingEntity || e instanceof Vehicle || e instanceof Hanging || e instanceof Interaction || e instanceof EnderCrystal);
    }

    // ------------------------------------------------------------------ dessiner, étirer

    /**
     * Il la dresse en mur, ou la couche, où qu'il regarde. Vu d'en haut, un regard touche toujours le sol : il ne demanderait jamais de mur. S'il en tire un côté, ce côté
     * ne suit plus que ses touches.
     */
    private void turnOver() {
        if (onZone) {
            if (pulling && !precise && precisely()) {
                refine();
            }
            return;
        }
        if (trace == null) {
            return;
        }
        trace.flip();
        flipped = true;
        sound(Cue.FLIP);
    }

    // ------------------------------------------------------------------ au bloc près

    /** Ses touches peuvent régler ce qu'il tient : son jeu les dit, et dira quand il relâche. Bouton gauche dans le vide, il ne le dirait pas. */
    private boolean precisely() {
        return canHold && !byLeft;
    }

    /** Le côté qu'il tire ne suit plus son regard : ses touches le poussent d'une case. */
    private void refine() {
        Location eyes = sight.eyes();
        precise = moved = true;
        quarter = -1;
        steps.start();
        plan.zone.take(plan.zone.holds(), WorkZone.eye(eyes), WorkZone.look(eyes));
        sight.light(plan.zone.holds());
        sound(Cue.FLIP);
        hint(Bukkit.getCurrentTick());
    }

    /** Le bouton reste enfoncé sur le modèle : ses touches le poussent d'une case, et lui ne bouge plus. */
    private void adjust() {
        if (precise) {
            return;
        }
        precise = true;
        limited = false;
        quarter = -1;
        cargo.quiet = false;
        if (cargo.shown) {
            labelCargo();
        } else {
            showCargo();
        }
        sound(Cue.FLIP);
        hint(Bukkit.getCurrentTick());
    }

    /** À chaque tick où il règle : ce que ses touches ont poussé depuis le tick d'avant. */
    private void push(int tick, Location eyes) {
        quarter = Steps.quarter(eyes.getYaw(), quarter);
        boolean still = freeze.hold(tick);
        if (still) {
            int[] by = steps.take(clock, quarter);
            if (gripped()) {
                pushCargo(by, eyes);
            } else if (pushZone(by)) {
                resized();
            } else {
                retell();
            }
        } else {
            // il tombe : elles sont encore pour lui
            steps.start();
        }
        sight.keys(!still ? null : gripped() ? around(carried(cargo), eyes) : along(eyes));
        if (gripped()) {
            weigh(tick);
        }
    }

    private boolean pushZone(int[] by) {
        boolean changed = false;
        for (int i = 0; i < 3; i++) {
            for (int n = Math.abs(by[i]); n > 0; n--) {
                changed |= plan.zone.nudge(i, Integer.signum(by[i]));
            }
        }
        return changed;
    }

    /** Il ne s'éloigne pas plus que le BuildStick ne porte, et reste dans la hauteur du monde. */
    private void pushCargo(int[] by, Location eyes) {
        Carried now = carried(cargo);
        boolean changed = false, before = limited;
        for (int i = 0; i < 3; i++) {
            for (int n = Math.abs(by[i]); n > 0; n--) {
                int[] step = new int[3], to = cargo.at().clone();
                step[i] = Integer.signum(by[i]);
                to[i] += step[i];
                double far = now.distance(to, eyes);
                limited = far > now.reach() && far > now.distance(cargo.at(), eyes);
                if (limited || now.inside(to[1]) != to[1]) {
                    break;
                }
                cargo.push(step);
                changed = true;
            }
        }
        if (changed) {
            carryOn();
            sound(Cue.DRAW);
        }
        if (changed || limited != before) {
            labelCargo();
        }
    }

    /** Où écrire les touches qui bougent le modèle : autour de sa base, celles qui le montent et le descendent à sa droite. */
    private double[][] around(Carried c, Location eyes) {
        int[] low = c.fixed(), high = c.end(low);
        double x = (low[0] + high[0] + 1) / 2.0, y = low[1] + 0.3, z = (low[2] + high[2] + 1) / 2.0, gap = gap(x, y, z, eyes);
        double[][] at = new double[Steps.KEYS][];
        for (int k = 0; k < Steps.UP; k++) {
            int[] way = Steps.way(k, quarter);
            at[k] = new double[] {x + way[0] * (c.sx() / 2.0 + gap), y, z + way[2] * (c.sz() / 2.0 + gap)};
        }
        double[] right = at[Steps.RIGHT];
        at[Steps.UP] = new double[] {right[0], y + gap * 1.2, right[2]};
        at[Steps.DOWN] = new double[] {right[0], y - gap * 1.2, right[2]};
        return at;
    }

    /** Et celles qui bougent le côté de zone qu'il tient : des deux côtés de ce bord, le long de chaque axe où il peut aller. */
    private double[][] along(Location eyes) {
        double[] c = plan.zone.corner();
        double gap = gap(c[0], c[1], c[2], eyes);
        double[][] at = new double[Steps.KEYS][];
        for (int k = 0; k < Steps.KEYS; k++) {
            int[] way = Steps.way(k, quarter);
            int axis = way[0] != 0 ? 0 : way[1] != 0 ? 1 : 2;
            if (plan.zone.pulls(axis) != 0) {
                at[k] = new double[] {c[0] + way[0] * gap, c[1] + way[1] * gap, c[2] + way[2] * gap};
            }
        }
        return at;
    }

    /** De loin, elles s'écartent : leur taille à l'écran ne change pas. */
    private static double gap(double x, double y, double z, Location eyes) {
        return 0.6 + 0.06 * Math.sqrt(Math.pow(x - eyes.getX(), 2) + Math.pow(y - eyes.getY(), 2) + Math.pow(z - eyes.getZ(), 2));
    }

    /** Ses touches sont de nouveau pour lui. */
    private void unprecise() {
        if (precise) {
            precise = false;
            freeze.release();
            sight.keys(null);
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
            if (steady || Arrays.equals(trace.end(), traceFrom) && !trace.stands() && !flipped) {
                return;
            }
            // celle d'avant reste là, sauf si c'est elle qu'il redessine
            aimed = null;
            sites.settleDraft();
            boolean waited = plan != null && !plan.mode.selects() && curtain == null;
            replaced = waited ? keep(false) : null;
            dropped = waited && replaced == null;
            hideZone();
            sites.blur(true);
            drawing = changed = true;
            stopWatching();
            plan = plan(trace, from, alone, side, gesture);
            clear = Kind.of(from.data()).clear;
            upright = !trace.upright();
        }
        if (upright != trace.upright()) {
            // la barre dit comment en faire l'autre
            upright = !upright;
            hint(Bukkit.getCurrentTick());
        }
        if (changed || flipped) {
            flipped = false;
            resized();
        } else {
            retell();
        }
    }

    /** Elle s'arrête maintenant avant ce qu'il regarde, ou n'est plus arrêtée : son étiquette le dit, même si sa taille n'a pas bougé. */
    private void retell() {
        if (known() && !Objects.equals(tells(), told)) {
            label(false);
        }
    }

    /** Ce que dit l'étiquette d'une zone qu'il dessine ou étire, en plus de ses mesures ; null : rien. */
    private String tells() {
        WorkZone.Cut cut = plan.zone.cut();
        return lost ? "stick-label-lost" : drawing && plan.zone.waitsHeight() ? "stick-label-raise" : cut == null ? null : "stick-label-" + cut.name().toLowerCase(Locale.ROOT);
    }

    /**
     * Le regard au moment où il relâche : il a pu filer depuis le dernier tick, et un geste plus court qu'un clic dessine quand même sa zone. Ce qui demande
     * quelques ticks (se dresser, se retourner) se décide là, tout de suite.
     */
    private void catchUp(Location now) {
        double[] eye = WorkZone.eye(now), look = WorkZone.look(now);
        if (onZone) {
            if (pulling) {
                pull(eye, look);
            }
        } else if (trace != null && (drawing || flipped || kept(look) < FLICK)) {
            draw(eye, look, 4, false);
        }
    }

    private Plan plan(WorkZone zone, Aim from, Placed alone, BlockFace side, Mode mode) {
        BlockData b = filling(zone, from, alone, side, mode);
        return new Plan(zone, from, mode, b, b == null ? null : b.getPlacementMaterial(), alone, side);
    }

    /** La zone vient de changer de taille : elle suit le regard, et ce qu'elle contient s'écrit au tick suivant. */
    private void resized() {
        // une rangée de dalles devient un mur de dalles entières, un sol se prolonge au lieu de se couvrir, des escaliers se tournent en travers
        plan = plan(plan.zone, plan.from, plan.alone, plan.side, plan.mode);
        if (replaced != null) {
            sites.mask(replaced, replaced.order.redrawn(plan));
        }
        if (pulling) {
            sight.light(plan.zone.holds());
        }
        show(2);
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
        // plus elle est longue, plus il monte ; quand elle rétrécit, il est plus doux
        sight.sound(Cue.DRAW, plan.zone.cells() > before ? 1 : 0.57f, 1 + 0.03f * Math.min(longest, 26));
    }

    /** Ce qu'elle contient, pendant qu'il la dessine. */
    private void look() {
        read(() -> {
            ghosts();
            label(false);
        });
    }

    /** Le bouton est relâché, les yeux là ; null : là où elle en est. Ce qui s'était préparé en l'enfonçant a servi, ou ne servira plus. */
    private void letGo(Location eyes) {
        lost = false;
        if (eyes != null && !precise) {
            catchUp(eyes);
        }
        unprecise();
        released();
        ready = null;
    }

    /**
     * Le bouton droit est relâché, les yeux là. Devant un bloc qui répond, ce que son jeu a redit au rythme d'un bouton tenu était peut-être ses clics : chacun met alors son bloc.
     *
     * @param at le tick de son jeu
     */
    private void rise(Location eyes, int at) {
        if (gripped()) {
            boolean click = !precise && (right.deaf() ? !right.held(at) : at - downAt < ADJUST);
            letCargo(!click, click && !burst);
            return;
        }
        if (byLeft || !canHold) {
            letGo(eyes);
            return;
        }
        if (clicks.size() < 2 || !right.clicks(at)) {
            // il a pu regarder ailleurs depuis : c'est là où il était à son dernier clic que cela compte
            letGo(right.deaf() ? right.held(at) ? heard : null : clicked(at) ? null : eyes);
            clicks.clear();
            return;
        }
        List<Click> each = List.copyOf(clicks);
        if (drawing) {
            // cette zone n'en était pas une
            drawing = false;
            forget();
        }
        held = false;
        letDown();
        Aim before = null;
        for (Click c : each) {
            // un clic un peu lent est redit une fois sur le même bloc
            if (c.aim == null || !c.aim.same(before)) {
                press(c.aim, c.eyes, false, c.denied, c.at);
                if (held) {
                    letGo(null);
                }
            }
            before = c.aim;
        }
        clicks.clear();
    }

    /** Son clic vient de finir quelque chose : redit au même endroit dans la foulée, il n'y ajoute rien. */
    private void done() {
        if (tour == null && pressedLook != null) {
            momentum.done(Bukkit.getCurrentTick(), byLeft, pressedLook);
        }
    }

    /** Il ne dessine plus. Celle qui attendait avant s'en va s'il vient de la redessiner. */
    private void letDown() {
        aimed = null;
        sites.blur(false);
        if (replaced != null) {
            if (plan != null && replaced.order.redrawn(plan)) {
                sites.remove(replaced);
            } else {
                sites.mask(replaced, false);
            }
            replaced = null;
        }
    }

    private void released() {
        int tick = Bukkit.getCurrentTick();
        Site there = aimed;
        held = false;
        stale = true;
        letDown();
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
            boolean something = there != null || onZone || waits || pressed != null, gone = (onZone || waits) && (plan == null || curtain != null);
            if (burst || !something || gone || (waits || there != null) && tick - pressedAt > SLOW_CLICK) {
                // un clic de trop, dans le vide, sur une zone qui vient de se finir, ou il a tenu le bouton sans rien dessiner
                again();
                tell(Moment.STOP);
            } else if (there != null) {
                clickSite(there);
            } else if ((onZone || waits) && byLeft) {
                giveUp();
            } else if (onZone || waits) {
                launchZone();
            } else if (gesture.selects()) {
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
        if (!plan.mode.selects()) {
            lesson.drawn(plan.mode);
        }
        hint(Bukkit.getCurrentTick());
        if (dropped) {
            dropped = false;
            full();
        }
    }

    /** Il a déjà autant de chantiers que permis. */
    private void full() {
        hinted = false;
        bar(Message.icon(config, "stick-bar-sites-full").with("amount", sites.all().size()).part("menu", opens()));
    }

    /** Un simple clic, pour copier ou déplacer : ce bloc-là est sa sélection, il en tirera les côtés. */
    private void selectOne() {
        hideZone();
        stopWatching();
        plan = plan(trace, from, alone, side, gesture);
        clear = Kind.of(from.data()).clear;
        plan.zone.drop();
        show(0);
        sound(Cue.DRAW);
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
            nothing("stick-bar-apart-select");
            return;
        }
        boolean moves = plan.mode == Mode.MOVE;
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
        // son cadre reste, il glisse jusqu'à la place du modèle
        sight.unfill();
        visible = false;
        cells = null;
        whenRead = null;
        reading++;
        readAt = 0;
        again();
        Cargo next = new Cargo(taken.model(), moves ? new Copier.From(plan.zone.first(), plan.zone.last(), taken) : null, world(), taken.at()[1]);
        next.rest(player.getEyeLocation(), taken.at());
        done();
        hold(next);
    }

    /** Il tient ce modèle à partir de maintenant. */
    private void hold(Cargo next) {
        stopWatching();
        cargo = next;
        showCargo();
        sound(Cue.HOLD);
        hint(Bukkit.getCurrentTick());
    }

    Cargo cargo() {
        return cargo;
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
        if (base == Mode.COPY && cargo == null) {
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
            manager.play(player, saved ? Cue.DONE : Cue.REFUSE);
        });
    }

    private Carried carried(Cargo c) {
        StickSettings settings = config.getSticks();
        return c.carried(player.getWorld(), settings.reach, c.blocked() ? settings.blocked : settings.colours.get(c.moves() ? Mode.MOVE : Mode.COPY).site());
    }

    /** Il se montre tel qu'il est maintenant. */
    private void carryOn() {
        sight.carry(carried(cargo), cargo.root());
    }

    private void showCargo() {
        Cargo c = cargo;
        c.shown = true;
        c.fitted = null;
        c.fit = null;
        Carried now = carried(c);
        labelCargo();
        sight.carry(now, c.root());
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
        sound(Cue.CANCEL);
        hint(Bukkit.getCurrentTick());
    }

    /** Un quart de tour vers la droite, ou comme dans un miroir. */
    private void turn() {
        cargo.turn(cargo.turn.right());
        turned();
    }

    void mirror() {
        if (cargo == null || held || work != null) {
            return;
        }
        // retourné de gauche à droite, tel qu'il le voit
        BlockFace facing = player.getFacing();
        cargo.turn(cargo.turn.flip(facing == BlockFace.NORTH || facing == BlockFace.SOUTH));
        turned();
    }

    private void turned() {
        showCargo();
        sound(Cue.CHOICE);
        hint(Bukkit.getCurrentTick());
    }

    /** À chaque tick où aucun bouton n'est enfoncé. */
    private void carry(int tick) {
        Cargo c = cargo;
        if (c.moves() && player.getWorld() != c.home) {
            drop();
            return;
        }
        Location eyes = player.getEyeLocation();
        if (c.pinned() && carried(c).distance(c.at(), eyes) > config.getSticks().visible) {
            // il s'en est éloigné sans le poser
            takeBack();
        } else if (c.wakes(eyes) && c.shown) {
            carryOn();
        }
        if (c.quiet) {
            return;
        }
        if (!c.shown) {
            showCargo();
        }
        weigh(tick);
    }

    /** Ce que le poser là où il se montre ferait, dès que la réponse d'avant est arrivée. */
    private void weigh(int tick) {
        Cargo c = cargo;
        World w = player.getWorld();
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
                carryOn();
            }
            labelCargo();
        }));
    }

    /** L'étiquette de son modèle : ses mesures, son décalage s'il l'a réglé, ce qui se poserait, et ce qui l'en empêche. */
    private void labelCargo() {
        Cargo c = cargo;
        String key = c.moves() ? Mode.MOVE.key : Mode.COPY.key;
        Copier.Fit fit = c.fit;
        int left = stick == null ? 0 : stick.left(), others = c.missing.size() < 2 ? 0 : c.missing.values().stream().skip(1).mapToInt(i -> i).sum();
        Map.Entry<Material, Integer> first = c.missing.isEmpty() ? null : c.missing.entrySet().iterator().next();
        boolean set = c.pinned() || precise;
        String next, amount = "", lacks = c.penniless() ? "stick-label-lacks" : "stick-label-without";
        if (precise && limited) {
            next = "stick-label-far";
        } else if (fit == null) {
            next = "stick-label-looking";
        } else if (c.blocked()) {
            next = fit.outside() > 0 ? "stick-label-outside" : "stick-label-blocked";
            amount = Common.number(fit.blocked());
        } else if (!c.moves() && fit.places() == 0) {
            next = "stick-label-here";
        } else if (first != null) {
            next = others > 0 ? lacks + "-more" : lacks;
            amount = Common.number(first.getValue());
        } else if (!c.moves() && fit.places() > left) {
            next = "stick-label-worn";
            amount = Common.number(left);
        } else {
            // pendant qu'il le règle, rien ne l'empêche de se poser là : rien à dire
            next = precise ? null : set ? "stick-label-click-here" : "stick-label-click-put";
        }
        String sizes = carried(c).sizes(), shift = set ? shift(c.shift(c.at())) : "", said = next == null ? "" : config.getText(next).replace("%amount%", amount).replace("%others%", Common.number(others));
        int blocks = c.model.size();
        sight.carriedLabel(() -> {
            Message text = Message.icon(config, "stick-label-carry-" + key).with("sizes", sizes).with("amount", Common.number(blocks)).with("shift", shift).with("next", said);
            return first == null ? text : text.block("type", first.getKey());
        }, () -> Message.icon(config, "stick-label-seen-" + key).with("player", player.getName()).with("sizes", sizes));
    }

    /** « 8 blocs plus loin, bien aligné », ou de combien il est décalé sur chaque axe. {@code by} : en x, y et z, null s'il n'est parti de nulle part. */
    private String shift(int[] by) {
        int axes = by == null ? 0 : Cargo.axes(by);
        if (axes == 0) {
            return "";
        }
        if (axes > 1) {
            return config.getText("stick-label-shift").replace("%shift%", Math.abs(by[0]) + " × " + Math.abs(by[2]) + " × " + Math.abs(by[1]));
        }
        int far = Math.abs(by[0] + by[1] + by[2]);
        return config.getText("stick-label-shift-" + (by[1] > 0 ? "above" : by[1] < 0 ? "below" : "aligned")).replace("%amount%", Common.number(far)).replace("%s%", far > 1 ? "s" : "");
    }

    /** Le bouton droit est enfoncé sur le modèle qu'il tient. */
    private boolean gripped() {
        return cargo != null && cargo.gripped();
    }

    /**
     * Le bouton droit s'enfonce : le modèle ne bouge plus. Relâché aussitôt, il se pose là ; gardé, ses touches le règlent. Un jeu qui ne dit pas quand il relâche le bouton le
     * pose tout de suite, une seule fois tant qu'il redit son clic.
     */
    private void pressCargo(Location eyes, int tick, int at) {
        onZone = drawing = pulling = moved = waits = precise = false;
        trace = null;
        pressed = null;
        pressedAt = heardAt = tick;
        downAt = at;
        int[] corner = sight.corner(carried(cargo), eyes);
        if (!canHold) {
            boolean again = burst || tick - putAt < ONE_PUT;
            putAt = tick;
            if (!again) {
                put(corner);
            }
            return;
        }
        held = true;
        steps.start();
        cargo.grip(corner);
        if (cargo.shown) {
            carryOn();
        }
    }

    /** Le bouton droit est relâché. {@code pin} : il l'a réglé, le modèle reste là ; {@code puts} : c'était un clic, il se pose. */
    private void letCargo(boolean pin, boolean puts) {
        int[] corner = cargo.at();
        held = false;
        stale = true;
        unprecise();
        cargo.ungrip(pin, player.getEyeLocation());
        if (pin) {
            labelCargo();
            hint(Bukkit.getCurrentTick());
        } else if (puts) {
            put(corner);
        }
    }

    /** Le modèle qu'il avait calé suit de nouveau son regard. */
    private void takeBack() {
        cargo.free();
        if (cargo.shown) {
            carryOn();
            labelCargo();
        }
        hint(Bukkit.getCurrentTick());
    }

    /** Pose le modèle à ce coin. */
    private void put(int[] corner) {
        Cargo c = cargo;
        World w = player.getWorld();
        Component refusal = editor.refusal(player, w);
        if (refusal != null) {
            explain(refusal);
            return;
        }
        int[] end = carried(c).end(corner), low = corner.clone(), high = end;
        if (c.moves()) {
            WorkZone from = plan.zone;
            for (int i = 0; i < 3; i++) {
                low[i] = Math.min(low[i], from.min[i]);
                high[i] = Math.max(high[i], from.max[i]);
            }
        }
        paste(w, low, high, c.model, false, () -> cargo != c ? null : c.moves() ? manager.copier().move(player, w, c.from, c.turn, corner, stick.left())
            : manager.copier().copy(player, w, c.model, c.turn, corner, stick.left(), false), (report, work) -> put(c, report, corner, work));
    }

    /** La suite d'une copie, là où elle est. */
    private void put(Site s) {
        Order o = s.order;
        World w = player.getWorld();
        boolean more = continues(s);
        paste(w, o.min(), o.max(), o.model(), more, () -> sites.has(s) ? manager.copier().copy(player, w, o.model(), o.turn(), o.first(), stick.left(), more) : null, (report, work) -> put(s, report, work));
    }

    /**
     * Pose un modèle entre ces deux coins, dès que tous ses morceaux de monde sont là ; ils y restent jusqu'à la fin.
     *
     * @param more c'est la suite de la dernière pose
     * @param make la pose, null s'il a changé d'avis pendant que là-bas se chargeait
     * @param then ce qu'elle a donné
     */
    private void paste(World w, int[] low, int[] high, Model model, boolean more, Supplier<Paste> make, BiConsumer<Paste.Report, Work> then) {
        if (chunks != null) {
            chunks.release();
        }
        chunks = manager.chunks().hold(w, low, high, () -> manager.guarded(this, () -> {
            reread();
            Paste paste = stick == null || work != null || player.getWorld() != w ? null : make.get();
            if (paste == null) {
                return;
            }
            hinted = false;
            work = new Work(paste.whole(), w, null, null, false, false, model.main().getSoundGroup(), null, model.size(), slot, stick.left());
            work.adds = more;
            Work mine = work;
            work.then = () -> then.accept(paste.report(), mine);
            first();
        }));
    }

    /** Rien n'a pu se poser. Rend vrai si c'est le cas. */
    private boolean refused(Work w) {
        Stop stop = w.last.stop();
        if (stop == Stop.REFUSED) {
            explain(w.last.refusal());
        } else if (stop == Stop.ERROR) {
            refuse("stick-bar-unavailable", null);
        }
        return stop == Stop.REFUSED || stop == Stop.ERROR;
    }

    /** Il manque de quoi finir cette copie : quoi, et que la suite l'attend là. */
    private void lacking(Paste.Report r, Work w) {
        if (r.missing().isEmpty()) {
            StickItems.Stick payer = payer(w);
            refuse(payer == null || payer.left() == 0 ? refills() ? "stick-bar-empty" : "stick-bar-empty-merge" : "stick-bar-worn", null);
            return;
        }
        Map.Entry<Material, Integer> first = r.missing().entrySet().iterator().next();
        int others = r.missing().values().stream().skip(1).mapToInt(i -> i).sum();
        hinted = false;
        // ce qu'il avait est posé : ce qui manque n'est peut-être pas voulu
        bar(Message.icon(config, (w.changed > 0 ? "stick-bar-done-copy-without" : "stick-bar-lacks") + (others > 0 ? "-more" : "")).with("others", Common.number(others)).with("lack", Common.number(first.getValue()))
            .with("amount", Common.number(w.changed > 0 ? w.changed : first.getValue())).block("type", first.getKey()));
    }

    private void doneCopy(Paste.Report r, Work w) {
        StickItems.Stick payer = payer(w);
        hinted = false;
        bar(Message.icon(config, r.blocked() + r.outside() > 0 ? "stick-bar-done-copy-part" : "stick-bar-done-copy").with("others", Common.number(r.blocked() + r.outside()))
            .with("left", Common.number(payer == null ? 0 : payer.left())).with("amount", Common.number(w.changed)));
    }

    /** La suite d'une copie est posée, ou pas. S'il n'en reste rien, la relire l'efface. */
    private void put(Site s, Paste.Report r, Work w) {
        count(w);
        if (refused(w)) {
            return;
        }
        if (w.changed > 0) {
            begun = s;
            worked(s);
        }
        sites.read(s, null);
        if (!r.missing().isEmpty() || r.worn()) {
            lacking(r, w);
            if (w.changed == 0) {
                tell(Moment.REFUSED);
            }
        } else if (w.changed > 0) {
            doneCopy(r, w);
        } else {
            hinted = false;
            bar(Message.icon(config, r.far() ? "stick-bar-apart-select" : r.taken() > 0 ? "stick-bar-taken" : r.blocked() > 0 ? "stick-bar-blocked" : "stick-bar-here").with("amount", Common.number(r.blocked())));
            tell(Moment.REFUSED);
            if (r.total() > 0 && !r.far() && r.taken() == 0) {
                // il a tout, et rien ne peut plus s'y poser : ce chantier ne finirait jamais
                sites.remove(s);
            }
        }
    }

    /** Des blocs viennent de changer dans ce chantier. */
    private void worked(Site s) {
        sites.touched(s);
        done();
        sound(Cue.DONE);
        lesson.filled(s.order.mode());
    }

    /** C'est posé, ou pas : ce qu'il en est. */
    private void put(Cargo c, Paste.Report r, int[] corner, Work w) {
        if (refused(w)) {
            return;
        }
        c.fitted = null;
        if (w.changed > 0) {
            if (plan != null && plan.mode.selects()) {
                // sa sélection a servi
                plan = null;
            }
            putAt = Bukkit.getCurrentTick();
            sound(Cue.DONE);
        }
        if (!c.moves() && (!r.missing().isEmpty() || r.worn())) {
            // la suite l'attend là, et il peut déjà en poser une autre plus loin. Ce qu'il avait est posé : s'il ne voulait pas du reste, il n'a rien à annuler
            Site s = sites.rest(Order.copy(w.world.getUID(), c.model, c.turn, corner), w.changed > 0 && !r.missing().isEmpty());
            if (s == null) {
                full();
                return;
            }
            done();
            if (w.changed > 0) {
                begun = s;
            }
            settle(c, corner);
            tell(Moment.CHOICE);
            lacking(r, w);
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
        // un clic de trop ne commence pas une autre sélection, et ne repose pas la même copie
        done();
        if (c.moves()) {
            hideCargo();
            cargo = null;
            again();
            StickItems.Stick payer = payer(w);
            hinted = false;
            bar(Message.icon(config, "stick-bar-done-move").with("left", Common.number(payer == null ? 0 : payer.left())).with("amount", Common.number(w.changed)));
        } else {
            settle(c, corner);
            doneCopy(r, w);
        }
    }

    /** Il vient d'en poser une copie là : la suivante se propose au même écart si ses touches l'avaient amenée, sinon elle se remontre dès qu'il regarde ailleurs. */
    private void settle(Cargo c, int[] corner) {
        c.fit = null;
        c.countAt = 0;
        if (!c.placed(player.getEyeLocation(), corner)) {
            hideCargo();
            return;
        }
        momentum.until(Bukkit.getCurrentTick() + IN_A_ROW);
        if (c.shown) {
            carryOn();
            labelCargo();
        }
    }

    // ------------------------------------------------------------------ changer de mode ou de bloc

    /** Clic gauche quand il copie ou déplace : reprend en main le modèle qu'il a calé, tourne celui qu'il tient, renonce à ce qu'il a choisi, ou revient à « poser ». */
    private void aside() {
        if (cargo != null && cargo.pinned()) {
            takeBack();
            sound(Cue.HOLD);
        } else if (cargo != null) {
            turn();
        } else if (waiting()) {
            giveUp();
        } else {
            change(Mode.SET);
        }
    }

    /** Il renonce à la zone qui attend. */
    private void giveUp() {
        int tick = Bukkit.getCurrentTick();
        forget();
        // ce qu'il y avait derrière ne part pas aussi
        done();
        sound(Cue.CANCEL);
        tell(Moment.STOP);
        lesson.erased();
        hint(tick);
    }

    /** Il ouvre la fenêtre. */
    void opened() {
        if (stick != null && chosen(base)) {
            lesson.opened();
        }
    }

    /** Ce que fait son clic droit à partir de maintenant. Une zone déjà dessinée le suit. */
    void change(Mode m) {
        if (stick == null || held || m == base && cargo == null && !(waiting() && plan.mode != m) || tooSoon()) {
            return;
        }
        if (cargo != null) {
            hideCargo();
            cargo = null;
            watchAt = 0;
        }
        base = m;
        again();
        stopWatching();
        tell(Moment.READY);
        tell(Moment.CHOICE);
        sound(Cue.CHOICE);
        follow(m);
        learn();
        hint(Bukkit.getCurrentTick(), false);
    }

    /** Il vient de changer de geste ou de bloc : sa zone le suit. Une zone finie se voit encore un instant, mais il n'y a plus rien à y faire. */
    private void follow(Mode m) {
        if (plan != null && visible) {
            adapt(m);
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

    /**
     * Il pose ce bloc à partir de maintenant. La zone qui attend garde le sien : il choisit celui de la suite. S'il le choisit encore, elle le prend aussi ; s'il revient au
     * premier, elle l'attend comme avant.
     */
    void choose(Material block) {
        // le bon : il a pu changer de main entre son clic et maintenant
        reread();
        if (stick == null || held || !editor.placeable(block)) {
            return;
        }
        int tick = Bukkit.getCurrentTick();
        if (block == stick.block() && base.needsBlock()) {
            Site s = tick - choseAt >= TWICE && tick - choseAt < TWICE_BEFORE && plan == null && cargo == null && work == null ? sites.draft() : null;
            if (s == null || !s.shown) {
                // c'est déjà lui
                says(block, false);
                return;
            }
            choseAt = -1000;
            Plan p = s.draft;
            s.draft = null;
            reopen(s, p);
            adapt(p.mode);
            tell(Moment.CHOICE);
            sound(Cue.BLOCK);
            hinted = true;
            return;
        }
        if (tooSoon()) {
            return;
        }
        boolean keeps = false;
        if (block != stick.block()) {
            keeps = waiting() && plan.mode.needsBlock() && plan.item != block && keep(true) != null;
            player.getInventory().setItem(slot, manager.items().choosing(stick, block));
            reread();
        }
        choseAt = keeps ? tick : -1000;
        if (!base.needsBlock()) {
            // il veut poser ce bloc : ce qu'il voulait enlever l'attend
            if (base == Mode.REMOVE && waiting()) {
                keep(false);
            }
            changedAt = -1000;
            change(Mode.SET);
        }
        stopWatching();
        again();
        tell(Moment.READY);
        tell(Moment.CHOICE);
        sound(Cue.BLOCK);
        Site draft = sites.draft();
        if (plan != null && plan.mode.needsBlock()) {
            follow(plan.mode);
        } else if (plan == null && draft != null && draft.draft.item == block) {
            reopenAt = tick;
            reopen();
        }
        lesson.chosen();
        says(block, keeps);
    }

    /** Le bloc qu'il pose, et combien il en a. {@code keeps} : la zone qui attendait garde le sien. */
    private void says(Material block, boolean keeps) {
        int has = editor.owned(player, block);
        hinted = false;
        bar(Message.icon(config, keeps ? "stick-bar-chosen-zone" : has > 0 ? "stick-bar-chosen" : "stick-bar-chosen-none").with("amount", Common.number(has)).block("type", block));
    }

    /** Clic molette sur ce bloc : c'est celui qu'il pose à partir de maintenant. Un bloc à venir se prend comme un vrai. */
    void sample(Block b) {
        if (b.getWorld() == player.getWorld()) {
            Site there = sites.at(sight.eyes(), null);
            sample(there != null && there.order.item() != null ? there.order.item() : Kind.of(b).item, b.getType());
        }
    }

    /** Clic molette sur l'entité de ce numéro : le bloc que montre ce cadre. */
    void sample(int entity) {
        for (ItemFrame frame : player.getWorld().getNearbyEntitiesByType(ItemFrame.class, player.getEyeLocation(), TOUCH + 2)) {
            Material shown = frame.getItem().getType();
            if (frame.getEntityId() == entity && !shown.isAir()) {
                sample(shown, shown);
            }
        }
    }

    /** Rien ne bouge dans son inventaire. {@code seen} : ce qu'il visait. */
    private void sample(Material item, Material seen) {
        if (held) {
            return;
        }
        if (cargo != null) {
            // il perdrait ce qu'il tient
            hint(Bukkit.getCurrentTick());
        } else if (item == null || !editor.placeable(item)) {
            refuse("stick-bar-not-placeable", seen);
        } else {
            choose(item);
        }
    }

    /** La zone qui attend, avec un autre geste ou un autre bloc. */
    private void adapt(Mode m) {
        if (!chosen(m)) {
            hideZone();
            return;
        }
        plan = plan(plan.zone, plan.from, m == Mode.SET ? manager.shapes().against(player, stick.block(), plan.from) : null, plan.side, m);
        read(this::settle);
    }

    // ------------------------------------------------------------------ une zone

    private World world() {
        return plan.from.block.getWorld();
    }

    /** Quand la zone est petite, montre aussi ses blocs un par un. */
    private void ghosts() {
        if (visible) {
            sight.fill(cells, over, plan.block == null ? config.getSticks().colours.get(plan.mode).glass().createBlockData() : plan.block, world());
        }
    }

    /** « Reste sur place : 12 × Coffre et 3 de plus » : les plus nombreux de ceux-là, puis combien d'autres. Vide : aucun. */
    private String most(String key, Map<?, Integer> those) {
        if (those.isEmpty()) {
            return "";
        }
        int first = those.values().iterator().next(), others = those.values().stream().mapToInt(i -> i).sum() - first;
        return config.getText(key).replace("%count%", Common.number(first))
            .replace("%more%", others == 0 ? "" : config.getText("stick-label-stays-more").replace("%others%", Common.number(others)));
    }

    /** L'étiquette, là où il regarde : les mesures, ce qui va changer, et quoi faire. */
    private void label(boolean waits) {
        WorkZone z = plan.zone;
        Location now = sight.eyes();
        double[] q = z.corner();
        double far = Math.sqrt(Math.pow(q[0] - now.getX(), 2) + Math.pow(q[1] - now.getY(), 2) + Math.pow(q[2] - now.getZ(), 2));
        // au-dessus de la zone ; en dessous quand il l'a tirée vers le bas et la regarde d'en bas
        boolean under = z.climbs() < 0 || z.climbs() == 0 && z.side(1) > 2 && q[1] < (z.min[1] + z.max[1] + 1) / 2.0 && now.getY() <= z.max[1] + 1;
        // plus haut quand ses touches sont écrites autour de ce bord : elle n'en cache aucune
        q[1] = under ? z.min[1] - 0.25 - 0.16 * far : z.max[1] + 1.35 + (precise ? 0.1 * far : 0);
        if (waits && !under && (far > READABLE || q[1] - now.getY() > TALL)) {
            q = z.beside(WorkZone.eye(now), WorkZone.look(now));
            far = Math.sqrt(Math.pow(q[0] - now.getX(), 2) + Math.pow(q[1] - now.getY(), 2) + Math.pow(q[2] - now.getZ(), 2));
        }
        // pendant qu'il la dessine, ce qui lui manque ne s'écrit pas : inutile de compter ses blocs à chaque tick
        // très grande et en mouvement, elle n'est pas encore lue : au plus, toutes ses cases
        int n = cells == null ? z.cells() : total, missing = waits ? missing() : 0, uses = stick.left(), items = cells == null ? n : price;
        String key = plan.mode.key, sizes = z.sizes(), more = waits ? null : tells(), button = config.getText("stick-right");
        Material item = plan.item;
        told = more;
        double[] at = q;
        double distance = far;
        boolean elsewhere = apart, selects = plan.mode.selects(), wears = plan.mode != Mode.COPY;
        int most = selects ? config.getSticks().advanced.most() : Integer.MAX_VALUE, sites = this.sites.all().size();
        // sans un seul bloc, elle deviendrait un chantier de plus
        String none = this.sites.full() ? "stick-label-missing-full" : "stick-label-missing-all";
        // ceux qui ne se prennent pas, et ceux qui s'en iraient sans rien rendre
        Map<Copier.Left, Integer> stays = !selects || cells == null || taken == null ? Map.of() : taken.left();
        Map<Material, Integer> gone = selects || !waits ? Map.of() : wasted;
        sight.label(() -> {
            Message text = Message.icon(config, "stick-label-" + key).with("sizes", sizes).with("amount", Common.number(n)).with("items", Common.number(items))
                .with("stays", most("stick-label-stays-" + key, stays)).with("lost", most(gone.isEmpty() || !Kind.crop(gone.keySet().iterator().next()) ? "stick-label-wasted" : "stick-label-harvest", gone))
                .with("next", !waits ? more == null ? "" : config.getText(more)
                    : n == 0 ? config.getText(elsewhere ? "stick-label-apart" : selects ? "stick-label-nothing-select" : "stick-label-nothing")
                    : n > most ? config.getText("stick-label-big").replace("%amount%", Common.number(most))
                    : missing > 0 ? config.getText(missing < items ? "stick-label-missing" : none).replace("%amount%", Common.number(missing)).replace("%sites%", Common.number(sites))
                    : wears && n > uses ? config.getText("stick-label-worn").replace("%amount%", Common.number(uses))
                    : config.getText("stick-label-click-" + key)).with("button", button);
            if (!stays.isEmpty()) {
                Copier.Left first = stays.keySet().iterator().next();
                text.part("block", config.name(first.name(), first.mark()));
            } else if (!gone.isEmpty()) {
                text.block("block", gone.keySet().iterator().next());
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
        launch(null, null, s.aim.block.getWorld(), new long[] {ZoneEditor.pack(s.cell.x(), s.cell.y(), s.cell.z())}, s.block, s.item, sight::vanish);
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
        if (plan.mode.selects()) {
            pick();
            return;
        }
        if (cells.length == 0) {
            nothing("stick-bar-apart");
            return;
        }
        if (plan.item != null && !editor.owns(player, plan.item, Math.min(price, 1))) {
            // il n'a encore rien pour elle : elle reste là, et il peut dessiner la suite
            Message text = Message.icon(config, "stick-bar-site-kept").with("amount", Common.number(price)).block("type", plan.item);
            if (keep(false) == null) {
                full();
                return;
            }
            done();
            hinted = false;
            sound(Cue.SITE);
            tell(Moment.CHOICE);
            bar(text);
            lesson.filled(Mode.SET);
            return;
        }
        launch(plan, null, world(), cells, plan.block, plan.item, sight::vanishZone);
    }

    /** Il n'y a rien à y faire : elle s'en va, et son prochain clic est pour ce qu'il vise. {@code far} : ce qu'il lit si le reste est trop loin ; elle l'attend alors. */
    private void nothing(String far) {
        refuse(apart ? far : "stick-bar-nothing-" + plan.mode.key, null);
        if (!apart) {
            forget();
            done();
            lesson.erased();
        }
    }

    /** Ce que fait un clic sur un chantier. */
    enum Fate {
        /** Le continue. */
        GO,
        ERASE,
        /** Lui donne le bloc choisi à la place du sien. */
        CHANGE
    }

    /** Ce que ce bouton fait de ce chantier : le droit le continue, le gauche l'efface. « Remplacer » lui donne le bloc choisi, s'il en attend un autre. */
    Fate fate(Site s, boolean left) {
        if (left) {
            return Fate.ERASE;
        }
        Material item = s.order.item();
        return cargo == null && base == Mode.REPLACE && item != null && stick != null && stick.block() != null && item != stick.block() && editor.placeable(stick.block())
            ? Fate.CHANGE : Fate.GO;
    }

    /** Un clic sur ce chantier. */
    private void clickSite(Site s) {
        Fate fate = fate(s, byLeft);
        if (fate == Fate.GO) {
            launchSite(s, false);
            return;
        }
        again();
        hinted = false;
        tell(Moment.CHOICE);
        done();
        if (fate == Fate.ERASE) {
            sites.erase(List.of(s));
            sound(Cue.CANCEL);
            bar(Message.icon(config, "stick-bar-site-erased").part("menu", opens()));
            return;
        }
        Order o = s.order;
        Material block = stick.block();
        sites.swap(s, new Order(o.world(), o.mode(), o.first(), o.last(), BlockShapes.recast(block, o.block(), o.max()[1] > o.min()[1]), null, o.turn()));
        sound(Cue.SITE);
        bar(Message.icon(config, "stick-bar-site-changed").block("type", block));
    }

    /**
     * Un clic sur ce chantier, ou la suite du même clic ({@code goes}) quand il est très grand.
     */
    private void launchSite(Site s, boolean goes) {
        if (stick == null || held || work != null || !sites.has(s)) {
            return;
        }
        Order o = s.order;
        Component refusal = editor.refusal(player, player.getWorld());
        if (refusal != null) {
            tour = null;
            explain(refusal);
            return;
        }
        if (!sites.mine(s) || o.copies() && !manager.advanced(player)) {
            // il a changé d'île, ou n'a plus le droit de copier
            refuse(o.copies() && sites.mine(s) ? "stick-bar-no-copy" : "stick-bar-denied", null);
            return;
        }
        Left left = s.left();
        if (left == null || s.readAt < 0 || s.waits) {
            // il vient de se montrer ou de changer : le temps de savoir ce qu'il en reste
            sites.read(s, () -> launchSite(s, goes));
        } else if (o.copies()) {
            put(s);
        } else if (left.cells().length == 0) {
            refuse(left.apart() ? "stick-bar-apart" : left.taken() > 0 ? "stick-bar-taken" : "stick-bar-nothing-" + o.mode().key, null);
        } else if (o.item() != null && !editor.placeable(o.item())) {
            refuse("stick-bar-not-placeable", o.item());
        } else if (o.item() != null && !editor.owns(player, o.item(), Math.min(left.price(), 1))) {
            if (goes) {
                bar(Message.icon(config, "stick-bar-missing").with("amount", Common.number(left.price())).block("type", o.item()));
            } else {
                refuse("stick-bar-no-block-zone", o.item());
            }
        } else {
            launch(null, s, player.getWorld(), left.cells(), o.block(), o.item(), null);
        }
    }

    // ------------------------------------------------------------------ continuer de loin

    /**
     * Continue ce chantier d'où il est, avec ce qu'il a sur lui ; null : tous ceux de ce monde, du plus proche au plus éloigné. Un clic de si loin ne les voit pas : il passe
     * par la fenêtre. Les morceaux de monde où ils sont se chargent d'abord, et restent là jusqu'à la fin.
     */
    void resume(Site only) {
        reread();
        if (stick == null || held || work != null || tour != null) {
            return;
        }
        if (stick.left() == 0) {
            missing(Bukkit.getCurrentTick(), false);
            return;
        }
        Component refusal = editor.refusal(player, player.getWorld());
        if (refusal != null) {
            explain(refusal);
            return;
        }
        if (only == null && waiting() && !plan.mode.selects()) {
            keep(false);
        }
        List<Site> all = only == null ? sites.around().stream().filter(sites::mine).toList() : List.of(only);
        if (all.isEmpty()) {
            refuse("stick-bar-sites-elsewhere", null);
            return;
        }
        hinted = false;
        tour = new Tour(all);
    }

    /** Le suivant, dès que celui d'avant n'a plus rien à faire. */
    private void tour(int tick) {
        Tour t = tour;
        if (work != null) {
            t.since = tick;
            return;
        }
        if (t.at != null) {
            if (sites.has(t.at) && (t.waits || t.at.waits) && tick - t.since < PATIENCE) {
                return;
            }
            t.finished += sites.has(t.at) ? 0 : 1;
            t.at = null;
        }
        while (t.at == null && !t.next.isEmpty()) {
            Site s = t.next.poll();
            t.at = sites.has(s) && s.in(player.getWorld()) ? s : null;
        }
        if (t.at == null || held || stick == null || stick.left() == 0) {
            tour = null;
            if (t.several) {
                bar(Message.icon(config, t.changed == 0 ? "stick-bar-tour-none" : "stick-bar-tour").with("done", t.finished).with("left", sites.all().size()).with("amount", Common.number(t.changed)));
            }
            return;
        }
        Site s = t.at;
        t.waits = true;
        t.since = tick;
        if (chunks != null) {
            chunks.release();
        }
        chunks = manager.chunks().hold(player.getWorld(), s.order.min(), s.order.max(), () -> sites.read(s, () -> {
            if (tour == t && t.at == s) {
                t.waits = false;
                launchSite(s, false);
            }
        }));
    }

    private void count(Work w) {
        if (tour != null) {
            tour.changed += w.changed;
        }
    }

    /** Commence à changer ces blocs ; la première tranche part dans ce tick. {@code zone} et {@code site} : null pour un simple clic. */
    private void launch(Plan zone, Site site, World w, long[] wanted, BlockData block, Material item, Consumer<Boolean> vanish) {
        reread();
        if (stick == null || work != null) {
            return;
        }
        hinted = false;
        boolean removes = block == null;
        BlockData heard = removes ? cell(wanted[0]).in(w).getBlockData() : block;
        Ready r = ready;
        ready = null;
        boolean more = site != null ? continues(site) : zone != null && continues(zone);
        Mode does = site != null ? site.order.mode() : zone != null ? zone.mode : gesture;
        ZoneEditor.Edit edit = r != null && r.cells == wanted && r.block == block && r.left == stick.left() ? r.edit : edit(does, w, wanted, block, more);
        if (!more) {
            begun = null;
        }
        int all = site != null ? site.left().total() : zone != null ? total : wanted.length;
        work = new Work(edit, w, zone, item, removes, false, heard.getSoundGroup(), vanish, all, slot, stick.left());
        work.site = site;
        work.mode = does;
        work.part = all > wanted.length;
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
                begun = now.site != null ? now.site : now.zone;
                // « défaire » est pour ces blocs-là, plus pour un chantier effacé avant
                sites.settled();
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
        Site site = w.site;
        boolean waits = site != null ? sites.has(site) : w.zone != null && plan == w.zone;
        count(w);
        if (w.changed == 0) {
            // il lui manque des blocs ou de la place : cela attend toujours
            if (waits && site != null) {
                sites.read(site, null);
            } else if (waits) {
                read(this::settle);
            }
            failed(w.last, w.item, w.mode);
            return;
        }
        int rest = waits ? Math.max(0, w.wanted - w.changed) : 0;
        Stop stop = w.last.stop();
        boolean goesOn = waits && w.part && stop == Stop.NONE;
        if (site != null && !goesOn) {
            worked(site);
        } else if (w.zone != null && !goesOn) {
            done();
            sound(Cue.DONE);
            lesson.filled(w.mode);
        } else if (site == null && w.zone == null && w.removes) {
            lesson.removed();
        }
        boolean away = waits && rest == 0 && (site != null ? site.left().apart() : apart);
        // une porte compte pour deux cases, une dalle double demande deux objets, le monde a pu bouger : ce qu'il en reste se relit avant de se dire
        boolean later = rest > 0 && !goesOn;
        if (waits && site != null) {
            if (rest == 0 && !away && site.left().taken() == 0) {
                sites.finished(site);
            } else {
                sites.read(site, goesOn ? () -> launchSite(site, true) : later ? () -> report(w, site.left().total(), sites.lacks(site).values().stream().mapToInt(i -> i).sum(), false) : null,
                    later ? () -> report(w, 0, 0, false) : null);
            }
        } else if (waits && rest == 0 && !away) {
            curtain = new Curtain(w.zone.zone, colours(), Bukkit.getCurrentTick() + 1);
            plan = null;
            cells = null;
        } else if (waits) {
            // ce qu'il en reste
            read(goesOn ? this::goOn : () -> {
                int left = total, lacks = missing();
                leave();
                if (later) {
                    report(w, left, lacks, false);
                }
            });
        }
        if (!later) {
            report(w, rest, 0, away);
        }
    }

    /**
     * Ce qui vient d'être fait, ou ce qui l'empêche de finir.
     *
     * @param rest  les cases qui restent à faire, {@code lacks} : les objets qui lui manquent pour ça
     * @param away  tout ce qui se voit est fait, le reste est trop loin
     */
    private void report(Work w, int rest, int lacks, boolean away) {
        Stop stop = w.last.stop();
        StickItems.Stick payer = payer(w);
        if (payer == null) {
            return;
        }
        if (payer.left() == 0) {
            refuse(refills() ? "stick-bar-empty" : "stick-bar-empty-merge", null);
            return;
        }
        Message text = stop == Stop.BLOCKS && lacks > 0 ? Message.icon(config, "stick-bar-missing").with("amount", Common.number(lacks))
            : stop == Stop.ROOM ? Message.icon(config, "stick-bar-full")
            : away ? Message.icon(config, "stick-bar-apart")
            : rest > 0 && stop == Stop.NONE && w.part ? Message.icon(config, "stick-bar-going").with("amount", Common.number(rest))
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
            leave();
            return;
        }
        launch(plan, null, world(), cells, plan.block, plan.item, sight::vanishZone);
    }

    /** Rien n'a changé : pourquoi. */
    private void failed(Result r, Material item, Mode m) {
        switch (r.stop()) {
            case REFUSED -> explain(r.refusal());
            case BLOCKS -> refuse("stick-bar-no-block", item);
            case ROOM -> refuse("stick-bar-full", null);
            case ERROR -> refuse("stick-bar-unavailable", null);
            // une porte en compte deux, et il ne lui en reste qu'un
            case LIMIT -> refuse("stick-bar-worn", null);
            default -> refuse("stick-bar-nothing-" + m.key, null);
        }
    }

    /** Un clic ne peut rien faire de ce bloc : pourquoi. */
    private void why(Aim a) {
        boolean against = gesture == Mode.SET && !a.block.isReplaceable();
        int[] area = editor.area(player, a.block.getWorld());
        Block at = against ? a.block.getRelative(a.face) : a.block;
        if (area != null && (at.getX() < area[0] || at.getZ() < area[1] || at.getX() > area[2] || at.getZ() > area[3])) {
            // d'aussi loin, aucun autre plugin ne le lui dit
            refuse("stick-bar-denied", null);
        } else if (!against && (!editor.removable(a.block) || gesture == Mode.REPLACE && Kind.of(a.block).twoPart)) {
            // un coffre plein, un générateur, un bloc interdit : son nom, et si c'est ce qu'il garde qui le retient
            String mark = config.protectedBy(a.block.getWorld(), at.getX(), at.getY(), at.getZ());
            hinted = false;
            bar(Message.icon(config, mark == null && editor.full(a.block) ? "stick-bar-holds" : gesture == Mode.REMOVE ? "stick-bar-not-removable" : "stick-bar-not-replaceable")
                .part("type", config.name(Kind.of(a.block).name(), mark)));
            tell(Moment.REFUSED);
        } else if (gesture == Mode.REPLACE) {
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
        return sites.erased() || editor.canUndo(player);
    }

    /** « Défaire » remettrait un chantier, pas des blocs. */
    boolean undoesSite() {
        return sites.erased();
    }

    /** Défait la dernière fois : les blocs reviennent, et l'usure aussi ; ou les chantiers qu'il vient d'effacer. */
    void undo() {
        reread();
        if (stick == null || held || work != null) {
            return;
        }
        hinted = false;
        tour = null;
        if (sites.erased()) {
            int back = sites.restore();
            sound(Cue.SITE);
            tell(Moment.CHOICE);
            bar(Message.icon(config, "stick-bar-site-restored").with("amount", back));
            return;
        }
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
            manager.play(player, Cue.REFUSE);
            return;
        }
        player.getInventory().setItem(slot, manager.items().refilled(stick, offer.blocks()));
        reread();
        player.saveData();
        manager.plugin().getLogManager().logRefill(player, offer.blocks(), offer.price(), stick.left());
        Message.chat(config, "stick-refilled").with("amount", Common.number(offer.blocks())).with("price", Common.number((long) offer.price()))
            .with("left", Common.number(stick.left())).send(player);
        manager.play(player, Cue.DONE);
        stopWatching();
        again();
        tell(Moment.READY);
        hint(Bukkit.getCurrentTick());
        if (plan != null && visible) {
            adapt(plan.mode);
        }
    }

    private void undone(Work w) {
        if (visible && curtain == null && plan != null) {
            read(this::settle);
        }
        sites.reread();
        Result r = w.last;
        if (r.stop() == Stop.NONE) {
            // il n'en reste rien : la suite de ce qu'il avait commencé se défera à part
            begun = null;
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

    /** {@code remind} : s'il a de quoi continuer des chantiers trop loin d'ici, la barre le lui rappelle. */
    private void hint(int tick, boolean remind) {
        if (!held && lesson.speaks(waiting())) {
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
        bare = bare();
        onSite = cargo != null && sight.aiming();
        String key = stick != null && stick.left() == 0 ? refills() ? "stick-bar-empty" : "stick-bar-empty-merge"
            : cargo != null ? precise ? "stick-bar-carry-keys" : cargo.pinned() ? "stick-bar-carry-pinned" : onSite ? "stick-bar-carry-site" : "stick-bar-carry"
            : held ? precise ? "stick-bar-pull-keys" : pulling ? "stick-bar-pull" : trace != null && trace.upright() ? "stick-bar-draw-wall" : "stick-bar-draw-floor"
            : visible && plan != null ? "stick-bar-wait-" + plan.mode.key
            : remind && sites.awaits() && editor.refusal(player, player.getWorld()) == null ? "stick-bar-far" : "stick-bar-" + base.key + (bare ? "-none" : "");
        Material block = stick == null ? null : stick.block();
        Message text = Message.icon(config, key).with("later", config.getText("stick-later-" + (sites.full() ? "full" : how))).with("zone", config.getText("stick-zone-" + how)).with("end", config.getText("stick-end-" + how)).with("pull", config.getText("stick-pull-" + how))
            .with("precise", cargo != null ? canHold ? config.getText("stick-precise-hold") : "" : precisely() ? config.getText("stick-precise-key") : "")
            .with("button", config.getText("stick-right")).with("back", config.getText("stick-left")).part("menu", opens()).part("flip", canHold ? keyText() : Message.icon(config, "stick-left").text())
            .part("keys", WALK).part("up", Component.keybind("key.jump")).part("down", Component.keybind("key.sneak"));
        if (block != null) {
            text.block("type", block);
        }
        hinted = true;
        sight.hint(text);
    }

    /** Son clic droit poserait un bloc dont il n'a plus un seul. */
    private boolean bare() {
        return base.needsBlock() && stick != null && stick.block() != null && !editor.owns(player, stick.block(), 1);
    }

    private void bar(Message text) {
        // en les continuant tous, un seul bilan, à la fin
        if (tour == null || !tour.several) {
            sight.say(text);
        }
    }

    private void refuse(String key, Material block) {
        hinted = false;
        if (tour != null && tour.several) {
            return;
        }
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

    private void sound(Cue cue) {
        sight.sound(cue, 1, 1);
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
        sites.stop();
        if (chunks != null) {
            chunks.release();
            chunks = null;
        }
        return plan;
    }
}

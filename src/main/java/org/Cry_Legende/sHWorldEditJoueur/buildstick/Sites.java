package org.Cry_Legende.sHWorldEditJoueur.buildstick;

import org.Cry_Legende.sHWorldEditJoueur.buildstick.Site.Left;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.Site.Order;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.StickSession.Aim;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.StickSession.Mode;
import org.Cry_Legende.sHWorldEditJoueur.buildstick.StickSession.Plan;
import org.Cry_Legende.sHWorldEditJoueur.config.ConfigManager;
import org.Cry_Legende.sHWorldEditJoueur.managers.Copier;
import org.Cry_Legende.sHWorldEditJoueur.managers.Model;
import org.Cry_Legende.sHWorldEditJoueur.managers.Turn;
import org.Cry_Legende.sHWorldEditJoueur.managers.ZoneEditor;
import org.Cry_Legende.sHWorldEditJoueur.utils.Common;
import org.Cry_Legende.sHWorldEditJoueur.utils.Message;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * Les chantiers d'un joueur. Il les voit dès qu'il en est assez près, avec ou sans BuildStick en main, jusqu'à ce qu'ils soient finis ou effacés. Chacun se relit de
 * temps en temps : ce qui s'y bâtit à la main, ou d'un autre chantier, compte aussi.
 *
 * <p>Fil principal, comme {@link StickSession}.
 */
final class Sites {

    /** Tous les combien de ticks on regarde s'il s'est approché ou éloigné ; un chantier se cache un peu plus loin qu'il ne se montre, pour ne pas clignoter au bord. */
    private static final int NEAR = 5;
    private static final double BEYOND = 8;
    /** Tous les combien de ticks un chantier se relit : BuildStick en main et tout près de lui, puis sinon ; quatre fois moins souvent s'il est très grand. Sans réponse
     * depuis LOST, la lecture est perdue. */
    private static final int REREAD = 40, SLOW = 100, LOST = 60;
    private static final double CLOSE = 24;
    /** Une zone de plus de tant de cases est très grande : seules les premières se retiennent. Au-delà de tant, sa forme se calcule sur un autre fil. */
    private static final int LARGE = 16384, SMALL = 256;
    /** Tous les combien de ticks ils suivent celui qui bouge, s'il a fait plus que MOVED, et combien de ticks séparent deux recherches de ceux qui les regardent. */
    private static final int FOLLOW = 10, OTHERS = 20;
    private static final double MOVED = 0.5;
    /** Ce qu'il a sur lui se recompte quand son inventaire change, au plus tous les QUICK ticks ; ses autres pages changent sans le dire, d'où un compte de loin en loin. */
    private static final int QUICK = 4, COUNT = 100;
    /** « Défaire » remet ce qu'ont effacé ses tant de derniers gestes. */
    private static final int GESTURES = 10;
    /** Au bout de combien de ticks ce qui a changé s'écrit dans son fichier, et après combien son jeu a retrouvé le monde autour de lui. */
    private static final int SAVE = 100, BLIND = 20;
    /** Tous les combien de ticks s'oublient les restes de copies dont il ne veut pas. */
    private static final int FORGET = 200;
    /** Un joueur Bedrock, ou qui a coupé les effets visuels, en voit moins de morceaux. */
    private static final int FEW = 120;

    private final StickManager manager;
    private final ConfigManager config;
    private final ZoneEditor editor;
    private final StickSession session;
    private final Player player;
    private final StickSight sight;
    private final boolean bedrock;
    private final int phase;

    private final List<Site> all = new ArrayList<>();
    /** Ceux qu'il vient d'effacer ou de changer, le dernier geste d'abord : « défaire » les remet, tant qu'il n'a rien changé d'autre. */
    private final Deque<Gone> erased = new ArrayDeque<>();

    /** Des chantiers effacés, et celui qui a pris leur place, null : aucun. */
    private record Gone(List<Site> sites, Site instead) {
    }

    private int last;
    /** Ce que ses clics feraient quand ses étiquettes ont été écrites. {@code instead} : le bloc que « Remplacer » leur donnerait. */
    private Mode mode;
    private boolean carries;
    private Material instead;
    /** Il a un BuildStick en main ; il dessine une zone. */
    private boolean tool, blurred;
    /** Ce que son regard peut toucher a changé. */
    private boolean stale;
    private int blindUntil, saveAt;
    /** Son inventaire a changé ; un chantier vient de changer ou de se montrer. */
    private volatile boolean pockets;
    private boolean recount;
    private int countedAt;
    /** D'où il les regardait quand ils l'ont suivi. */
    private Location followed;

    Sites(StickManager manager, StickSession session, StickSight sight, boolean bedrock) {
        this.manager = manager;
        this.config = manager.config();
        this.editor = manager.editor();
        this.session = session;
        this.player = session.player();
        this.sight = sight;
        this.bedrock = bedrock;
        phase = player.getEntityId() & 0xFFFF;
    }

    // ------------------------------------------------------------------ lesquels

    List<Site> all() {
        return List.copyOf(all);
    }

    boolean has(Site site) {
        return all.contains(site);
    }

    /** Un reste de copie qui dort n'empêche pas d'en commencer un autre. */
    boolean full() {
        return all.stream().filter(s -> !s.asleep).count() >= config.getSticks().sites.most();
    }

    /** Ceux de ce monde, du plus proche au plus éloigné. */
    List<Site> around() {
        Location eyes = player.getEyeLocation();
        return all.stream().filter(s -> s.in(player.getWorld())).sorted(Comparator.comparingDouble(s -> s.distance(eyes))).toList();
    }

    /** Ceux qu'il voit, et dont un clic est pour eux. */
    private List<Site> near() {
        return all.stream().filter(s -> s.shown && !s.masked && !s.asleep).toList();
    }

    /** Il en voit au moins un. */
    boolean here() {
        return all.stream().anyMatch(s -> s.shown && !s.asleep);
    }

    /** Il n'en voit aucun d'ici, et il a sur lui de quoi en continuer au moins un dans ce monde. */
    boolean awaits() {
        return !all.isEmpty() && !here() && all.stream().anyMatch(s -> s.left() != null && mine(s) && goes(s));
    }

    /** Il est sur son île d'aujourd'hui, au moins en partie. Ailleurs, tout y semblerait fini : il ne se lit pas, et ne se continue pas. */
    boolean mine(Site s) {
        int[] area = s.in(player.getWorld()) ? editor.area(player, player.getWorld()) : null, min = s.order.min(), max = s.order.max();
        return area != null && min[0] <= area[2] && max[0] >= area[0] && min[2] <= area[3] && max[2] >= area[1];
    }

    /** Il peut en continuer un d'ici : ce monde-ci, et son île. */
    boolean reachable() {
        return all.stream().anyMatch(this::mine);
    }

    private boolean goes(Site s) {
        Left left = s.left();
        return left.price() == 0 || lacks(s).values().stream().mapToInt(i -> i).sum() < left.price();
    }

    /** Ceux qui poseront des blocs, parmi ceux qu'il voit. */
    List<Site> planned() {
        return near().stream().filter(s -> s.order.copies() || s.order.mode() == Mode.SET).toList();
    }

    /** La zone qu'il n'a pas encore remplie, s'il a rangé son BuildStick avant, ou pris un autre bloc ; null sinon. */
    Site draft() {
        return all.stream().filter(s -> s.draft != null).findFirst().orElse(null);
    }

    /** Il en a commencé une autre : celle-là n'est plus qu'un chantier. */
    void settleDraft() {
        all.forEach(s -> s.draft = null);
    }

    /**
     * Un de plus, qui se montre s'il en est assez près. Le même travail au même endroit n'en fait qu'un. Null : il en a déjà autant que permis.
     *
     * @param left  ce qu'il en reste, null : à lire
     * @param draft voir {@link Site#draft}
     */
    Site add(Order order, Left left, Plan draft) {
        return add(order, left, draft, false);
    }

    /** Ce qui manque à une copie. {@code asleep} : il en a posé tout ce qu'il pouvait, le reste ne le gêne pas ({@link Site#asleep}). */
    Site rest(Order order, boolean asleep) {
        Site site = add(order, null, null, asleep);
        if (site != null && site.asleep) {
            // il ne se montre pas : personne d'autre ne le lirait
            guarded(site, () -> read(site, null));
        }
        return site;
    }

    private Site add(Order order, Left left, Plan draft, boolean asleep) {
        Site site = all.stream().filter(s -> s.order.same(order)).findFirst().orElse(null);
        if (site == null) {
            if (!asleep && full()) {
                return null;
            }
            if (all.size() >= StickSettings.Sites.MOST) {
                // la fenêtre n'en montre pas plus : le plus vieux de ceux qui dorment laisse sa place
                Site old = all.stream().filter(s -> s.asleep).min(Comparator.comparingLong(s -> s.touched)).orElse(null);
                if (old == null) {
                    return null;
                }
                remove(old);
            }
            all.add(site = new Site(++last, order, 0));
            site.asleep = asleep;
        }
        settleDraft();
        site.draft = draft;
        site.touched = System.currentTimeMillis();
        if (left != null && site.left(left) && site.shown) {
            draw(site);
        }
        changed();
        watch(site);
        return site;
    }

    /** Ceux qu'il avait laissés la dernière fois. Aucun ne se perd si buildsticks.yml en permet moins depuis : il ne peut seulement pas en ajouter. */
    void load(List<Site> found) {
        for (Site s : found) {
            Site site = new Site(++last, s.order, s.touched);
            if (s.left() != null) {
                site.left(s.left());
            }
            all.add(site);
        }
        // il arrive : son jeu n'a pas encore le monde autour de lui
        blindUntil = Math.max(blindUntil, Bukkit.getCurrentTick() + BLIND);
    }

    /** Il les efface. */
    void erase(List<Site> sites) {
        List<Site> gone = sites.stream().filter(all::contains).toList();
        if (!gone.isEmpty()) {
            gone.forEach(this::remove);
            erase(new Gone(gone, null));
        }
    }

    /** Celui-ci demande autre chose à partir de maintenant : ce qu'il en reste se voit tout de suite, et se relit. Rend le nouveau. */
    Site swap(Site old, Order order) {
        Left left = old.left();
        remove(old);
        // il en avait déjà un pareil, là même : « défaire » ne remettra que l'autre
        boolean known = all.stream().anyMatch(s -> s.order.same(order));
        Site now = add(order, left == null || known ? null : Left.of(order.item(), left.cells(), left.over(), left.total(), left.price(), left.apart(), left.taken()), null);
        now.readAt = -1000;
        erase(new Gone(List.of(old), known ? null : now));
        return now;
    }

    private void erase(Gone gone) {
        erased.push(gone);
        if (erased.size() > GESTURES) {
            erased.removeLast();
        }
    }

    /** Il vient d'en effacer, et n'a rien changé depuis. */
    boolean erased() {
        return !erased.isEmpty();
    }

    /** Ceux de la dernière fois reviennent, autant qu'il y a de place. Rend combien. */
    int restore() {
        int back = 0;
        Gone gone = erased.pop();
        if (gone.instead != null) {
            remove(gone.instead);
        }
        for (Site s : gone.sites) {
            back += back(s) ? 1 : 0;
        }
        return back;
    }

    /** Celui-là revient, si personne n'a pris sa place. C'est le même : ce qu'il avait commencé se défait toujours avec la suite. */
    private boolean back(Site s) {
        if (full() || all.stream().anyMatch(o -> o.order.same(s.order))) {
            return false;
        }
        s.draft = null;
        s.touched = System.currentTimeMillis();
        s.readAt = -1000;
        all.add(s);
        changed();
        watch(s);
        return true;
    }

    void settled() {
        erased.clear();
    }

    /** Il n'a plus lieu d'être. */
    void remove(Site site) {
        if (all.remove(site)) {
            changed();
            hide(site);
        }
    }

    /** Il n'y reste rien à faire : son cadre se retire, et il s'oublie. */
    void finished(Site site) {
        if (all.remove(site)) {
            changed();
            if (site.shown && !site.masked) {
                site.shown = false;
                sight.closeSite(site.id, site.order.last(), player.getEyeLocation());
                share();
            } else {
                hide(site);
            }
        }
    }

    /** Il vient d'y travailler. */
    void touched(Site site) {
        site.touched = System.currentTimeMillis();
        changed();
    }

    private void changed() {
        stale = true;
        if (saveAt == 0) {
            saveAt = Bukkit.getCurrentTick() + SAVE;
        }
    }

    // ------------------------------------------------------------------ ce qu'il vise

    /**
     * Celui qu'il touche en regardant là, null : aucun, ou un bloc le cache.
     *
     * @param hit le bloc qu'il vise, s'il est connu
     */
    Site at(Location eyes, Aim hit) {
        List<Site> near = near();
        if (near.isEmpty()) {
            return null;
        }
        double reach = config.getSticks().reach;
        Aim a = hit != null ? hit : StickSight.aim(eyes.getWorld(), eyes, reach);
        Target t = Target.aimed(near.stream().map(Site::target).toList(), WorkZone.eye(eyes), WorkZone.look(eyes), Math.min(StickSight.before(eyes, a, reach), reach));
        return t == null ? null : near.stream().filter(s -> s.id == t.id()).findFirst().orElse(null);
    }

    /** Il dessine une zone : son geste n'est pour aucun d'eux. Faux : le bouton est relâché, celui qu'il vise s'allume de nouveau. */
    void blur(boolean on) {
        blurred = on;
        if (on) {
            stale = false;
            sight.targets(List.of());
        } else {
            stale = true;
        }
    }

    // ------------------------------------------------------------------ un tick

    /**
     * @param tool il a un BuildStick en main
     * @param held le bouton est enfoncé : ce qui est allumé le reste
     */
    void tick(int tick, boolean tool, boolean held) {
        boolean carrying = session.cargo() != null;
        Material block = session.mode() == Mode.REPLACE && session.stick() != null ? session.stick().block() : null;
        if (tool != this.tool || mode != session.mode() || carries != carrying || instead != block) {
            if (tool != this.tool) {
                this.tool = tool;
                stale = true;
                if (!tool) {
                    // les autres ne voient que ce qu'il est en train de faire
                    near().forEach(s -> sight.siteOthers(s.id, List.of()));
                }
            }
            mode = session.mode();
            carries = carrying;
            instead = block;
            near().forEach(s -> guarded(s, () -> label(s)));
            if (all.stream().anyMatch(s -> s.asleep)) {
                // ceux qui dorment ne se montrent que tant qu'il tient un modèle
                all().forEach(this::watch);
            }
        }
        if (!all.isEmpty() && tick >= blindUntil) {
            if ((tick + phase) % FORGET == 0) {
                long since = System.currentTimeMillis() - config.getSticks().sites.forget();
                all().stream().filter(s -> s.asleep && s.touched < since).forEach(this::remove);
            }
            if ((tick + phase) % NEAR == 0) {
                World world = player.getWorld();
                Location eyes = player.getEyeLocation();
                all().forEach(s -> watch(s, world, eyes));
                if ((tick + phase) % FOLLOW == 0 && (followed == null || followed.getWorld() != world || followed.distanceSquared(eyes) > MOVED * MOVED)) {
                    followed = eyes;
                    near().forEach(s -> outline(s, eyes));
                }
            }
            for (Site s : all()) {
                if (s.shown && !s.masked) {
                    look(s, tick);
                }
            }
            if (recount || tick - countedAt >= (pockets ? QUICK : COUNT)) {
                count(tick);
            }
            if (tool && (tick + phase) % OTHERS == 0) {
                List<Site> near = near();
                List<Player> company = near.isEmpty() ? List.of() : manager.company(player);
                near.forEach(s -> sight.siteOthers(s.id, manager.beside(company, s::distance)));
            }
        }
        if (stale && !held) {
            stale = false;
            sight.targets(tool && !blurred ? near().stream().map(Site::target).toList() : List.of());
        }
        if (saveAt != 0 && tick >= saveAt) {
            save();
        }
    }

    private void look(Site s, int tick) {
        int every = (tool && s.close ? REREAD : SLOW) * (s.left() != null && s.left().total() > LARGE ? 4 : 1);
        if (tick - s.readAt >= every && (!s.waits || tick - s.readAt > LOST)) {
            guarded(s, () -> read(s, null));
        }
    }

    /** Son inventaire a changé. Tout fil. */
    void pockets() {
        pockets = true;
    }

    /** Compte une fois pour tous ce qu'il a de ce qu'ils demandent. Seules les étiquettes où ça change quelque chose se récrivent. */
    private void count(int tick) {
        pockets = recount = false;
        countedAt = tick;
        List<Site> near = all.stream().filter(s -> s.beside && !s.masked).toList();
        Map<Material, Integer> most = new HashMap<>();
        for (Site s : near) {
            if (s.left() != null) {
                s.left().needs().forEach((item, n) -> most.merge(item, n, Math::max));
            }
        }
        Map<Material, Integer> owned = manager.copier().owned(player, most);
        for (Site s : near) {
            if (s.left() == null) {
                continue;
            }
            if (s.broken()) {
                remove(s);
                continue;
            }
            Map<Material, Integer> lacks = Copier.lacks(s.left().needs(), owned);
            boolean sleeps = s.sleeps(lacks);
            if (sleeps != s.asleep) {
                s.asleep = sleeps;
                s.told = false;
                stale = true;
                // il se montre, se cache, ou change de tête
                hide(s);
                watch(s);
            }
            if (s.shown && !s.asleep && (!s.told || !lacks.equals(s.lacks))) {
                s.told = true;
                s.lacks = lacks;
                guarded(s, () -> label(s));
            }
            s.lacks = lacks;
        }
    }

    /** Une erreur n'arrête que ce chantier-là. */
    private void guarded(Site site, Runnable what) {
        try {
            what.run();
        } catch (RuntimeException | LinkageError e) {
            manager.plugin().getLogger().log(Level.SEVERE, "BuildStick : un chantier de " + player.getName() + " est retiré, il ne se lit ou ne se montre pas", e);
            remove(site);
        }
    }

    private void watch(Site s) {
        if (Bukkit.getCurrentTick() >= blindUntil) {
            watch(s, player.getWorld(), player.getEyeLocation());
        }
    }

    /** Il s'en est approché, ou éloigné. */
    private void watch(Site s, World world, Location eyes) {
        double far = s.in(world) ? s.distance(eyes) : Double.POSITIVE_INFINITY;
        boolean near = far <= config.getSticks().visible + (s.shown ? BEYOND : 0);
        s.close = far <= CLOSE;
        if (near && !s.beside) {
            // ce qu'il a sur lui dira s'il dort
            recount = true;
        }
        s.beside = near;
        near &= !s.asleep || carries;
        if (near && !s.shown) {
            s.shown = true;
            guarded(s, () -> {
                draw(s);
                share();
            });
        } else if (!near) {
            hide(s);
        }
    }

    /** Son jeu a tout effacé : ils se remontreront dans un instant. */
    void wiped() {
        blindUntil = Bukkit.getCurrentTick() + BLIND;
        all.forEach(this::vanish);
    }

    /** Il s'en va, ou le plugin s'arrête. */
    void stop() {
        all.forEach(this::vanish);
        if (saveAt != 0) {
            save();
        }
    }

    /** Il vient de défaire quelque chose : ce qu'il voit d'eux se relit tout de suite. */
    void reread() {
        all.forEach(s -> s.readAt = -1000);
    }

    private void save() {
        // ceux de la dernière fois se lisent encore : ils y manqueraient
        if (!manager.loading(player)) {
            saveAt = 0;
            manager.store().save(player.getUniqueId(), all);
        }
    }

    // ------------------------------------------------------------------ lire

    /** Relit ce qu'il en reste ; {@code then} vient après, s'il en reste. Seule la dernière lecture compte. */
    void read(Site s, Runnable then) {
        read(s, then, null);
    }

    /** {@code over} vient à la place de {@code then} s'il n'en reste rien. */
    void read(Site s, Runnable then, Runnable over) {
        World world = player.getWorld();
        if (!mine(s)) {
            return;
        }
        int n = ++s.reading;
        s.readAt = Bukkit.getCurrentTick();
        s.waits = true;
        Order o = s.order;
        Consumer<Left> found = left -> manager.guarded(session, () -> {
            if (n != s.reading) {
                return;
            }
            if (left == null || !all.contains(s)) {
                s.waits = false;
            } else if (left.nothing()) {
                s.waits = false;
                finished(s);
                if (over != null) {
                    over.run();
                }
            } else if (s.same(left)) {
                read(s, left, null, then);
            } else if (left.cells().length <= SMALL) {
                read(s, left, s.shape(left), then);
            } else {
                manager.copier().aside(() -> s.shape(left), shape -> manager.guarded(session, () -> {
                    if (n == s.reading && all.contains(s)) {
                        read(s, left, shape, then);
                    }
                }));
            }
        });
        if (o.copies()) {
            manager.copier().rest(player, world, o.model(), o.turn(), o.first(), rest -> found.accept(rest == null ? null : Left.of(rest)));
        } else {
            editor.scan(player, o.mode().action, world, o.first(), o.last(), o.block(), LARGE, f -> found.accept(Left.of(o.item(), f.cells(), f.over(), f.total(), f.price(), f.apart(), f.taken())));
        }
    }

    /** Voilà ce qu'il en reste. {@code shape} null : rien de nouveau. */
    private void read(Site s, Left left, Site.Shape shape, Runnable then) {
        s.waits = false;
        if (shape != null) {
            if (s.left() != null && left.total() < s.left().total()) {
                // il s'y bâtit quelque chose, à la main ou d'ailleurs : ce chantier n'est pas oublié
                s.touched = System.currentTimeMillis();
            }
            s.left(left, shape);
            stale = recount = true;
            changed();
            if (s.shown) {
                guarded(s, () -> draw(s));
            }
        }
        if (then != null) {
            then.run();
        }
    }

    // ------------------------------------------------------------------ montrer

    private void hide(Site s) {
        if (vanish(s)) {
            share();
        }
    }

    /** Plus rien de lui ne se voit. Faux : c'était déjà le cas. */
    private boolean vanish(Site s) {
        if (!s.shown) {
            return false;
        }
        s.shown = false;
        s.masked = false;
        s.drawing++;
        stale = true;
        sight.hideSite(s.id);
        return true;
    }

    /** Celui qu'il redessine se cache sous le nouveau. */
    void mask(Site s, boolean on) {
        if (s.masked == on || !s.shown) {
            return;
        }
        s.masked = on;
        stale = true;
        if (on) {
            s.drawing++;
            sight.hideSite(s.id);
        } else {
            draw(s);
        }
    }

    private void draw(Site s) {
        if (!s.masked && s.asleep) {
            sight.siteAsleep(s.id);
            pieces(s);
        } else if (!s.masked) {
            outline(s, player.getEyeLocation());
            pieces(s);
            // son étiquette vient au prochain compte, dans ce tick
            s.told = false;
            recount = true;
        }
    }

    /** Son cadre, autour de ce qui reste. Ses pièces et son étiquette le suivent s'il s'éloigne : au-delà de ce que son jeu montre, elles ne se dessineraient plus. */
    private void outline(Site s, Location eyes) {
        sight.site(s.id, s.min(), s.max(), manager.config().getSticks().colours.get(s.order.mode()).site(), 2, eyes);
    }

    /** Ceux dont il voit les blocs à venir, même endormis. */
    private List<Site> drawn() {
        return all.stream().filter(s -> s.shown && !s.masked).toList();
    }

    /** Plus il en voit, moins chacun a de morceaux. */
    void share() {
        int most = most();
        for (Site s : drawn()) {
            if (s.most != most) {
                pieces(s);
            }
        }
    }

    private int most() {
        int in = bedrock || manager.fewer(player) ? Math.min(FEW, config.getSticks().sites.pieces()) : config.getSticks().sites.pieces(), n = 1;
        for (int near = drawn().size(); n < near; ) {
            n *= 2;
        }
        return in / n;
    }

    /** Ses blocs à venir, ou un verre sur ceux qui vont changer. */
    private void pieces(Site s) {
        s.most = most();
        Left left = s.left();
        int n = ++s.drawing;
        Order o = s.order;
        if (left == null || left.cells().length == 0 || s.most == 0) {
            // ceux d'avant n'y sont plus
            sight.sitePieces(s.id, List.of(), o.min(), false);
            return;
        }
        boolean over = !o.copies() && o.mode() != Mode.SET;
        int[] corner = o.copies() ? o.first() : o.min();
        Consumer<List<Model.Piece>> then = pieces -> manager.guarded(session, () -> {
            if (s.shown && !s.masked && n == s.drawing) {
                sight.sitePieces(s.id, pieces, corner, over);
            }
        });
        if (o.copies()) {
            manager.copier().outside(left.model(), Turn.NONE, s.most, then);
        } else {
            Material glass = manager.config().getSticks().colours.get(o.mode()).glass();
            manager.copier().outside(left.cells(), over ? glass.createBlockData() : o.block(), corner, s.most, then);
        }
    }

    /** Ce qu'il lui manque pour tous les finir, du plus demandé au moins demandé. */
    Map<Material, Integer> lacks() {
        Map<Material, Integer> needs = new HashMap<>();
        for (Site s : all) {
            if (s.left() != null) {
                s.left().needs().forEach((item, n) -> needs.merge(item, n, Integer::sum));
            }
        }
        return manager.copier().lacks(player, needs);
    }

    Map<Material, Integer> lacks(Site s) {
        return s.left() == null ? Map.of() : manager.copier().lacks(player, s.left().needs());
    }

    /** Ce qui reste, ce qui lui manque, et, quand il le vise, ce que fait chacun de ses deux boutons. */
    private void label(Site s) {
        Left left = s.left();
        if (left == null) {
            return;
        }
        Order o = s.order;
        String key = o.mode().key;
        Map.Entry<Material, Integer> first = s.lacks.isEmpty() ? null : s.lacks.entrySet().iterator().next();
        int lacks = s.lacks.values().stream().mapToInt(i -> i).sum(), more = first == null ? 0 : lacks - first.getValue();
        // quelqu'un se tient dans les dernières cases
        boolean crowded = left.total() == 0 && left.taken() > 0;
        boolean changes = tool && session.fate(s, false) == StickSession.Fate.CHANGE;
        String next = crowded ? config.getText("stick-site-taken") : left.price() == 0 ? ""
            : config.getText(first == null ? "stick-site-ready" : !o.copies() ? "stick-site-lacks" : more > 0 ? "stick-site-lacks-more" : "stick-site-lacks-one");
        // il a changé d'île, ou n'a plus le droit de copier
        boolean closed = !mine(s) || o.copies() && !manager.advanced(player);
        String click = config.getText(changes ? "stick-site-click-change" : closed || crowded || first != null && lacks >= left.price() ? "stick-site-click-none" : first == null ? "stick-site-click-all" : "stick-site-click-part")
            .replace("%button%", config.getText("stick-right")).replace("%back%", config.getText("stick-left"));
        String sizes = s.sizes();
        Material item = o.item(), chosen = changes ? instead : null;
        sight.siteLabel(s.id, () -> text("stick-site", key, left, first, more, next, "", item), () -> {
            Message text = text("stick-site-aimed", key, left, first, more, next, click, item);
            return chosen == null ? text : text.block("chosen", chosen);
        }, !tool ? null : () -> {
            Message text = Message.icon(config, "stick-label-seen-" + key).with("player", player.getName()).with("sizes", sizes);
            return item == null ? text : text.block("type", item);
        }, changes, player.getEyeLocation());
    }

    private Message text(String form, String key, Left left, Map.Entry<Material, Integer> first, int more, String next, String click, Material item) {
        // il ne reste que des places prises : combien il y en a
        String what = config.getText("stick-site-" + key).replace("%items%", Common.number(left.total() == 0 ? left.taken() : left.price())), lack = first == null ? "" : Common.number(first.getValue());
        Message text = Message.icon(config, form).with("what", what).with("next", next).with("click", click).with("lack", lack).with("others", Common.number(more))
            .with("amount", Common.number(left.total() == 0 ? left.taken() : left.total()));
        if (first != null) {
            text.block("lacking", first.getKey());
        }
        return item == null ? text : text.block("type", item);
    }
}

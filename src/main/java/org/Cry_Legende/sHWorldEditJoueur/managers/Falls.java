package org.Cry_Legende.sHWorldEditJoueur.managers;

import net.kyori.adventure.text.Component;
import org.Cry_Legende.sHWorldEditJoueur.utils.Kind;
import org.Cry_Legende.sHWorldEditJoueur.utils.LongSet;
import org.Cry_Legende.sHWorldEditJoueur.utils.Reader;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Enlève, remplace ou déplace des blocs, puis enlève ce qui ne tenait qu'à eux : une torche, un rail, un tapis, une porte, une canne à sucre jusqu'en haut. À la
 * main, le jeu les ferait tomber par terre ; ici, ils vont chez le joueur.
 *
 * <p>Ils font une deuxième action, qui suit les mêmes règles que la première (blocs interdits, protégés ou remplis, place dans son inventaire) et se défait avec
 * elle ({@link Done#falls}). Le joueur n'a choisi que les premiers : eux seuls usent son outil et se comptent. Ce qui flottait déjà reste où il est.
 *
 * <p>Quand une action se défait, seul ce qu'un joueur a accroché depuis à ses blocs part avec eux, et rien ne le remettra : le reste revient comme c'était, même ce
 * qui flottait.
 */
final class Falls implements ZoneEditor.Edit {

    static final int[][] AROUND = {{0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {1, 0, 0}, {-1, 0, 0}, {0, -1, 0}};
    /** Un bambou tombe étage par étage : pas plus en une fois, le reste au tick d'après. */
    private static final int LEVELS = 4;

    private final ZoneManager zones;
    private final Player player;
    private final World world;
    private final ZoneEditor.Action action;
    private final boolean undoes;
    /** L'action demandée, puis ce qui tombe ; {@code cells} : ses cases. */
    private ZoneEditor.Edit now;
    private long[] cells;
    private boolean falls, moved, done;
    /** Tout ce qui tombe se défait ensemble. */
    private ZoneManager.Memory memory;
    /** Ce qui tient à ces cases avant qu'elles ne changent, puis ce qui n'y tient plus. Null : pas encore demandé. */
    private CompletableFuture<Leaning> held;
    private CompletableFuture<long[]> loose;
    /** Comment l'action demandée s'est arrêtée ; ou qu'il n'a plus de place pour ce qui en tombe. */
    private ZoneEditor.Stop stop = ZoneEditor.Stop.NONE;
    private Component refusal;

    /** Ce qui a son appui en ce moment : parmi ces cases, et contre elles. */
    private record Leaning(Positions among, Positions beside) {
    }

    /**
     * @param cells  les cases que {@code edit} vide, ou change ; si elle défait une action, celles où quelque chose s'est accroché depuis
     * @param undoes elle en défait une autre
     */
    Falls(ZoneManager zones, Player player, World world, ZoneEditor.Action action, long[] cells, ZoneEditor.Edit edit, boolean undoes) {
        this.zones = zones;
        this.player = player;
        this.world = world;
        this.action = action;
        this.cells = cells;
        this.undoes = undoes;
        now = edit;
    }

    @Override
    public void prepare() {
        now.prepare();
        // quelques cases se regardent au dernier moment
        if (cells.length >= ZoneManager.SWAP) {
            look();
        }
    }

    @Override
    public boolean waits() {
        return !done && held != null && (!held.isDone() || now.waits() || loose != null && !loose.isDone());
    }

    @Override
    public boolean done() {
        return done;
    }

    @Override
    public ZoneEditor.Result step(int count) {
        zones.requireMainThread();
        ZoneEditor.Result asked = ZoneManager.nothing(action, ZoneEditor.Stop.NONE);
        for (int level = 0; !done && level <= LEVELS; level++) {
            look();
            if (!held.isDone()) {
                now.prepare();
                break;
            }
            if (!now.done()) {
                ZoneEditor.Result r = now.step(count);
                moved |= r.changed() > 0;
                if (!falls) {
                    asked = r;
                    stop = r.stop();
                    refusal = r.refusal();
                } else if (r.stop() == ZoneEditor.Stop.ROOM && stop == ZoneEditor.Stop.NONE && !undoes) {
                    stop = r.stop();
                }
                if (!now.done()) {
                    break;
                }
            }
            if (loose == null) {
                Positions before = shaken(held.join());
                loose = moved ? read(before.size, () -> loosened(before), ZoneManager.NO_CELLS) : CompletableFuture.completedFuture(ZoneManager.NO_CELLS);
            }
            if (!loose.isDone()) {
                break;
            }
            fall(loose.join());
        }
        return new ZoneEditor.Result(action, asked.changed(), asked.replaced(), asked.cells(), stop, refusal);
    }

    /** Ceux dont elle a pu emporter l'appui. */
    private Positions shaken(Leaning before) {
        if (undoes && !falls) {
            return before.among;
        }
        if (action == ZoneEditor.Action.REPLACE || stop != ZoneEditor.Stop.NONE) {
            // elle a pu laisser une de ses propres cases : une porte ne se remplace pas, et son inventaire a pu se remplir avant
            before.beside.addAll(before.among);
        }
        return before.beside;
    }

    /** Ces blocs-là ne tiennent plus : à leur tour. */
    private void fall(long[] next) {
        if (next.length == 0) {
            done = true;
            return;
        }
        if (falls && next.length < ZoneManager.SWAP && now instanceof ZoneManager.Change change) {
            change.then(next);
        } else {
            now.end();
            memory = memory == null ? zones.falling(player, world, !undoes) : memory;
            now = zones.only(player, ZoneEditor.Action.REMOVE, world, next, null, null, null, Integer.MAX_VALUE, memory);
        }
        falls = true;
        moved = false;
        cells = next;
        held = null;
        loose = null;
    }

    private void look() {
        if (held == null) {
            long[] going = cells;
            held = read(going.length, () -> leaning(going), new Leaning(new Positions(0), new Positions(0)));
        }
    }

    /** Tout de suite si c'est court, sinon sur un autre fil. {@code failed} : une panne n'empêche pas l'action, elle ne fait rien tomber. */
    private <T> CompletableFuture<T> read(int size, Supplier<T> reading, T failed) {
        return size < ZoneManager.SWAP ? CompletableFuture.completedFuture(reading.get()) : zones.aside(reading, failed);
    }

    /** Ce qui tient en ce moment à ces cases, et n'y tiendrait peut-être plus si elles changeaient. Tout fil. */
    private Leaning leaning(long[] cells) {
        Positions among = new Positions(0), beside = new Positions(0);
        Reader reader = reader(cells.length);
        LongSet going = new LongSet(2 * cells.length);
        long[] all = new long[2 * cells.length];
        int size = 0;
        for (long cell : cells) {
            if (!going.add(cell)) {
                continue;
            }
            all[size++] = cell;
            int x = ZoneEditor.x(cell), y = ZoneEditor.y(cell), z = ZoneEditor.z(cell);
            Kind kind = reader.at(x, y, z);
            note(among, x, y, z, kind);
            if (kind == null || !kind.twoPart) {
                continue;
            }
            // l'autre moitié d'une porte part avec elle, ou reste avec elle
            int hx = x + kind.partnerDx, hy = y + kind.partnerDy, hz = z + kind.partnerDz;
            long half = ZoneEditor.pack(hx, hy, hz);
            if (going.add(half)) {
                all[size++] = half;
                note(among, hx, hy, hz, reader.at(hx, hy, hz));
            }
        }
        for (int i = 0; i < size; i++) {
            for (int[] d : AROUND) {
                int x = ZoneEditor.x(all[i]) + d[0], y = ZoneEditor.y(all[i]) + d[1], z = ZoneEditor.z(all[i]) + d[2];
                if (!going.contains(ZoneEditor.pack(x, y, z))) {
                    note(beside, x, y, z, reader.at(x, y, z));
                }
            }
        }
        return new Leaning(among, beside);
    }

    /** Retient ce bloc s'il a son appui, et pourrait le perdre. */
    private void note(Positions held, int x, int y, int z, Kind kind) {
        if (kind != null && leans(kind) && ZoneManager.holds(world, x, y, z, kind)) {
            held.add(x, y, z, kind);
        }
    }

    /** Le jeu pourrait lui demander un appui. De la terre labourée ou un chemin sans rien au-dessus redeviennent de la terre, ils ne tombent pas. */
    static boolean leans(Kind kind) {
        return !kind.replaceable && !kind.cube && !kind.neverCut && kind.material != Material.FARMLAND && kind.material != Material.DIRT_PATH;
    }

    /** Parmi ces blocs, ceux qui sont toujours là et ne tiennent plus. Tout fil. */
    private long[] loosened(Positions held) {
        Reader reader = reader(held.size);
        // un bloc peut toucher deux des cases parties
        LongSet seen = new LongSet(held.size);
        long[] loose = new long[held.size];
        int size = 0;
        for (int i = 0; i < held.size; i++) {
            Kind kind = seen.add(held.key(i)) ? reader.at(held.x[i], held.y[i], held.z[i]) : null;
            if (kind != null && kind.material == held.kind[i].material && !ZoneManager.holds(world, held.x[i], held.y[i], held.z[i], kind)) {
                loose[size++] = held.key(i);
            }
        }
        return Arrays.copyOf(loose, size);
    }

    private Reader reader(int size) {
        return size < ZoneManager.SWAP ? new Reader(world) : Reader.of(world);
    }

    @Override
    public void settle() {
        now.settle();
    }

    @Override
    public void end() {
        now.end();
    }
}

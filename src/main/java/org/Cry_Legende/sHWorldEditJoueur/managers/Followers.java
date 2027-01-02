package org.Cry_Legende.sHWorldEditJoueur.managers;

import org.Cry_Legende.sHWorldEditJoueur.api.BlockKeeper;
import org.Cry_Legende.sHWorldEditJoueur.utils.Kind;
import org.Cry_Legende.sHWorldEditJoueur.utils.LongSet;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;

/** Dans un morceau d'île, les blocs que d'autres plugins font suivre quand il se déplace ({@link BlockKeeper}). Se lit de tout fil. */
final class Followers {

    static final Followers NONE = new Followers();

    private record Own(BlockKeeper keeper, LongSet cells) {
    }

    private final List<Own> all = new ArrayList<>();
    private final Set<Material> answered = EnumSet.noneOf(Material.class);

    /** Ceux que ce joueur peut emporter. Un plugin qui échoue garde les siens sur place. Fil principal. */
    static Followers of(ZoneManager zones, Player player, World world, BoundingBox box) {
        Collection<RegisteredServiceProvider<BlockKeeper>> keepers = Bukkit.getServicesManager().getRegistrations(BlockKeeper.class);
        if (keepers.isEmpty()) {
            return NONE;
        }
        Followers found = new Followers();
        for (RegisteredServiceProvider<BlockKeeper> registered : keepers) {
            BlockKeeper keeper = registered.getProvider();
            try {
                Collection<Block> blocks = keeper.within(player, world, box);
                LongSet cells = new LongSet(blocks.size());
                blocks.forEach(b -> cells.add(ZoneEditor.pack(b.getX(), b.getY(), b.getZ())));
                found.answered.addAll(keeper.answersFor());
                if (!blocks.isEmpty()) {
                    found.all.add(new Own(keeper, cells));
                }
            } catch (RuntimeException | LinkageError e) {
                zones.plugin().getLogger().log(Level.SEVERE, registered.getPlugin().getName() + " n'a pas pu dire quels blocs suivent un déplacement : les siens restent là", e);
            }
        }
        return found;
    }

    boolean has(long cell) {
        for (Own own : all) {
            if (own.cells.contains(cell)) {
                return true;
            }
        }
        return false;
    }

    /** Un plugin répond de ce bloc à données : s'il n'est pas de ses blocs, il est comme les autres. */
    boolean answersFor(Material block) {
        return answered.contains(block);
    }

    /** Lesquelles de ces cases en ont un. */
    BitSet among(Positions cells) {
        BitSet among = new BitSet();
        for (int i = 0; !all.isEmpty() && i < cells.size; i++) {
            if (has(cells.key(i))) {
                among.set(i);
            }
        }
        return among;
    }

    /** Ceux qu'un de ces plugins emmène. */
    private record Party(BlockKeeper keeper, List<BlockKeeper.Move> moves) {
    }

    /** Des cases qui changent : ce qu'elles avaient, ce qu'elles ont. */
    record Seen(Positions before, Positions now) {

        /** Sans les blocs qui sont partis d'ici et arrivés là : ces cases-là ne disent plus rien d'eux. */
        private Seen without(LongSet gone, LongSet come) {
            Kind air = Kind.of(Material.AIR);
            Positions old = new Positions(before.size), put = new Positions(before.size);
            for (int i = 0; i < before.size; i++) {
                long cell = before.key(i);
                old.add(before.x[i], before.y[i], before.z[i], gone.contains(cell) || come.contains(cell) ? air : before.kind[i]);
                put.add(before.x[i], before.y[i], before.z[i], come.contains(cell) ? air : now.kind[i]);
            }
            return new Seen(old, put);
        }
    }

    /**
     * Ce que les autres plugins apprendront de ces changements.
     *
     * @param told  sans les blocs qui suivent leur plugin, que personne n'a à croire cassés ni posés
     * @param noted pour le journal des blocs du serveur, sans ceux dont il ne saurait pas rendre le contenu non plus : un retour en arrière les laisse intacts là où ils sont
     */
    record Trip(List<Party> parties, Seen told, Seen noted) {

        /** Rien n'a suivi personne. */
        static Trip none(Positions before, Positions now) {
            Seen all = new Seen(before, now);
            return new Trip(List.of(), all, all);
        }

        /** Les blocs viennent de changer : chaque plugin fait suivre les siens. Fil principal. */
        void done(ZoneManager zones, Player player, World world) {
            for (Party party : parties) {
                try {
                    party.keeper.moved(player, world, party.moves);
                } catch (RuntimeException | LinkageError e) {
                    zones.plugin().getLogger().log(Level.SEVERE, party.keeper.getClass().getName() + " n'a pas suivi le déplacement de ses blocs : " + party.moves, e);
                }
            }
        }
    }

    /**
     * Prépare un déplacement.
     *
     * @param from   d'où partent des blocs, {@code to} : où chacun arrive
     * @param rare   les cases d'où part un bloc qui garde quelque chose
     * @param before toutes les cases qui changent, avec ce qu'elles ont, {@code now} : avec ce qu'elles auront
     */
    Trip trip(Positions from, Positions to, Set<Long> rare, Positions before, Positions now) {
        List<Party> parties = new ArrayList<>();
        LongSet gone = new LongSet(from.size), come = new LongSet(from.size);
        for (Own own : all) {
            List<BlockKeeper.Move> moves = new ArrayList<>();
            for (int i = 0; i < from.size; i++) {
                if (own.cells.contains(from.key(i))) {
                    moves.add(new BlockKeeper.Move(from.x[i], from.y[i], from.z[i], to.x[i], to.y[i], to.z[i]));
                    gone.add(from.key(i));
                    come.add(to.key(i));
                }
            }
            if (!moves.isEmpty()) {
                parties.add(new Party(own.keeper, moves));
            }
        }
        Seen all = new Seen(before, now), told = parties.isEmpty() ? all : all.without(gone, come);
        if (rare.isEmpty()) {
            return new Trip(parties, told, told);
        }
        for (int i = 0; i < from.size; i++) {
            if (rare.contains(from.key(i))) {
                gone.add(from.key(i));
                come.add(to.key(i));
            }
        }
        return new Trip(parties, told, all.without(gone, come));
    }
}
